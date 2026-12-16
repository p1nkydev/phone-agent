plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "dev.phoneagent.lab"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.phoneagent.lab"
        minSdk = 33
        targetSdk = 35
        versionCode = 16
        versionName = "0.4.2"
    }
    buildFeatures {
        compose = true
        aidl = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources {
            merges += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
            excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        }
    }
    // CI supplies the persistent keystore from outside the checkout.
    signingConfigs.getByName("debug") {
        val persistentKeystore = providers.environmentVariable("PHONE_AGENT_DEBUG_KEYSTORE").orNull
        if (persistentKeystore != null) {
            storeFile = file(persistentKeystore)
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
}
kotlin {
    jvmToolchain(17)
}
dependencies {
    implementation(project(":shell-runtime"))
    implementation(platform("androidx.compose:compose-bom:2025.03.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    testImplementation("junit:junit:4.13.2")
}


