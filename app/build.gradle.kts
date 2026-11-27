plugins {
    id("com.android.application")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
}

if (file("google-services.json").exists()) { apply(plugin = "com.google.gms.google-services") }

android {
    namespace = "com.vulnspace.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.vulnspace.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "1.0.1"

        fun resolveConfig(vararg keys: String, defaultValue: String = ""): String {
            for (key in keys) {
                val envVal = providers.environmentVariable(key).orNull
                if (!envVal.isNullOrBlank()) return envVal
                val propVal = providers.gradleProperty(key).orNull
                if (!propVal.isNullOrBlank()) return propVal
            }
            val dotEnv = rootProject.file(".env")
            if (dotEnv.exists()) {
                val envMap = mutableMapOf<String, String>()
                dotEnv.readLines().forEach { rawLine ->
                    val line = rawLine.trim()
                    if (line.isNotEmpty() && !line.startsWith("#") && line.contains("=")) {
                        val parts = line.split("=", limit = 2)
                        envMap[parts[0].trim()] = parts[1].trim().removeSurrounding("\"").removeSurrounding("'")
                    }
                }
                for (key in keys) {
                    val v = envMap[key]
                    if (!v.isNullOrBlank()) return v
                }
            }
            return defaultValue
        }

        fun configString(vararg keys: String, defaultValue: String = ""): String {
            val value = resolveConfig(*keys, defaultValue = defaultValue)
            require(!value.contains('\n') && !value.contains('\r')) { "Invalid build configuration" }
            return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        }

        buildConfigField("String", "SUPABASE_URL", configString("VULNSPACE_SUPABASE_URL", "SUPABASE_URL"))
        buildConfigField("String", "SUPABASE_ANON_KEY", configString("VULNSPACE_SUPABASE_ANON_KEY", "SUPABASE_ANON_KEY"))
        buildConfigField("String", "AI_CLOUD_MODEL", configString("VULNSPACE_AI_CLOUD_MODEL", "AI_CLOUD_MODEL", defaultValue = "gemini-3.5-flash-lite"))

        val appCheckDebugToken = resolveConfig("VULNSPACE_APP_CHECK_DEBUG_TOKEN", "APP_CHECK_DEBUG_TOKEN", defaultValue = "")
        if (appCheckDebugToken.isNotBlank()) {
            resValue("string", "firebase_app_check_debug_token", appCheckDebugToken)
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    signingConfigs {
        val releaseStore = providers.environmentVariable("VULNSPACE_KEYSTORE").orNull
        if (!releaseStore.isNullOrBlank()) {
            create("production") {
                storeFile = file(releaseStore)
                storePassword = providers.environmentVariable("VULNSPACE_STORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("VULNSPACE_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("VULNSPACE_KEY_PASSWORD").get()
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.findByName("production")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
        freeCompilerArgs += listOf("-Xskip-metadata-version-check")
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    implementation("com.google.firebase:firebase-messaging:24.0.0")
    ksp("com.google.firebase:firebase-ai-ksp-processor:17.0.0")
    implementation("com.google.firebase:firebase-ai:18.2.0")
    implementation("com.google.firebase:firebase-ai-ondevice:16.0.0-beta08")
    implementation("com.google.firebase:firebase-appcheck-debug:20.1.0")
    implementation("com.google.firebase:firebase-appcheck-playintegrity:20.1.0")
    implementation("org.jsoup:jsoup:1.17.2")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    // AndroidX Core
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.activity:activity-compose:1.9.0")

    // Compose BOM
    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Navigation Compose
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // ViewModel Compose
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    // Supabase
    implementation(platform("io.github.jan-tennert.supabase:bom:3.0.3"))
    implementation("io.github.jan-tennert.supabase:postgrest-kt")
    implementation("io.github.jan-tennert.supabase:auth-kt")
    implementation("io.github.jan-tennert.supabase:realtime-kt")
    implementation("io.github.jan-tennert.supabase:functions-kt")

    // Serialization
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")

    // Ktor for Supabase (OkHttp engine required for WebSockets / Realtime)
    implementation(platform("io.ktor:ktor-bom:3.2.4"))
    androidTestImplementation(platform("io.ktor:ktor-bom:3.2.4"))
    implementation("io.ktor:ktor-client-okhttp")
    implementation("io.ktor:ktor-client-content-negotiation")
    implementation("io.ktor:ktor-serialization-kotlinx-json")

    // Credential Manager for Google Sign-In
    implementation("androidx.credentials:credentials:1.2.2")
    implementation("androidx.credentials:credentials-play-services-auth:1.2.2")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Security Crypto for EncryptedSharedPreferences / Keystore
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
    androidTestImplementation(platform("androidx.compose:compose-bom:2024.06.00"))
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
