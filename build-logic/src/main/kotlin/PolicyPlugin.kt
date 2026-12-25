import com.android.build.api.artifact.ScopedArtifact
import com.android.build.api.artifact.SingleArtifact
import com.android.build.api.variant.AndroidComponentsExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.ScopedArtifacts
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.Directory
import org.gradle.api.file.RegularFile
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.w3c.dom.Element
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Build-time enforcement of the project's architectural security rules. A violation
 * fails `assemble*`, `bundle*` and `check`, and there is no suppression mechanism by
 * design: changing a rule means editing this file or the root build script, which shows
 * up in review.
 *
 *  1. Module graph: only [PolicyExtension.networkConsumers] may depend on :network.
 *  2. API rules ([ApiRules]), checked against every project's own bytecode:
 *     - network APIs: forbidden everywhere except [PolicyExtension.networkProject];
 *     - unencrypted preference stores: forbidden everywhere except classes in
 *       [PolicyExtension.unencryptedPrefsPackages];
 *     - shared/external storage APIs (MediaStore, Environment, the SAF tree picker):
 *       forbidden everywhere. Files go through SAF documents only;
 *     - file APIs: forbidden in [PolicyExtension.isolatedProject]. The isolated
 *       process never touches files.
 *  3. Merged manifest: permissions in two categories (requested, A; self-declared
 *     signature permissions, B), storage permissions never (even if added to A),
 *     backups and cleartext off, no legacy external storage, wallet service isolated,
 *     and only approved exported components.
 */
abstract class PolicyExtension {
    abstract val networkProject: Property<String>
    abstract val networkConsumers: ListProperty<String>

    /** Category A: every permission the app may request, and nothing else. */
    abstract val requestedPermissions: ListProperty<String>

    /** Category B: permissions the app declares for itself. Each must be protectionLevel=signature. `${applicationId}` is expanded. */
    abstract val signaturePermissions: ListProperty<String>

    /** Fully qualified names of components that may be exported. */
    abstract val approvedExportedComponents: ListProperty<String>

    /** Internal-name package prefixes (e.g. `com/moneroid/app/settings/`) allowed to use unencrypted preferences. */
    abstract val unencryptedPrefsPackages: ListProperty<String>

    /** The module whose code runs in the isolated wallet process. It may not use file APIs. */
    abstract val isolatedProject: Property<String>
}

class PolicyPlugin : Plugin<Project> {
    override fun apply(root: Project) {
        require(root == root.rootProject) { "moneroid.policy must be applied to the root project" }
        val ext = root.extensions.create("moneroidPolicy", PolicyExtension::class.java)

        root.subprojects.forEach { p ->
            p.afterEvaluate { checkModuleGraph(p, ext) }
            p.pluginManager.withPlugin("com.android.base") { configureAndroid(p, ext) }
            p.pluginManager.withPlugin("org.jetbrains.kotlin.jvm") { configureJvm(p, ext) }
        }
    }

    private fun checkModuleGraph(p: Project, ext: PolicyExtension) {
        val network = ext.networkProject.get()
        if (p.path == network) return
        val offending = p.configurations.flatMap { c ->
            c.dependencies.withType(ProjectDependency::class.java)
                .filter { it.path == network }
                .map { c.name }
        }
        if (offending.isNotEmpty() && p.path !in ext.networkConsumers.get()) {
            throw GradleException(
                "POLICY: ${p.path} depends on $network (configurations: $offending). " +
                    "Only ${ext.networkConsumers.get()} may. Depend on the gateway " +
                    "interface in :core instead.",
            )
        }
    }

    private fun ApiPolicyTask.configureCommon(p: Project, ext: PolicyExtension) {
        projectPath.set(p.path)
        networkAllowed.set(p.path == ext.networkProject.get())
        prefsPackages.set(ext.unencryptedPrefsPackages)
        isolated.set(p.path == ext.isolatedProject.get())
    }

