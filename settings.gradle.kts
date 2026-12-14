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
    }
}
rootProject.name = "PhoneAgentLab"
include(":app")
