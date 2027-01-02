plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.androidcode.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.auroracode.app"
        minSdk = 28
        targetSdk = 36
        versionCode = 10
        versionName = "2.2.0"
        ndk { abiFilters += "arm64-v8a" }
    }

    signingConfigs {
        create("release") {
            val passFile = rootProject.file("keys/androidcode.pass")
            val pass = System.getenv("ANDROIDCODE_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
                ?: passFile.takeIf { it.exists() }?.readText()?.trim()
                ?: "aurora-local-only"
            storeFile = rootProject.file("keys/androidcode.jks")
            storePassword = pass
            val aliasFile = rootProject.file("keys/androidcode.alias")
            keyAlias = System.getenv("ANDROIDCODE_KEY_ALIAS")?.takeIf { it.isNotBlank() }
                ?: aliasFile.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
                ?: "aurora"
            keyPassword = pass
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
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
        buildConfig = true
    }
    lint {
        checkReleaseBuilds = false
        disable += "RestrictedApi"
    }
    packaging {
        jniLibs.useLegacyPackaging = true
        jniLibs.keepDebugSymbols += setOf(
            "**/libldmusl.so", "**/libacstdcxx.so", "**/libacgcc.so", "**/libopencode.so",
            "**/libclaude.so", "**/libroot.so", "**/libprootloader.so", "**/libacpty.so",
        )
        resources.excludes += setOf("META-INF/*.kotlin_module", "META-INF/AL2.0", "META-INF/LGPL2.1")
    }
    androidResources {
        noCompress += "zip"
    }
}

dependencies {
    val compose = platform("androidx.compose:compose-bom:2025.02.00")
    implementation(compose)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.wireguard.android:tunnel:1.0.20230706")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.lsposed.hiddenapibypass:hiddenapibypass:6.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
