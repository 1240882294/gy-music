plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.gymusic.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.gymusic.app"
        minSdk = 26          // 26+ 才稳定支持 MediaSession 的前台服务与通知样式
        targetSdk = 34
        versionCode = 57
        versionName = "0.10.47"
    }

    // 固定调试证书：仓库里自带一份，保证每次 CI 打出来的包签名一致，
    // 用户升级时可以直接覆盖安装，不会因为签名变化而必须先卸载。
    signingConfigs {
        create("release") {
            storeFile = rootProject.file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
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
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    debugImplementation("androidx.compose.ui:ui-tooling")

    // 播放内核：Media3 的 MediaSessionService 负责后台播放、锁屏控制、蓝牙按键
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-session:1.3.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.3.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // 专辑封面：只做列表缩略图，不需要大图缓存策略
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
}

/**
 * 更新日志的本地副本。
 *
 * 「更新内容」原本只从服务端 changelog 接口取，服务端还停在旧版本时（自建部署很常见，
 * 升客户端不一定会升服务端），客户端就会把比自己还旧的日志当成全部，新版本一条都看不到。
 * 源文件只有 services/server/changelog.json 一份，构建时拷进 assets 当兜底，
 * 服务端有同版本条目时以服务端为准（文案可能被热修）。
 */
val syncChangelog by tasks.registering(Copy::class) {
    from(rootProject.file("../../services/server/changelog.json"))
    into("src/main/assets")
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(syncChangelog) }
