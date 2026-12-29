rootProject.name = "OmniQuest"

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
        maven("https://jitpack.io")
    }
}

include(":app")
include(":core:model")
include(":core:designsystem")
include(":core:adb")
include(":core:database")
include(":core:system")

include(":core:shizuku-server")
include(":core:installerx-hidden-api")
include(":core:appops")
include(":core:carplay")
include(":core:androidauto")
include(":core:hicar")
include(":core:carlink")
include(":core:carlife")

include(":quest-ui")
project(":quest-ui").projectDir = file(
    providers.gradleProperty("questUiDir").orElse(
        if (file("../visionos-ui-for-quest/quest-ui").isDirectory) {
            "../visionos-ui-for-quest/quest-ui"
        } else {
            "../vision os design for quest/quest-ui"
        }
    ).get()
)

include(":omnispace-hud")