    private fun configureAndroid(p: Project, ext: PolicyExtension) {
        val components = p.extensions.getByType(AndroidComponentsExtension::class.java)
        components.onVariants { variant ->
            val cap = variant.name.replaceFirstChar { it.uppercase() }
            val scan = p.tasks.register("checkApiPolicy$cap", ApiPolicyTask::class.java) {
                configureCommon(p, ext)
            }
            variant.artifacts.forScope(ScopedArtifacts.Scope.PROJECT)
                .use(scan)
                .toGet(ScopedArtifact.CLASSES, ApiPolicyTask::jars, ApiPolicyTask::dirs)
            hook(p, scan, "assemble$cap", "bundle$cap")
        }
        if (components is ApplicationAndroidComponentsExtension) {
            components.onVariants { variant ->
                val cap = variant.name.replaceFirstChar { it.uppercase() }
                val task = p.tasks.register("checkManifestPolicy$cap", ManifestPolicyTask::class.java) {
                    requestedPermissions.set(ext.requestedPermissions)
                    signaturePermissions.set(
                        ext.signaturePermissions.zip(variant.applicationId) { list, id ->
                            list.map { it.replace("\${applicationId}", id) }
                        },
                    )
                    approvedExported.set(ext.approvedExportedComponents)
                    release.set(variant.buildType == "release")
                    manifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
                    report.set(p.layout.buildDirectory.file("reports/policy/manifest-${variant.name}.txt"))
                }
                hook(p, task, "assemble$cap", "bundle$cap")
            }
        }
    }

    private fun configureJvm(p: Project, ext: PolicyExtension) {
        val main = p.extensions.getByType(SourceSetContainer::class.java).getByName("main")
        val scan = p.tasks.register("checkApiPolicy", ApiPolicyTask::class.java) {
            configureCommon(p, ext)
            classDirs.from(main.output.classesDirs)
        }
        hook(p, scan, "jar")
    }

    /** Makes [task] a prerequisite of packaging, so no artifact is produced that fails policy. */
    private fun hook(p: Project, task: TaskProvider<*>, vararg names: String) {
        val targets = setOf("check", "assemble", *names)
        p.tasks.matching { it.name in targets }.configureEach { dependsOn(task) }
    }
}

/** A set of forbidden class/package references, in internal ("a/b/C") form. */
internal class ApiRuleSet(
    val title: String,
    forbidden: List<String>,
    allowed: List<String> = emptyList(),
    /** Constant-pool strings forbidden on exact match, e.g. method names such as `getFilesDir`. */
    private val exact: Set<String> = emptySet(),
) {
    /** Matches [name] in internal ("a/b/C") and binary ("a.b.C", reflection) form. Entries ending in '/' are packages. */
    private fun patterns(name: String): List<Regex> {
        val isPackage = name.endsWith('/')
        return listOf(name, name.replace('/', '.')).map { form ->
            val q = Regex.escape(form)
            if (isPackage) Regex(q) else Regex("$q(?![A-Za-z0-9_])")
        }
    }

    private val rules = forbidden.flatMap { n -> patterns(n).map { n to it } }
    private val allowRules = allowed.flatMap(::patterns)

    fun violations(utf8: String): List<String> = rules.mapNotNull { (name, rx) ->
        rx.findAll(utf8).firstOrNull { m -> allowRules.none { a -> a.matchesAt(utf8, m.range.first) } }
            ?.let { name }
    } + listOfNotNull(utf8.takeIf { it in exact })
}

internal object ApiRules {
    /** Only :network may use these. */
    val network = ApiRuleSet(
        title = "networking APIs (only :network may use them)",
        forbidden = listOf(
            "java/net/Socket", "java/net/ServerSocket", "java/net/DatagramSocket",
            "java/net/MulticastSocket", "java/net/SocketImpl", "java/net/URL",
            "java/net/URLConnection", "java/net/HttpURLConnection", "java/net/JarURLConnection",
            "java/net/InetAddress", "java/net/Inet4Address", "java/net/Inet6Address",
            "java/net/InetSocketAddress", "java/net/Proxy", "java/net/ProxySelector",
            "java/net/http/", "javax/net/", "java/nio/channels/SocketChannel",
            "java/nio/channels/ServerSocketChannel", "java/nio/channels/DatagramChannel",
            "java/nio/channels/AsynchronousSocketChannel",
            "java/nio/channels/AsynchronousServerSocketChannel",
            "android/net/", "android/webkit/", "android/app/DownloadManager",
            "android/system/Os", // raw socket()/connect() syscalls
            "okhttp3/", "org/apache/http/", "com/android/volley/", "io/ktor/client/",
        ),
        allowed = listOf("android/net/Uri"),
    )

