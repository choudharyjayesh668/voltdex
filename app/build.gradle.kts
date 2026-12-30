import groovy.json.JsonSlurper
import java.net.URI
import java.util.Base64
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

val hostedTestKeystoreProps = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.isFile) {
        file.inputStream().use { load(it) }
    }
}

fun configuredSetting(propName: String, envName: String, localKey: String, defaultValue: String = ""): String {
    val raw = (project.findProperty(propName) as? String)
        ?: System.getenv(envName)
        ?: localProps.getProperty(localKey)
        ?: defaultValue
    return raw.trim()
}

fun escapedBuildConfigString(value: String): String {
    val escaped = value.replace("\\", "\\\\").replace("\"", "\\\"")
    return "\"$escaped\""
}

fun isServiceRoleJwt(token: String): Boolean {
    val parts = token.split('.')
    if (parts.size != 3) return false
    return try {
        val payloadBytes = Base64.getUrlDecoder().decode(parts[1])
        val payload = String(payloadBytes, Charsets.UTF_8)
        Regex("\"role\"\\s*:\\s*\"service_role\"").containsMatchIn(payload)
    } catch (_: IllegalArgumentException) {
        false
    }
}

// Supabase client configuration (publishable client key ONLY — never a service_role or secret key).
val supabaseUrl = configuredSetting(
    propName = "voltdex.supabaseUrl",
    envName = "VOLTDEX_SUPABASE_URL",
    localKey = "VOLTDEX_SUPABASE_URL"
)
val supabasePublishableKey = configuredSetting(
    propName = "voltdex.supabasePublishableKey",
    envName = "VOLTDEX_SUPABASE_PUBLISHABLE_KEY",
    localKey = "VOLTDEX_SUPABASE_PUBLISHABLE_KEY"
)
val debugSupabaseUrl = configuredSetting(
    propName = "voltdex.debugSupabaseUrl",
    envName = "VOLTDEX_DEBUG_SUPABASE_URL",
    localKey = "VOLTDEX_DEBUG_SUPABASE_URL",
    defaultValue = supabaseUrl
)
val debugSupabasePublishableKey = configuredSetting(
    propName = "voltdex.debugSupabasePublishableKey",
    envName = "VOLTDEX_DEBUG_SUPABASE_PUBLISHABLE_KEY",
    localKey = "VOLTDEX_DEBUG_SUPABASE_PUBLISHABLE_KEY",
    defaultValue = supabasePublishableKey
)

val hostedTestStorePath = (
    System.getenv("VOLTDEX_HOSTED_TEST_KEYSTORE_PATH")
        ?: hostedTestKeystoreProps.getProperty("storeFile")
    )?.trim().orEmpty()
val hostedTestStorePassword = (
    System.getenv("VOLTDEX_HOSTED_TEST_KEYSTORE_PASSWORD")
        ?: hostedTestKeystoreProps.getProperty("storePassword")
    )?.trim().orEmpty()
val hostedTestKeyAlias = (
    System.getenv("VOLTDEX_HOSTED_TEST_KEY_ALIAS")
        ?: hostedTestKeystoreProps.getProperty("keyAlias")
    )?.trim().orEmpty()
val hostedTestKeyPassword = (
    System.getenv("VOLTDEX_HOSTED_TEST_KEY_PASSWORD")
        ?: hostedTestKeystoreProps.getProperty("keyPassword")
    )?.trim().orEmpty()
val hostedTestKeystoreFile = if (hostedTestStorePath.isNotEmpty()) {
    val candidate = File(hostedTestStorePath)
    if (candidate.isAbsolute) candidate else rootProject.file(hostedTestStorePath)
} else {
    null
}
val hostedTestSigningReady = hostedTestKeystoreFile != null &&
    hostedTestKeystoreFile.isFile &&
    hostedTestStorePassword.isNotEmpty() &&
    hostedTestKeyAlias.isNotEmpty() &&
    hostedTestKeyPassword.isNotEmpty()

