plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.goreecloud.notify"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.goreecloud.notify"
        minSdk = 26
        targetSdk = 36
        testInstrumentationRunner = "com.goreecloud.notify.ProfileQualification"
        versionCode = 1
        versionName = "0.1.0"
        manifestPlaceholders["notifyLabel"] = "GoreeCloud Notify"
    }

    buildTypes {
        debug {
            // Side-by-side test package; never replace the family's installed app.
            applicationIdSuffix = if (providers.gradleProperty("isolatedConsentQualification").orNull == "true") ".qualification" else ".preview"
            versionNameSuffix = "-preview"
            manifestPlaceholders["notifyLabel"] = if (providers.gradleProperty("isolatedConsentQualification").orNull == "true") "Notify isolated qualification" else "GoreeCloud Notify Preview"
        }
        release {
            isMinifyEnabled = false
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
}

dependencies {
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.ui:ui:1.9.4")
    implementation("androidx.compose.foundation:foundation:1.9.4")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
}
