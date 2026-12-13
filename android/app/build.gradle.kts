import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun zettleSetting(key: String, env: String, default: String = ""): String =
    providers.gradleProperty(key).orNull ?: localProperties.getProperty(key) ?: System.getenv(env) ?: default

// Matches the version used by the official example app at github.com/iZettle/sdk-android.
val zettleSdkVersion = "2.66.3"

android {
    namespace = "com.fppzettle.terminal"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.fppzettle.terminal"
        minSdk = 23
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        resValue("string", "zettle_client_id", zettleSetting("zettle.clientId", "ZETTLE_CLIENT_ID"))
        resValue("string", "zettle_redirect_scheme", zettleSetting("zettle.redirectScheme", "ZETTLE_REDIRECT_SCHEME", "fppzettle"))
        resValue("string", "zettle_redirect_host", zettleSetting("zettle.redirectHost", "ZETTLE_REDIRECT_HOST", "login"))
        buildConfigField("boolean", "ZETTLE_DEV_MODE", zettleSetting("zettle.devMode", "ZETTLE_DEV_MODE", "false").toBoolean().toString())
    }

    buildFeatures {
        buildConfig = true
        resValues = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources {
            excludes += "META-INF/*.kotlin_module"
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("com.zettle.sdk:core:$zettleSdkVersion")
    implementation("com.zettle.sdk.feature.cardreader:ui:$zettleSdkVersion")

    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.lifecycle:lifecycle-process:2.9.3")

    // MQTT: the plain Java Paho client (the old Paho Android service does not work on Android 12+).
    implementation("org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5")

    testImplementation("junit:junit:4.13.2")
}
