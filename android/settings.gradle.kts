import java.io.File
import java.util.Properties

pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

// Secrets are read from (in order): -P / ~/.gradle/gradle.properties, local.properties, environment.
// Never commit them.
val localProperties = Properties().apply {
    val file = File(settingsDir, "local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun zettleSetting(key: String, env: String): String? =
    providers.gradleProperty(key).orNull ?: localProperties.getProperty(key) ?: System.getenv(env)

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // The Zettle / PayPal POS SDK is published to GitHub Packages, which needs a GitHub
        // personal access token with the read:packages scope (even though the repo is public).
        maven {
            url = uri("https://maven.pkg.github.com/iZettle/sdk-android")
            credentials(HttpHeaderCredentials::class) {
                name = "Authorization"
                value = "Bearer ${zettleSetting("zettle.githubToken", "ZETTLE_GITHUB_TOKEN").orEmpty()}"
            }
            authentication {
                create<HttpHeaderAuthentication>("header")
            }
        }
    }
}

rootProject.name = "FppZettleTerminal"
include(":app")
