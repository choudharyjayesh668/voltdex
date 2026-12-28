import groovy.json.JsonSlurper
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

fun hasValidGoogleServicesConfig(file: File, expectedPackage: String): Boolean {
    if (!file.isFile) return false
    return try {
        val root = JsonSlurper().parse(file) as? Map<*, *> ?: return false
        val projectInfo = root["project_info"] as? Map<*, *> ?: return false
        val projectId = (projectInfo["project_id"] as? String)?.trim().orEmpty()
        val projectNumber = (projectInfo["project_number"] as? String)?.trim().orEmpty()
        if (projectId.isEmpty() || projectNumber.isEmpty()) return false

        val clients = root["client"] as? List<*> ?: return false
        clients.any { entry ->
            val client = entry as? Map<*, *> ?: return@any false
            val clientInfo = client["client_info"] as? Map<*, *> ?: return@any false
            val androidInfo = clientInfo["android_client_info"] as? Map<*, *> ?: return@any false
            val packageName = (androidInfo["package_name"] as? String)?.trim()
            val mobileSdkAppId = (clientInfo["mobilesdk_app_id"] as? String)?.trim().orEmpty()
            val apiKeys = client["api_key"] as? List<*> ?: return@any false
            val hasApiKey = apiKeys.any { keyEntry ->
                val keyMap = keyEntry as? Map<*, *> ?: return@any false
                !((keyMap["current_key"] as? String)?.trim().isNullOrEmpty())
            }
            packageName == expectedPackage && mobileSdkAppId.isNotEmpty() && hasApiKey
        }
    } catch (_: Exception) {
        false
    }
}

val googleServicesFile = file("google-services.json")
val fcmConfigValid = hasValidGoogleServicesConfig(googleServicesFile, "com.jayesh.voltdex")
if (fcmConfigValid) {
    apply(plugin = libs.plugins.google.services.get().pluginId)
} else if (googleServicesFile.isFile) {
    logger.warn("app/google-services.json is present but invalid or does not match com.jayesh.voltdex; Firebase Messaging disabled.")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) {
        file.inputStream().use { load(it) }
    }
}

fun configuredUrl(propName: String, localKey: String, defaultValue: String): String {
    val raw = (project.findProperty(propName) as? String)
        ?: localProps.getProperty(localKey)
        ?: defaultValue
    return raw.trim()
}

fun escapedBuildConfigString(value: String): String {
    val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
    return "\"$escaped\""
}

val debugBackendBaseUrl = configuredUrl(
    propName = "voltdex.debugBackendUrl",
    localKey = "voltdex.debugBackendUrl",
    defaultValue = "http://10.0.2.2:8080/"
)

// Intentionally blank until a real HTTPS production domain is configured.
val releaseBackendBaseUrl = configuredUrl(
    propName = "voltdex.releaseBackendUrl",
    localKey = "voltdex.releaseBackendUrl",
    defaultValue = ""
)

android {
    namespace = "com.jayesh.voltdex"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.jayesh.voltdex"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "FCM_CONFIGURED", fcmConfigValid.toString())
        manifestPlaceholders["fcmAutoInitEnabled"] = fcmConfigValid.toString()
    }

    buildTypes {
        debug {
            buildConfigField("String", "BACKEND_BASE_URL", escapedBuildConfigString(debugBackendBaseUrl))
            buildConfigField("boolean", "ALLOW_LOCAL_HTTP", "true")
            buildConfigField("String", "FCM_TOPIC", "\"voltdex-catalogue-dev-v1\"")
        }
        release {
            buildConfigField("String", "BACKEND_BASE_URL", escapedBuildConfigString(releaseBackendBaseUrl))
            buildConfigField("boolean", "ALLOW_LOCAL_HTTP", "false")
            buildConfigField("String", "FCM_TOPIC", "\"voltdex-catalogue-v1\"")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.coil.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.okhttp)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.okhttp.mockwebserver)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
