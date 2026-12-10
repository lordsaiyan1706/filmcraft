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

rootProject.name = "FilmCraft"

//include(":app")
//include(":core:design")
//include(":camera:capabilities")
//include(":camera:core")
include(":image-engine:core")
//include(":image-engine:gpu")
//include(":recipe:engine")
//include(":storage")
