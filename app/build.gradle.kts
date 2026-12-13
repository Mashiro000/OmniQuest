plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.omniquest.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mashiro.omniquest"
        minSdk = 29
        targetSdk = 34
        versionCode = 3
        versionName = "1.1.1"

        // Quest 2 / Pro / 3 / 3S 仅需 arm64-v8a，剔除 x86 / x86_64 / armeabi-v7a 原生库
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Release 需可安装做真机验收：本机没有独立 release 签名材料
            // （新建 keystore 被工作区安全策略拦截），因此复用 SDK 的 debug keystore。
            // 这样 release APK 能直接 adb install；正式分发前应替换为独立 release keystore，
            // 否则与 debug 版同签名、无法用于商店上传。
            signingConfig = signingConfigs.getByName("debug")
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
        buildConfig = true
        aidl = true
    }
    packaging {
        dex {
            // minSdk>=28 默认以未压缩方式打包 .dex；开启 legacy packaging 可大幅压缩 APK 体积
            useLegacyPackaging = true
        }
        jniLibs.useLegacyPackaging = true
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/INDEX.LIST",
                "META-INF/versions/**/OSGI-INF/MANIFEST.MF",
                "META-INF/*.kotlin_module",
                "DebugProbesKt.bin",
                // BouncyCastle 后量子加密参数表（ADB RSA 签名不使用）
                "org/bouncycastle/pqc/**",
                "org/bouncycastle/x509/*.properties"
            )
        }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.80")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    compileOnly(project(":core:installerx-hidden-api"))
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(project(":quest-ui"))
    implementation(project(":core:adb"))
    implementation(project(":core:database"))
    implementation(project(":core:system"))
    implementation(project(":core:shizuku-server"))
    implementation(project(":core:appops"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.coil.compose)

    // MetaVRX（Meta Spatial SDK）：给外部导航栏做真正的空间锚定（WindowModifier.anchor）。
    implementation(platform(libs.metavrx.bom))
    implementation(libs.metavrx.layout.compose)
    implementation(libs.metavrx.layout.window.compose)
    implementation(libs.metavrx.uiset.compose)
}
