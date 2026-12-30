// AGP 9 compiles Kotlin by itself, so there is no Kotlin plugin here.
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "org.barqos.connect"
    compileSdk = 37

    defaultConfig {
        applicationId = "org.barqos.connect"
        minSdk = 26
        targetSdk = 37
        versionCode = 3
        versionName = "1.0-alpha.3"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    testOptions { unitTests.isIncludeAndroidResources = true }
}

dependencies {
    implementation(libs.activity)
    implementation(libs.appcompat)
    implementation(libs.coroutines.android)
    implementation(libs.lifecycle.runtime)
    implementation(libs.material)
    implementation(libs.recyclerview)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
}
