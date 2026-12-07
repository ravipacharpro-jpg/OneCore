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

rootProject.name = "OneCore"
include(":app")
include(":core:design")
include(":core:vault")
include(":core:orchestrator")
include(":feature:chat")
include(":feature:browser")
include(":feature:terminal")
