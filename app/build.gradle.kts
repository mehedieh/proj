plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.mehedi.fndrcam"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mehedi.ckmra"
        minSdk = 29
        // Google Play: new apps and updates must target API 36 since Aug 31, 2026
        targetSdk = 36
        // The release workflow passes these from the git tag (v2.0.0 -> 2.0.0) and the run number.
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionName = (project.findProperty("versionName") as String?) ?: "2.0.0"
        // Play builds (-PplayStore=true) hide the bKash "Buy me a coffee" sheet: Google Play's
        // payments policy doesn't allow in-app links to payment methods outside Play billing.
        val playStore = (project.findProperty("playStore") as String?) == "true"
        buildConfigField("boolean", "SHOW_DONATE", (!playStore).toString())
    }

    // Release signing comes from environment variables (GitHub secrets in CI).
    // The keystore itself is never committed.
    val keystorePath = System.getenv("CKMRA_KEYSTORE")
    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("CKMRA_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("CKMRA_KEY_ALIAS")
                keyPassword = System.getenv("CKMRA_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            if (keystorePath != null) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
        viewBinding = true
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("androidx.heifwriter:heifwriter:1.1.0")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    testImplementation("junit:junit:4.13.2")
}
