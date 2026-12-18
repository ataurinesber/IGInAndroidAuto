// AGP 9 compile le Kotlin tout seul (pas de plugin kotlin-android)
plugins { id("com.android.application") }

android {
    namespace = "fr.igauto"
    compileSdk = 35
    defaultConfig {
        applicationId = "fr.igauto"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "1.2"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    testImplementation("junit:junit:4.13.2")
}
