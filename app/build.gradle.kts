import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.URI
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ---------- Load + validate app.properties ----------
val cfg = Properties().apply {
    rootProject.file("app.properties").inputStream().use { load(it) }
}

fun prop(key: String): String =
    (cfg.getProperty(key) ?: throw GradleException("app.properties: $key is missing")).trim()

val appName = prop("APP_NAME").also {
    require(Regex("^[\\p{L}\\p{N} ._-]{1,30}$").matches(it)) {
        "APP_NAME: use letters, digits, space . _ - only (max 30)"
    }
}
val appId = prop("APPLICATION_ID").also {
    require(Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$").matches(it)) {
        "APPLICATION_ID must look like com.company.app (lowercase)"
    }
}
val startUrl = prop("START_URL").also {
    require(Regex("^https://[A-Za-z0-9.-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~/?=&%#+-]*)?$").matches(it)) {
        "START_URL must be a plain https:// URL"
    }
}
val startHost: String = URI(startUrl).host.lowercase()
val allowedHosts: List<String> = prop("ALLOWED_HOSTS")
    .split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    .ifEmpty { listOf(startHost) }
    .onEach {
        require(Regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$").matches(it)) {
            "ALLOWED_HOSTS: '$it' is not a valid domain"
        }
    }
require(allowedHosts.any { startHost == it || startHost.endsWith(".$it") }) {
    "START_URL host ($startHost) must be inside ALLOWED_HOSTS"
}
val primaryColor = prop("PRIMARY_COLOR").also {
    require(Regex("^#[0-9A-Fa-f]{6}$").matches(it)) { "PRIMARY_COLOR must be #RRGGBB" }
}
val showToolbar = prop("SHOW_TOOLBAR").also {
    require(it == "true" || it == "false") { "SHOW_TOOLBAR must be true or false" }
}.toBoolean()
val navItems = (cfg.getProperty("NAV_ITEMS") ?: "").trim().also { raw ->
    if (raw.isNotEmpty()) {
        val items = raw.split(";").map { it.trim() }.filter { it.isNotEmpty() }
        require(items.size in 1..5) { "NAV_ITEMS: 1 to 5 items" }
        items.forEach { item ->
            val p = item.split("|").map { it.trim() }
            require(p.size == 3) { "NAV_ITEMS: '$item' must be Label|/path|icon" }
            require(Regex("^[\\p{L}\\p{N} ._-]{1,20}$").matches(p[0])) { "NAV_ITEMS label '${p[0]}' invalid" }
            require(Regex("^/[A-Za-z0-9._~/?=&%#+-]*$").matches(p[1])) { "NAV_ITEMS path '${p[1]}' invalid" }
            require(p[2] in setOf("home", "person", "list", "cart", "info")) { "NAV_ITEMS icon '${p[2]}' unknown" }
        }
    }
}
val versionCodeCfg = prop("VERSION_CODE").toIntOrNull()?.takeIf { it > 0 }
    ?: throw GradleException("VERSION_CODE must be a positive number")
val versionNameCfg = prop("VERSION_NAME").also {
    require(Regex("^[0-9A-Za-z._-]{1,20}$").matches(it)) { "VERSION_NAME invalid" }
}

// Ads (AdMob) — the SDK is only compiled in when ADMOB_APP_ID is set
val admobAppId = (cfg.getProperty("ADMOB_APP_ID") ?: "").trim().also {
    require(it.isEmpty() || Regex("^ca-app-pub-[0-9]{16}~[0-9]{10}$").matches(it)) {
        "ADMOB_APP_ID must look like ca-app-pub-XXXXXXXXXXXXXXXX~XXXXXXXXXX"
    }
}
fun adUnit(key: String): String = (cfg.getProperty(key) ?: "").trim().also {
    require(it.isEmpty() || Regex("^ca-app-pub-[0-9]{16}/[0-9]{10}$").matches(it)) {
        "$key must look like ca-app-pub-XXXXXXXXXXXXXXXX/XXXXXXXXXX"
    }
}
val admobBanner = adUnit("ADMOB_BANNER_ID")
val admobInterstitial = adUnit("ADMOB_INTERSTITIAL_ID")
val interstitialEvery = ((cfg.getProperty("INTERSTITIAL_EVERY") ?: "0").trim().toIntOrNull()
    ?: throw GradleException("INTERSTITIAL_EVERY must be a number")).also {
    require(it in 0..20) { "INTERSTITIAL_EVERY must be 0 to 20" }
}
val adsEnabled = admobAppId.isNotEmpty()
require(!adsEnabled || admobBanner.isNotEmpty() || admobInterstitial.isNotEmpty()) {
    "ADMOB_APP_ID is set but no ADMOB_BANNER_ID or ADMOB_INTERSTITIAL_ID"
}

// Push notifications switch on automatically when app/google-services.json exists
val fcmEnabled = file("google-services.json").exists()
if (fcmEnabled) apply(plugin = "com.google.gms.google-services")

// Release signing from keystore.properties (never committed)
val keystoreFile = rootProject.file("keystore.properties")
val keystore = Properties().apply { if (keystoreFile.exists()) keystoreFile.inputStream().use { load(it) } }

android {
    namespace = "com.nemotech.webapp"
    compileSdk = 36

    defaultConfig {
        applicationId = appId
        minSdk = 26
        targetSdk = 36
        versionCode = versionCodeCfg
        versionName = versionNameCfg

        resValue("string", "app_name", appName)
        resValue("color", "brand_primary", primaryColor)
        buildConfigField("String", "START_URL", "\"$startUrl\"")
        buildConfigField("String", "ALLOWED_HOSTS", "\"${allowedHosts.joinToString(",")}\"")
        buildConfigField("String", "NAV_ITEMS", "\"$navItems\"")
        buildConfigField("boolean", "SHOW_TOOLBAR", showToolbar.toString())
        buildConfigField("boolean", "FCM_ENABLED", fcmEnabled.toString())
        buildConfigField("String", "ADMOB_BANNER_ID", "\"$admobBanner\"")
        buildConfigField("String", "ADMOB_INTERSTITIAL_ID", "\"$admobInterstitial\"")
        buildConfigField("int", "INTERSTITIAL_EVERY", interstitialEvery.toString())
        manifestPlaceholders["appHost"] = startHost
        manifestPlaceholders["admobAppId"] = admobAppId
    }

    signingConfigs {
        if (keystoreFile.exists()) {
            create("release") {
                storeFile = rootProject.file(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystoreFile.exists()) signingConfig = signingConfigs.getByName("release")
        }
        debug {
            applicationIdSuffix = ".debug"
        }
    }

    sourceSets {
        getByName("main") {
            java.srcDir(if (adsEnabled) "src/ads/java" else "src/noads/java")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.activity:activity-ktx:1.10.1")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.swiperefreshlayout:swiperefreshlayout:1.1.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation(platform("com.google.firebase:firebase-bom:33.16.0"))
    implementation("com.google.firebase:firebase-messaging")
    if (adsEnabled) {
        implementation("com.google.android.gms:play-services-ads:24.4.0")
        implementation("com.google.android.ump:user-messaging-platform:3.2.0")
    }
}
