plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.omniquest.app"
    compileSdk = 36

    // 本地构建可选注入 CarPlay 离线 MFi 凭证（与 DiPlay 官方一致，不提交至 Git）
    val localCarPlayAuthAssets = providers.environmentVariable("DIPLAY_AUTH_ASSETS_DIR")
        .orNull?.let { file(it).canonicalFile }
        ?: file("local-auth-assets").takeIf { it.isDirectory }
    if (localCarPlayAuthAssets != null) {
        sourceSets.getByName("main").assets.srcDir(localCarPlayAuthAssets)
    }

    // Optional slim package for devices where app artwork and animated orbit icons should be
    // resolved from each installed APK / static fallbacks instead of bundled snapshots.
    // The normal release keeps these assets for the richest offline home-screen appearance.
    // Add -PomniNoPrerenderedGlass=true to also use the realtime glass shader instead of the
    // bundled 512px icon frames. This saves more space but changes the icon rendering path.
    if (providers.gradleProperty("omniLiteAssets").orNull == "true") {
        val omitPrerenderedGlass = providers.gradleProperty("omniNoPrerenderedGlass").orNull == "true"
        val liteAssets = layout.buildDirectory.dir("liteAssets")
        val prepareLiteAssets = tasks.register<Sync>("prepareLiteAssets") {
            from("src/main/assets") {
                exclude("store_artwork/**", "scan_orbit/**")
                if (omitPrerenderedGlass) exclude("prism/**")
            }
            into(liteAssets)
        }
        val liteAssetDirs = buildList<Any> {
            add(liteAssets)
            // Keep locally injected CarPlay credentials available in the candidate build.
            localCarPlayAuthAssets?.let { add(it) }
        }
        sourceSets.getByName("main").assets.setSrcDirs(liteAssetDirs)
        tasks.named("preBuild").configure { dependsOn(prepareLiteAssets) }
    }

    defaultConfig {
        applicationId = "com.mashiro.omniquest"
        val ruleKey = providers.gradleProperty("cleanerRulePublicKey").orNull.orEmpty()
        require(ruleKey.isEmpty() || ruleKey.matches(Regex("[A-Za-z0-9+/]{43}=")))
        buildConfigField("String", "CLEANER_RULE_KEY", "\"$ruleKey\"")
        minSdk = 29
        targetSdk = 34
        versionCode = 6
        versionName = "2.0.1"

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
    testImplementation("org.mockito:mockito-core:5.12.0")
    implementation("androidx.media3:media3-exoplayer:1.9.2")
    implementation("net.i2p.crypto:eddsa:0.3.0")
    implementation("org.whispersystems:curve25519-java:0.5.0")
    implementation("org.conscrypt:conscrypt-android:2.5.3")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.80")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    implementation("com.google.ai.edge.litert:litert:1.4.2")
    implementation("com.google.ai.edge.litert:litert-gpu:1.4.2")
    implementation("com.google.ai.edge.litert:litert-gpu-api:1.4.2")
    compileOnly(project(":core:installerx-hidden-api"))
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(project(":quest-ui"))
    implementation(project(":core:adb"))
    implementation(project(":core:database"))
    implementation(project(":core:system"))
    implementation(project(":core:shizuku-server"))
    implementation(project(":core:appops"))
    implementation(project(":core:carplay"))
    implementation(project(":core:androidauto"))
    implementation(project(":core:hicar"))
    implementation(project(":core:carlink"))
    implementation(project(":core:carlife"))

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
