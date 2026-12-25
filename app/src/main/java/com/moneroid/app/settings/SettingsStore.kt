package com.moneroid.app.settings

import android.annotation.SuppressLint
import android.app.LocaleManager
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeSetting {
    /** Default: follow the system light/dark setting. */
    SYSTEM,
    LIGHT,
    DARK,
    ;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

/**
 * The app's languages (docs/UI.md: English and German). Each is
 * shown in its own name, never translated and with no flag.
 */
enum class AppLanguage(val tag: String?, val nativeName: String?) {
    /** Follow the system language. */
    SYSTEM(null, null),
    ENGLISH("en", "English"),
    GERMAN("de", "Deutsch"),
    ;

    companion object {
        fun ofTag(tag: String?): AppLanguage =
            entries.firstOrNull { it.tag != null && it.tag == tag?.substringBefore('-') } ?: SYSTEM
    }
}

/**
 * Non-sensitive UI preferences ONLY, in plain SharedPreferences.
 *
 * Project rule: only non-sensitive UI preferences may go in unencrypted storage;
 * everything else goes through :crypto-storage. The theme lives here on purpose: the
 * lock screen must render in the right theme before the Keystore key is unlocked. No
 * dependency is needed (DataStore would add one), and backups are disabled.
 */
class SettingsStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("ui_settings", Context.MODE_PRIVATE)

    private val _theme = MutableStateFlow(readTheme())
    val theme: StateFlow<ThemeSetting> = _theme.asStateFlow()

    private fun readTheme(): ThemeSetting =
        // Unknown or corrupted value: fall back to the default.
        ThemeSetting.entries.firstOrNull { it.name == prefs.getString(KEY_THEME, null) }
            ?: ThemeSetting.SYSTEM

    fun setTheme(value: ThemeSetting) {
        if (value == _theme.value) return
        prefs.edit().putString(KEY_THEME, value.name).apply()
        _theme.value = value
        applyPlatformNightMode(value)
    }

    /**
     * Android 12+: tell the system about the app's choice, so the launch screen,
     * window background and values-night resources match before Compose draws. On
     * Android 10/11 the override applies in Compose and the window (MainActivity).
     */
    private fun applyPlatformNightMode(value: ThemeSetting) {
        if (Build.VERSION.SDK_INT < 31) return
        context.getSystemService(UiModeManager::class.java).setApplicationNightMode(
            when (value) {
                ThemeSetting.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                ThemeSetting.LIGHT -> UiModeManager.MODE_NIGHT_NO
                ThemeSetting.DARK -> UiModeManager.MODE_NIGHT_YES
            },
        )
    }

    private val _language = MutableStateFlow(readLanguage())
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    /**
     * Android 13+: the system's per-app language (LocaleManager), which also shows in
     * system Settings › Apps › Moneroid › Language; the system keeps it. Android 10–12 has
     * no such setting: the choice is kept here and applied by [wrap] in MainActivity.
     * No AppCompat (it would add a dependency for this alone).
     */
    private fun readLanguage(): AppLanguage =
        if (Build.VERSION.SDK_INT >= 33) {
            val l = context.getSystemService(LocaleManager::class.java).applicationLocales
            if (l.isEmpty) AppLanguage.SYSTEM else AppLanguage.ofTag(l[0].toLanguageTag())
        } else {
            AppLanguage.entries.firstOrNull { it.name == prefs.getString(KEY_LANGUAGE, null) } ?: AppLanguage.SYSTEM
        }

    /** Returns true if the caller must recreate the activity (Android 10–12). */
    fun setLanguage(value: AppLanguage): Boolean {
        if (value == _language.value) return false
        _language.value = value
        if (Build.VERSION.SDK_INT >= 33) {
            // The system recreates the activity itself.
            context.getSystemService(LocaleManager::class.java).applicationLocales =
                value.tag?.let { LocaleList.forLanguageTags(it) } ?: LocaleList.getEmptyLocaleList()
            return false
        }
        // commit, not apply: the activity is recreated next and reads it in attachBaseContext.
        @SuppressLint("ApplySharedPref")
        prefs.edit().putString(KEY_LANGUAGE, value.name).commit()
        return true
    }

    // Auto-lock after this many minutes without input (Settings › Wallet). App-wide, plain
    // prefs like theme: it holds no secret (docs/ARCHITECTURE.md "Storage rule").
    private val _autoLock = MutableStateFlow(prefs.getInt(KEY_AUTO_LOCK, DEFAULT_AUTO_LOCK).takeIf { it in AUTO_LOCK_CHOICES } ?: DEFAULT_AUTO_LOCK)
    val autoLockMinutes: StateFlow<Int> = _autoLock.asStateFlow()

    fun setAutoLockMinutes(minutes: Int) {
        if (minutes !in AUTO_LOCK_CHOICES) return
        _autoLock.value = minutes
        prefs.edit().putInt(KEY_AUTO_LOCK, minutes).apply()
    }

    // Interface › Hide balances: amounts masked until tapped (docs/UI.md). Not a secret either.
    private val _hideBalances = MutableStateFlow(prefs.getBoolean(KEY_HIDE_BALANCES, false))
    val hideBalances: StateFlow<Boolean> = _hideBalances.asStateFlow()

    fun setHideBalances(value: Boolean) {
        _hideBalances.value = value
        prefs.edit().putBoolean(KEY_HIDE_BALANCES, value).apply()
    }

    // Home: whether the transaction list is unfolded.
    private val _transactionsOpen = MutableStateFlow(prefs.getBoolean(KEY_TRANSACTIONS_OPEN, true))
    val transactionsOpen: StateFlow<Boolean> = _transactionsOpen.asStateFlow()

    fun setTransactionsOpen(value: Boolean) {
        _transactionsOpen.value = value
        prefs.edit().putBoolean(KEY_TRANSACTIONS_OPEN, value).apply()
    }

    /** The first-launch root warning was acknowledged: shown once. */
    val rootWarningAcknowledged: Boolean get() = prefs.getBoolean(KEY_ROOT_WARNING, false)

    fun acknowledgeRootWarning() {
        prefs.edit().putBoolean(KEY_ROOT_WARNING, true).apply()
    }

    /** The first-launch guide was finished or skipped. */
    val guideSeen: Boolean get() = prefs.getBoolean(KEY_GUIDE, false)

    fun setGuideSeen() {
        prefs.edit().putBoolean(KEY_GUIDE, true).apply()
    }

    companion object {
        private const val KEY_GUIDE = "guide_seen"
        private const val KEY_HIDE_BALANCES = "hide_balances"
        private const val KEY_TRANSACTIONS_OPEN = "transactions_open"
        private const val KEY_ROOT_WARNING = "root_warning_ack"

        /** Monero GUI's default is 10. */
        const val DEFAULT_AUTO_LOCK = 10
        val AUTO_LOCK_CHOICES = listOf(1, 5, 10, 15, 30)
        private const val KEY_AUTO_LOCK = "auto_lock_minutes"
        private const val KEY_THEME = "theme"
        private const val KEY_LANGUAGE = "language"

        /** Android 10–12: an activity context in the chosen language (attachBaseContext). */
        fun wrap(base: Context): Context {
            if (Build.VERSION.SDK_INT >= 33) return base
            val name = base.getSharedPreferences("ui_settings", Context.MODE_PRIVATE).getString(KEY_LANGUAGE, null)
            val tag = AppLanguage.entries.firstOrNull { it.name == name }?.tag ?: return base
            val config = Configuration(base.resources.configuration)
            config.setLocales(LocaleList(Locale.forLanguageTag(tag)))
            return base.createConfigurationContext(config)
        }
    }
}
