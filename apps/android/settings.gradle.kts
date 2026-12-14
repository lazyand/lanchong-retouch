pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google(); mavenCentral()
        // AndroidLibRaw（LibRaw RAW 显影）经 JitPack 分发
        maven { url = uri("https://jitpack.io") }
    }
}
rootProject.name = "LanChong"
include(":app")