    /**
     * Unencrypted key-value stores. Project rule: only non-sensitive UI preferences that
     * must be readable before unlock (theme, language) may be stored unencrypted, and only
     * from the allowlisted settings package. Everything else goes through :crypto-storage.
     * Limit: raw file writes are not detected; that remains a review-checklist item.
     */
    val unencryptedPrefs = ApiRuleSet(
        title = "unencrypted preferences (only the settings package may use them; use :crypto-storage)",
        forbidden = listOf(
            "android/content/SharedPreferences", "android/preference/",
            "androidx/preference/", "androidx/datastore/",
        ),
    )

    /**
     * Shared storage. File import/export uses the Storage Access Framework
     * (ACTION_OPEN_DOCUMENT / ACTION_CREATE_DOCUMENT) only. The tree picker
     * (ACTION_OPEN_DOCUMENT_TREE) needs an approved persistent backup folder first; its
     * action string is a compile-time constant, so it shows up as a literal.
     */
    val sharedStorage = ApiRuleSet(
        title = "shared storage (use SAF ACTION_OPEN_DOCUMENT / ACTION_CREATE_DOCUMENT)",
        forbidden = listOf(
            "android/os/Environment", "android/provider/MediaStore",
            "android.intent.action.OPEN_DOCUMENT_TREE",
            "androidx/activity/result/contract/ActivityResultContracts\$OpenDocumentTree",
        ),
    )

    /**
     * Keys at rest depend only on each wallet's own password and a Keystore key with
     * setUserAuthenticationRequired(false): no biometrics, no dependence on the device
     * lock. setUserAuthenticationRequired itself can't be banned, because we call it with
     * false.
     */
    val noDeviceAuth = ApiRuleSet(
        title = "biometrics / device-lock-bound keys (keys depend only on wallet passwords)",
        forbidden = listOf(
            "android/hardware/biometrics/", "android/hardware/fingerprint/", "androidx/biometric/",
        ),
        exact = setOf(
            "setUserAuthenticationParameters", "setUserAuthenticationValidityDurationSeconds",
            "setUserAuthenticationValidWhileOnBody", "setUnlockedDeviceRequired",
            "setUserConfirmationRequired",
        ),
    )

    /** No USB: no hardware-wallet support and no USB host or accessory access. */
    val noUsb = ApiRuleSet(
        title = "USB (no hardware wallets, no USB host access)",
        forbidden = listOf("android/hardware/usb/"), // also matches "android.hardware.usb.*" literals
    )

    /**
     * The isolated wallet process never touches files: the app does all file I/O and
     * passes wallet data in through pipes it creates. The OS sandbox (isolated UID,
     * isolated_app SELinux domain) is the real barrier, and native code isn't scanned
     * here. This rule keeps the Kotlin side from even trying.
     */
    val isolatedNoFiles = ApiRuleSet(
        title = "file APIs (the isolated wallet process never touches files)",
        forbidden = listOf(
            "java/io/File", "java/io/FileInputStream", "java/io/FileOutputStream",
            "java/io/FileReader", "java/io/FileWriter", "java/io/RandomAccessFile",
            "java/nio/file/", "java/nio/channels/FileChannel",
            "android/content/ContentResolver", "android/database/sqlite/",
            "android/os/Environment", "android/provider/",
        ),
        exact = setOf(
            "getFilesDir", "getNoBackupFilesDir", "getCacheDir", "getCodeCacheDir", "getDataDir",
            "getDir", "getExternalFilesDir", "getExternalFilesDirs", "getExternalCacheDir",
            "getExternalCacheDirs", "getObbDir", "getObbDirs", "getDatabasePath",
            "openFileInput", "openFileOutput", "deleteFile", "fileList", "openOrCreateDatabase",
            "getSharedPreferences", "getContentResolver",
        ),
    )
}

