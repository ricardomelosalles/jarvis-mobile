plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.jarvis.mobile"
    compileSdk = 35

    // Assinatura própria e secreta: só o GitHub do Ricardo consegue assinar atualizações do JARVIS.
    // A chave vem dos Secrets (JARVIS_KEYSTORE e JARVIS_KEY_SENHA); sem ela, o GitHub nem gera o APK.
    val chaveJarvis = file("jarvis.jks")
    signingConfigs {
        create("jarvis") {
            storeFile = chaveJarvis
            storePassword = System.getenv("JARVIS_KEY_SENHA") ?: ""
            keyAlias = "jarvis"
            keyPassword = System.getenv("JARVIS_KEY_SENHA") ?: ""
        }
    }

    defaultConfig {
        applicationId = "com.jarvis.mobile"
        minSdk = 26
        targetSdk = 35
        // Cada build do GitHub recebe um número maior: é assim que o app sabe que há atualização
        val numeroDoBuild = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 4
        versionCode = numeroDoBuild
        versionName = "0.4.$numeroDoBuild"

        // Etapa 3: endereço e senha da função de IA (vêm dos Secrets do GitHub)
        buildConfigField("String", "JARVIS_URL", "\"${System.getenv("JARVIS_URL") ?: ""}\"")
        buildConfigField("String", "JARVIS_TOKEN", "\"${System.getenv("JARVIS_TOKEN") ?: ""}\"")
    }

    buildTypes {
        debug {
            if (chaveJarvis.exists()) signingConfig = signingConfigs.getByName("jarvis")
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
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    // Etapa 2: ouvir a palavra "Jarvis" sem internet
    implementation("com.alphacephei:vosk-android:0.3.75@aar")
    implementation("net.java.dev.jna:jna:5.18.1@aar")

    // Testes automáticos das regras (rodam no GitHub antes de gerar o APK)
    testImplementation("junit:junit:4.13.2")
}

// Se um teste falhar, mostra no GitHub qual frase deu errado
tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
