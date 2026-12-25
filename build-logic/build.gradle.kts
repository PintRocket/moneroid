plugins {
    `kotlin-dsl`
}

dependencies {
    // Only the public AGP API, and only at compile time: the real AGP comes from the
    // root build's plugin classpath.
    compileOnly("com.android.tools.build:gradle-api:${libs.versions.agp.get()}")
}

gradlePlugin {
    plugins {
        register("policy") {
            id = "moneroid.policy"
            implementationClass = "PolicyPlugin"
        }
    }
}
