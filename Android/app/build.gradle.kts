plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release signing comes from the environment (CI secrets) or from a local
// gradle.properties. Without it assembleRelease still runs, but it emits an
// unsigned APK on purpose: a debug-signed "release" gets a fresh certificate
// on every CI run and cannot update an already installed app.
val keystorePath: String? =
    System.getenv("TUNCLASH_KEYSTORE") ?: (findProperty("tunclash.keystore") as String?)
val keystoreFile = keystorePath?.let { file(it) }
val signingReady = keystoreFile?.exists() == true

android {
    namespace = "com.mihomo.tproxy"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.mihomo.tproxy"
        minSdk = 26
        targetSdk = 36
        versionCode = 25
        versionName = "1.6.4"
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        if (signingReady) {
            create("release") {
                storeFile = keystoreFile
                storePassword = System.getenv("TUNCLASH_KEYSTORE_PASSWORD")
                    ?: (findProperty("tunclash.keystorePassword") as String?)
                keyAlias = System.getenv("TUNCLASH_KEY_ALIAS")
                    ?: (findProperty("tunclash.keyAlias") as String?)
                keyPassword = System.getenv("TUNCLASH_KEY_PASSWORD")
                    ?: (findProperty("tunclash.keyPassword") as String?)
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signingReady) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            isMinifyEnabled = false
            applicationIdSuffix = ""
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.systemProperty("robolectric.logging", "stdout") }
        }
    }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.12.00"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("androidx.graphics:graphics-shapes:1.1.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core-ktx:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}