android {
    namespace = "com.jayesh.voltdex"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.jayesh.voltdex"
        minSdk = 26
        targetSdk = 37
        versionCode = 4
        versionName = "1.3"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "FCM_CONFIGURED", fcmConfigValid.toString())
        manifestPlaceholders["fcmAutoInitEnabled"] = fcmConfigValid.toString()
    }

    signingConfigs {
        if (hostedTestSigningReady) {
            create("hostedTest") {
                storeFile = hostedTestKeystoreFile
                storePassword = hostedTestStorePassword
                keyAlias = hostedTestKeyAlias
                keyPassword = hostedTestKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "SUPABASE_URL", escapedBuildConfigString(debugSupabaseUrl))
            buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", escapedBuildConfigString(debugSupabasePublishableKey))
            buildConfigField("String", "BACKEND_BASE_URL", escapedBuildConfigString(debugSupabaseUrl))
            buildConfigField("boolean", "ALLOW_LOCAL_HTTP", "true")
            buildConfigField("String", "FCM_TOPIC", "\"voltdex-catalogue-dev-v1\"")
        }
        release {
            buildConfigField("String", "SUPABASE_URL", escapedBuildConfigString(supabaseUrl))
            buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", escapedBuildConfigString(supabasePublishableKey))
            buildConfigField("String", "BACKEND_BASE_URL", escapedBuildConfigString(supabaseUrl))
            buildConfigField("boolean", "ALLOW_LOCAL_HTTP", "false")
            buildConfigField("String", "FCM_TOPIC", "\"voltdex-catalogue-v1\"")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
        create("hostedTest") {
            initWith(getByName("release"))
            isDebuggable = false
            matchingFallbacks += listOf("release")
            // Strictly bound to hosted settings; VOLTDEX_DEBUG_* emulator values can never override this variant.
            buildConfigField("String", "SUPABASE_URL", escapedBuildConfigString(supabaseUrl))
            buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", escapedBuildConfigString(supabasePublishableKey))
            buildConfigField("String", "BACKEND_BASE_URL", escapedBuildConfigString(supabaseUrl))
            buildConfigField("boolean", "ALLOW_LOCAL_HTTP", "false")
            buildConfigField("String", "FCM_TOPIC", "\"voltdex-catalogue-dev-v1\"")
            if (hostedTestSigningReady) {
                signingConfig = signingConfigs.getByName("hostedTest")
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

val verifyHostedSupabaseConfig = tasks.register("verifyHostedSupabaseConfig") {
    val url = supabaseUrl
    val key = supabasePublishableKey
    val hasSigning = hostedTestSigningReady
    val keyLooksSecret = key.startsWith("sb_secret_", ignoreCase = true) || isServiceRoleJwt(key)
    doLast {
        if (url.isEmpty() || key.isEmpty()) {
            throw GradleException(
                "Missing hosted Supabase config. Set VOLTDEX_SUPABASE_URL and VOLTDEX_SUPABASE_PUBLISHABLE_KEY in local.properties."
            )
        }
        if (keyLooksSecret) {
            throw GradleException(
                "Unsafe secret or service_role key rejected for hostedTest build. Use the publishable client key only."
            )
        }
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            throw GradleException("Invalid VOLTDEX_SUPABASE_URL format.")
        }
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        if (scheme != "https" || host.isEmpty()) {
            throw GradleException("hostedTest requires an HTTPS VOLTDEX_SUPABASE_URL.")
        }
        if (host in setOf("10.0.2.2", "127.0.0.1", "localhost")) {
            throw GradleException("hostedTest cannot target local emulator or loopback hosts ($host).")
        }
        if (uri.userInfo != null || uri.query != null || uri.fragment != null) {
            throw GradleException("VOLTDEX_SUPABASE_URL must not contain credentials, query parameters, or fragments.")
        }
        if (!hasSigning) {
            throw GradleException(
                "Missing hostedTest signing configuration. Provide ignored keystore.properties (storeFile, storePassword, keyAlias, keyPassword)."
            )
        }
    }
}

tasks.matching { it.name == "preHostedTestBuild" }.configureEach {
    dependsOn(verifyHostedSupabaseConfig)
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
