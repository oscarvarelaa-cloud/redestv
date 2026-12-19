plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "cl.redestv.tv"
    compileSdk = 34
    defaultConfig {
        applicationId = "cl.redestv.tv"
        minSdk = 23
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        // Dirección del servidor del panel (se cambia al compilar con -PserverUrl=...)
        val url = (project.findProperty("serverUrl") as String?)?.takeIf { it.isNotBlank() } ?: "http://192.168.50.85:8080"
        buildConfigField("String", "SERVER_URL", "\"" + url.trimEnd('/') + "\"")
    }
    buildFeatures { buildConfig = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
dependencies {
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
}
