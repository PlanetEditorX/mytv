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

rootProject.name = "mytv"

include(
    ":core:model",
    ":core:protocol",
    ":core:net",
    ":core:playlist",
    ":core:live",
    ":core:epg",
    ":core:plugins",
    ":core:diagnostics",
    ":core:config",
    ":features:live",
    ":features:vod",
    ":features:settings",
    ":features:plugins",
    ":platform:player-android",
    ":ui:theme",
    ":node-service",
    ":ijkplayer-java",
    ":apps:android-tv",
)
