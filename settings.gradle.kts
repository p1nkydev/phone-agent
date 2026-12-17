pluginManagement {
    repositories {
        google()
        mavenCentral()
        // Alternate official Maven Central HTTPS endpoint (Sonatype).
        maven { url = uri("https://repo1.maven.org/maven2/") }
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Alternate official Maven Central HTTPS endpoint (Sonatype).
        maven { url = uri("https://repo1.maven.org/maven2/") }
        maven {
            url = uri("https://jitpack.io")
            content { includeGroupByRegex("com\\.github\\.MuntashirAkon.*") }
        }
    }
}
rootProject.name = "PhoneAgentLab"
include(":app", ":domain", ":data", ":telephony", ":voice", ":shell-runtime", ":diagnostics")

