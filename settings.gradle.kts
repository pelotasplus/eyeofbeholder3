rootProject.name = "eyeofbeholder3"

pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

include(":engine")
include(":probe")
include(":app")
include(":androidApp")
include(":agentServer")
