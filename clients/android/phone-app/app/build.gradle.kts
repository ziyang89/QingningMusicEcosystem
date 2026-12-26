import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 正式发布签名：读取工程根目录 signing.properties（本地文件，不入库）；
// 文件缺失时回退到 debug 签名，保证开源仓库 clone 后无需私钥也能编译调试。
val releaseSignFile = rootProject.file("signing.properties")
val releaseSignProps = Properties().apply {
    if (releaseSignFile.exists()) releaseSignFile.inputStream().use { load(it) }
}

android {
    namespace = "com.qingning.phonemusic"
    compileSdk = 35
    buildToolsVersion = "34.0.0"

    defaultConfig {
        applicationId = "com.qingning.phonemusic"
        minSdk = 24
        targetSdk = 35
        versionCode = 21
        versionName = "2.0.2"
        // 手机竖屏，不做多语言；文案全部中文硬编码在 Compose 里
        resourceConfigurations += listOf("zh", "en")
    }

    // 正式发布签名，v1 + v2 双签：旧版小米电视等只认 v1 的固件也能装
    signingConfigs {
        create("release") {
            if (releaseSignFile.exists()) {
                storeFile = file(releaseSignProps.getProperty("storeFile"))
                storePassword = releaseSignProps.getProperty("storePassword")
                keyAlias = releaseSignProps.getProperty("keyAlias")
                keyPassword = releaseSignProps.getProperty("keyPassword")
            }
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = false
        }
    }

    buildTypes {
        // 调试包也复用正式签名：可直接覆盖安装在已登录的 release 版上，本地联调不用卸载重登
        debug {
            signingConfig = if (releaseSignFile.exists()) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
        release {
            isMinifyEnabled = false
            // 手机用 release 包：debuggable=false 安装时系统会做 dex2oat AOT 编译，冷启动与帧率更好
            signingConfig = if (releaseSignFile.exists()) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.media3:media3-exoplayer:1.5.0")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.0")
    implementation("androidx.media3:media3-session:1.5.0")
    implementation("androidx.media3:media3-datasource-okhttp:1.5.0")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // 共享客户端模块（青柠音乐生态版）：后端 / 选路 / 会话 / 快照
    implementation("com.qingning.eco:qn-client:0.1.0")
    implementation("io.coil-kt:coil-compose:2.7.0")

    // 扫码连接（1.1.2）：CameraX 相机预览 + 分析；二维码解码（ZXing）走 qn-client 的 QrDecoder
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")

    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.ui:ui-tooling-preview")
}
