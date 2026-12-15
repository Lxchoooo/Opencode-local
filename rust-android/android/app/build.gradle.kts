plugins { id("com.android.application") }
android {
    namespace = "ai.opencode.rust"
    compileSdk = 35
    defaultConfig {
        applicationId = "ai.opencode.local.rust"
        minSdk = 26
        targetSdk = 35
        versionCode = 10
        versionName = "0.10.0-rust-preview"
        ndk { abiFilters += providers.gradleProperty("testAbi").orElse("arm64-v8a").get() }
    }
    signingConfigs {
        create("preview") {
            storeFile = file(System.getenv("RUST_KEYSTORE") ?: "missing.keystore")
            storePassword = System.getenv("RUST_STORE_PASSWORD")
            keyAlias = "opencode-rust"
            keyPassword = System.getenv("RUST_STORE_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            if (System.getenv("RUST_KEYSTORE") != null) signingConfig = signingConfigs.getByName("preview")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    packaging { jniLibs { useLegacyPackaging = false } }
}