/**
 * Scans the constant pool of every class file. Type references in classes, method and
 * field descriptors, generic signatures and string literals (reflection) all live in
 * CONSTANT_Utf8 entries, so checking those covers direct use, and use by name through
 * reflection when the name is a literal.
 */
abstract class ApiPolicyTask : DefaultTask() {
    @get:Input abstract val projectPath: Property<String>
    @get:Input abstract val networkAllowed: Property<Boolean>
    @get:Input abstract val prefsPackages: ListProperty<String>
    @get:Input abstract val isolated: Property<Boolean>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val jars: ListProperty<RegularFile>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val dirs: ListProperty<Directory>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val classDirs: ConfigurableFileCollection

    @TaskAction
    fun scan() {
        val found = sortedSetOf<String>()
        var scanned = 0
        val prefsAllowed = prefsPackages.get()
        fun check(classPath: String, input: InputStream) {
            scanned++
            val sets = buildList {
                if (!networkAllowed.get()) add(ApiRules.network)
                if (prefsAllowed.none { classPath.startsWith(it) }) add(ApiRules.unencryptedPrefs)
                add(ApiRules.sharedStorage)
                add(ApiRules.noDeviceAuth)
                add(ApiRules.noUsb)
                if (isolated.get()) add(ApiRules.isolatedNoFiles)
            }
            if (sets.isEmpty()) return
            for (s in ClassFileStrings.read(input)) {
                for (set in sets) set.violations(s).forEach { found += "$classPath -> $it  [${set.title}]" }
            }
        }
        val roots = dirs.get().map { it.asFile } + classDirs.files
        roots.filter(File::isDirectory).forEach { root ->
            root.walkTopDown().filter { it.isFile && it.name.endsWith(".class") }.forEach { f ->
                f.inputStream().use { check(f.relativeTo(root).invariantSeparatorsPath, it) }
            }
        }
        jars.get().map { it.asFile }.filter(File::isFile).forEach { jar ->
            ZipFile(jar).use { z ->
                z.entries().asSequence().filter { it.name.endsWith(".class") }.forEach { e ->
                    z.getInputStream(e).use { check(e.name, it) }
                }
            }
        }
        logger.lifecycle("policy: ${projectPath.get()}: scanned $scanned classes, ${found.size} violations")
        // Zero classes means the task was wired to the wrong inputs: fail instead of passing vacuously.
        if (scanned == 0) throw GradleException("POLICY: ${projectPath.get()}: no classes scanned (misconfigured check)")
        if (found.isNotEmpty()) {
            throw GradleException("POLICY: ${projectPath.get()} violates API rules:\n  " + found.joinToString("\n  "))
        }
    }
}

internal object ClassFileStrings {
    /** Returns every CONSTANT_Utf8 entry of a class file's constant pool. */
    fun read(input: InputStream): List<String> {
        val d = DataInputStream(input.buffered())
        if (d.readInt() != 0xCAFEBABE.toInt()) return emptyList()
        d.readUnsignedShort(); d.readUnsignedShort() // minor, major
        val count = d.readUnsignedShort()
        val out = ArrayList<String>()
        var i = 1
        while (i < count) {
            when (val tag = d.readUnsignedByte()) {
                1 -> out += d.readUTF()
                3, 4 -> d.skipNBytes(4)
                5, 6 -> { d.skipNBytes(8); i++ }
                7, 8, 16, 19, 20 -> d.skipNBytes(2)
                9, 10, 11, 12, 17, 18 -> d.skipNBytes(4)
                15 -> d.skipNBytes(3)
                else -> throw GradleException("Malformed class file: constant pool tag $tag")
            }
            i++
        }
        return out
    }
}

abstract class ManifestPolicyTask : DefaultTask() {
    @get:Input abstract val requestedPermissions: ListProperty<String>
    @get:Input abstract val signaturePermissions: ListProperty<String>
    @get:Input abstract val approvedExported: ListProperty<String>
    @get:Input abstract val release: Property<Boolean>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val manifest: RegularFileProperty
    @get:OutputFile abstract val report: RegularFileProperty

