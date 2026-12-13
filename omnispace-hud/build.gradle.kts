plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.omniquest.omnispace"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mashiro.omniquest.omnispace"
        minSdk = 34
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        ndk { abiFilters.add("arm64-v8a") }
    }

    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes.add("META-INF/LICENSE") }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:designsystem"))
    implementation(project(":quest-ui"))
    val spatialSdk = "0.15.0"
    implementation("com.meta.spatial:meta-spatial-sdk-toolkit:$spatialSdk")
    implementation("com.meta.spatial:meta-spatial-sdk-vr:$spatialSdk")
    implementation("com.meta.spatial:meta-spatial-sdk-compose:$spatialSdk")
    implementation("com.meta.spatial:meta-spatial-sdk-isdk:$spatialSdk")
    implementation(platform("androidx.compose:compose-bom:2026.02.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended:1.7.8")
    testImplementation(libs.junit)
}
