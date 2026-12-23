plugins {
    id("com.android.library") version "8.7.3"
    id("org.jetbrains.kotlin.android") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

group = "com.qingning.eco"
version = "0.1.0"

android {
    namespace = "com.qingning.eco.qr"
    compileSdk = 35

    defaultConfig {
        minSdk = 24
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
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    // 二维码编码：zxing 只负责把登录码编成 BitMatrix，Canvas 逐模块画二维码（各端共用，不再各自复制）
    implementation("com.google.zxing:core:3.5.3")
    // 宿主 App 已通过组合构建依赖 qn-client：这里仅编译期引用 QrLoginFlow / QnBackend
    compileOnly("com.qingning.eco:qn-client:0.1.0")
}
