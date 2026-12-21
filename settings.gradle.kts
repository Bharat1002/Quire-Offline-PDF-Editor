pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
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

rootProject.name = "QuireOfflinePdfEditor"

include(":app")
include(":core:model")
include(":core:common")
include(":core:database")
include(":core:pdf-engine")
include(":core:ui")
include(":core:testing")
include(":feature:home")
include(":feature:viewer")
include(":feature:tools")
include(":baselineprofile")
