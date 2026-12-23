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

rootProject.name = "qn-qr-ui"

// 依赖共享客户端库 qn-client（QrLoginFlow / QnBackend）；由宿主工程的组合构建替换为本地工程
includeBuild("../qn-client") {
    dependencySubstitution {
        substitute(module("com.qingning.eco:qn-client")).using(project(":"))
    }
}
