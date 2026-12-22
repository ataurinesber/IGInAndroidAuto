// AGP 9 compile le Kotlin tout seul (pas de plugin kotlin-android)
plugins { id("com.android.application") }

android {
    namespace = "fr.igauto"
    compileSdk = 35
    defaultConfig {
        applicationId = "fr.igauto"
        minSdk = 26
        targetSdk = 35
        versionCode = 5
        versionName = "1.4"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
        // APK isolé pour tester sur un vrai téléphone sans toucher aux vrais messages.
        create("essai") {
            initWith(getByName("release"))
            applicationIdSuffix = ".essai"
        }
    }
    // INSTAGRAM (paquet écouté) : le vrai partout, le faux Instagram de sim/ pour « essai ».
    sourceSets {
        getByName("debug").kotlin.directories += "src/vrai/java"
        getByName("release").kotlin.directories += "src/vrai/java"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.car.app:app:1.7.0")
    testImplementation("junit:junit:4.13.2")
}
