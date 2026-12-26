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

rootProject.name = "FnMusicTVLegacy"
include(":app")

// 共享生态版客户端：兼容旧 Android 版本的 UI 保留，服务端接口使用青柠音乐生态 API。
includeBuild("../qn-client") {
    dependencySubstitution {
        substitute(module("com.qingning.eco:qn-client")).using(project(":"))
    }
}
