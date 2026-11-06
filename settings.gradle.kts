pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "OpenVideoEdit"
include(":app")
// Corto Studio: the single-screen Compose editor, layered as domain -> data/media -> studio (UI).
include(":studio-domain", ":studio-data", ":studio-media", ":studio")
