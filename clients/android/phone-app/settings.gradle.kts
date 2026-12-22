pluginManagement {
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

rootProject.name = "FnMusicPhone"
include(":app")

// 共享客户端模块（纯 JVM Kotlin 库）：与 TV / 平板 / 车机 / 桌面端共用同一份选路、后端与缓存实现
includeBuild("../qn-client") {
    dependencySubstitution {
        substitute(module("com.qingning.eco:qn-client")).using(project(":"))
    }
}
