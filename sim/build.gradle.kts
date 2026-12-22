plugins { id("com.android.application") }

android {
    namespace = "fr.igauto.sim"
    compileSdk = 35
    defaultConfig { applicationId = "fr.igauto.sim"; minSdk = 26; targetSdk = 35 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    flavorDimensions += "cible"
    productFlavors {
        create("emulateur") { dimension = "cible"; applicationId = "com.instagram.android" }
        create("telephone") { dimension = "cible"; applicationId = "fr.igauto.sim" }
    }
}
dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.car.app:app:1.7.0")
}
