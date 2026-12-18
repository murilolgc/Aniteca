plugins {
    id("com.android.application"); id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose"); id("org.jetbrains.kotlin.plugin.serialization")
}
android {
    namespace = "app.midiahub"; compileSdk = 34
    defaultConfig { applicationId = "app.midiahub"; minSdk = 26; targetSdk = 34; versionCode = 51; versionName = "0.19.11" }
    // Assinatura fixa "Aniteca": só existe no GitHub Actions (segredos do repositório). Sem ela, usa a chave de teste.
    val keyPath = System.getenv("ANITECA_KEYSTORE")
    val hasKey = keyPath != null && file(keyPath).exists()
    signingConfigs {
        if (hasKey) create("aniteca") {
            storeFile = file(keyPath!!); storePassword = System.getenv("ANITECA_STORE_PASSWORD")
            keyAlias = System.getenv("ANITECA_KEY_ALIAS"); keyPassword = System.getenv("ANITECA_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = if (hasKey) signingConfigs.getByName("aniteca") else signingConfigs.getByName("debug")
        }
    }
    lint { checkReleaseBuilds = false; abortOnError = false }   // aviso do Media3 (UnstableApi) não derruba a compilação
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jsoup:jsoup:1.17.2")
    implementation("io.coil-kt.coil3:coil-compose:3.0.4")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.0.4")
    implementation("io.coil-kt.coil3:coil-gif:3.0.4")
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.8.5")
}
