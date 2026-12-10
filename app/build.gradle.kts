import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

fun props(name: String) = Properties().apply {
    val f = rootProject.file(name)
    if (f.exists()) f.inputStream().use { load(it) }
}

val keystoreProps = props("keystore.properties")
// Optional: server settings baked into a private build (secrets.properties is never committed).
// The public build has none; they are entered in the app's Settings.
val secrets = props("secrets.properties")
fun secret(k: String) = "\"" + (secrets.getProperty(k) ?: "").replace("\"", "") + "\""

android {
    namespace = "studio.alans.meallog"
    compileSdk = 35

    defaultConfig {
        applicationId = "studio.alans.meallog"
        minSdk = 31
        targetSdk = 35
        // A release = bump both, add a RELEASE_NOTES.md line, push a v* tag (CI publishes it).
        versionCode = 272
        versionName = "0.27.2"
        buildConfigField("String", "MEAL_URL", secret("MEAL_URL"))
        buildConfigField("String", "MEAL_TOKEN", secret("MEAL_TOKEN"))
        buildConfigField("String", "CF_ID", secret("CF_ID"))
        buildConfigField("String", "CF_SECRET", secret("CF_SECRET"))
    }

    signingConfigs {
        create("release") {
            // CI: MEAL_KEYSTORE + MEAL_KEYSTORE_PASSWORD from repo secrets. Locally: keystore.properties.
            val ciStore = System.getenv("MEAL_KEYSTORE")
            if (!ciStore.isNullOrBlank()) {
                storeFile = file(ciStore)
                storePassword = System.getenv("MEAL_KEYSTORE_PASSWORD")
                keyAlias = "meallog"
                keyPassword = System.getenv("MEAL_KEYSTORE_PASSWORD")
            } else if (keystoreProps.isNotEmpty()) {
                storeFile = file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            if (!System.getenv("MEAL_KEYSTORE").isNullOrBlank() || keystoreProps.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        checkReleaseBuilds = false
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.google.android.gms:play-services-location:21.3.0")   // activity recognition: heading home after drinks
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")   // the real org.json for JVM tests (Android's is a stub)
    // a screenshot of the Treat a low page from a saved server answer (src/testDebug, run by hand; not in CI)
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