    @TaskAction
    fun verify() {
        val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val doc = f.newDocumentBuilder().parse(manifest.get().asFile)
        val ns = "http://schemas.android.com/apk/res/android"
        fun Element.a(n: String) = getAttributeNS(ns, n)
        fun elements(tag: String) = doc.getElementsByTagName(tag).let { l ->
            (0 until l.length).map { l.item(it) as Element }
        }

        val errors = mutableListOf<String>()
        val listA = requestedPermissions.get().toSet()
        val listB = signaturePermissions.get().toSet()

        // Storage permissions are never allowed, even if someone adds them to list A.
        (listA intersect NEVER_PERMISSIONS.keys).forEach { errors += "List A must not contain $it (${NEVER_PERMISSIONS[it]})" }

        // Requested permissions: A ∪ B only.
        val requested = (elements("uses-permission") + elements("uses-permission-sdk-23")).map { it.a("name") }
        (requested.toSet() intersect NEVER_PERMISSIONS.keys).forEach { errors += "Forbidden permission requested: $it (${NEVER_PERMISSIONS[it]})" }
        (requested.toSet() - listA - listB - NEVER_PERMISSIONS.keys).forEach { errors += "Permission not in list A or B: $it" }

        // Self-declared permissions: must be in B and signature-level.
        val declared = elements("permission")
        declared.forEach { p ->
            val name = p.a("name")
            if (name !in listB) errors += "Declared permission not in list B: $name"
            if (p.a("protectionLevel") != "signature") {
                errors += "Declared permission $name has protectionLevel='${p.a("protectionLevel")}', must be 'signature'"
            }
        }

        val app = elements("application").single()
        if (app.a("allowBackup") != "false") errors += "application must set allowBackup=false"
        if (app.a("usesCleartextTraffic") != "false") errors += "application must set usesCleartextTraffic=false"
        elements("uses-feature").map { it.a("name") }.filter { it.startsWith("android.hardware.usb") }
            .forEach { errors += "USB feature declared: $it (no USB)" }
        if (app.a("requestLegacyExternalStorage") == "true") errors += "application must not request legacy external storage"
        if (app.a("preserveLegacyExternalStorage") == "true") errors += "application must not preserve legacy external storage"
        if (release.get() && app.a("debuggable") == "true") errors += "application must not be debuggable"

        val services = elements("service")
        val wallet = services.filter { it.a("name").endsWith(".WalletService") }
        if (wallet.size != 1) errors += "expected exactly one WalletService, found ${wallet.size}"
        wallet.forEach {
            if (it.a("isolatedProcess") != "true") errors += "WalletService must be isolatedProcess=true"
            if (it.a("exported") != "false") errors += "WalletService must be exported=false"
        }

        val approved = approvedExported.get().toSet()
        (elements("activity") + elements("activity-alias") + services + elements("receiver") + elements("provider"))
            .filter { it.a("exported") == "true" }
            .map { it.a("name") }
            .filterNot { it in approved }
            .forEach { errors += "Exported component not approved: $it" }

        report.get().asFile.writeText(
            "requested=${requested.sorted()}\n" +
                "declared=${declared.map { it.a("name") + ":" + it.a("protectionLevel") }.sorted()}\n" +
                "errors=${errors.size}\n" + errors.joinToString("\n"),
        )
        if (errors.isNotEmpty()) throw GradleException("POLICY (manifest):\n  " + errors.joinToString("\n  "))
    }
}

/**
 * Never allowed, whatever list A says. Hard-coded here, not in the root build script,
 * so allowing one takes a change to this file. Value: the reason shown on failure.
 */
internal val NEVER_PERMISSIONS: Map<String, String> =
    listOf(
        "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "MANAGE_EXTERNAL_STORAGE",
        "READ_MEDIA_IMAGES", "READ_MEDIA_VIDEO", "READ_MEDIA_AUDIO",
        "READ_MEDIA_VISUAL_USER_SELECTED", "ACCESS_MEDIA_LOCATION", "MANAGE_MEDIA",
        "MANAGE_DOCUMENTS",
    ).associate { "android.permission.$it" to "files use SAF only" } +
        listOf("USE_BIOMETRIC", "USE_FINGERPRINT")
            .associate { "android.permission.$it" to "keys depend only on wallet passwords" }
