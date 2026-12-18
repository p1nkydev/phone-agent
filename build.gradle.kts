plugins {
    id("com.android.library") version "8.9.2" apply false
    id("com.android.application") version "8.9.2" apply false
    id("org.jetbrains.kotlin.jvm") version "2.1.10" apply false
    id("org.jetbrains.kotlin.android") version "2.1.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.10" apply false
}


// bcpkix 1.81 declares bounded ranges for these companion modules. Pin the
// same release across modules to avoid remote version-list lookups in CI.
subprojects {
    configurations.configureEach {
        resolutionStrategy.force(
            "org.bouncycastle:bcprov-jdk15to18:1.81",
            "org.bouncycastle:bcutil-jdk15to18:1.81"
        )
    }
}
