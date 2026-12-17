plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "dev.phoneagent.diagnostics"
    compileSdk = 35
    defaultConfig { minSdk = 33 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    api(project(":domain"))
    implementation(project(":data"))
    implementation(project(":telephony"))
    implementation(project(":shell-runtime"))
    testImplementation("junit:junit:4.13.2")
}
