pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        maven("https://maven-central.storage-download.googleapis.com/maven2/") // espejo de Maven Central de Google: evita los 429 de repo.maven.apache.org en la Action
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") // espejo de Maven Central de Google: evita los 429 de repo.maven.apache.org en la Action
        mavenCentral()
    }
}

rootProject.name = "Pixa by DSK"
include(":app")
include(":ml")
