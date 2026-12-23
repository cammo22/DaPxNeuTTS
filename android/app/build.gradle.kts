import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Firma stabile DaProd: la stessa chiave per ogni release, cosi' Android aggiorna
// sopra l'installazione esistente senza conflitti. La chiave NON sta nel repo:
// arriva da variabili d'ambiente (CI: secret GitHub; locale: percorso sul PC).
val keystorePath = System.getenv("DAPX_KEYSTORE") ?: ""
val keystorePass = System.getenv("DAPX_KEYSTORE_PASSWORD") ?: ""
val dapxKeyAlias = System.getenv("DAPX_KEY_ALIAS") ?: "daprod"
val dapxKeyPass = System.getenv("DAPX_KEY_PASSWORD") ?: keystorePass
val hasSigning = keystorePath.isNotEmpty() && File(keystorePath).exists()

android {
    namespace = "it.daprod.dapxneutts"
    compileSdk = 35
    defaultConfig {
        applicationId = "it.daprod.dapxneutts"
        minSdk = 24
        targetSdk = 35
        // versionCode crescente a ogni release: CI lo deriva dal tag (vX.Y.Z -> X*10000+Y*100+Z)
        versionCode = (System.getenv("DAPX_VERSION_CODE") ?: "2").toInt()
        versionName = System.getenv("DAPX_VERSION_NAME") ?: "0.2.0"
        ndk { abiFilters += "arm64-v8a" }
    }
    signingConfigs {
        if (hasSigning) create("daprod") {
            storeFile = File(keystorePath)
            storePassword = keystorePass
            keyAlias = dapxKeyAlias
            keyPassword = dapxKeyPass
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            if (hasSigning) signingConfig = signingConfigs.getByName("daprod")
        }
        debug {
            // Anche la debug usa la firma DaProd se presente: aggiornamenti senza conflitti.
            if (hasSigning) signingConfig = signingConfigs.getByName("daprod")
        }
    }
    buildFeatures { prefab = true }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    implementation(files("libs/neutts.aar"))
}
