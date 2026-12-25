plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.aprstext"
    compileSdk = 36
    defaultConfig {
        applicationId = "app.aprstext"
        // Android 12: older versions want location permission to look for Bluetooth LE radios.
        minSdk = 31
        targetSdk = 35
        versionCode = 2
        versionName = "0.2.0"
        // -Ptrial builds a separate copy to test beside the real one, with its own messages and settings.
        if (project.hasProperty("trial")) applicationIdSuffix = ".trial"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":hamlib"))
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    testImplementation("junit:junit:4.13.2")
}

// The promise behind "never falls back to the internet": the finished app may not hold any permission outside this
// list. A library that brings in INTERNET or location stops the build.
val allowed = setOf(
    "android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_SCAN", "android.permission.RECORD_AUDIO",
    "android.permission.POST_NOTIFICATIONS", "android.permission.FOREGROUND_SERVICE", "android.permission.WAKE_LOCK",
    "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE", "android.permission.FOREGROUND_SERVICE_MICROPHONE",
    "app.aprstext.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", "app.aprstext.trial.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
)
androidComponents.onVariants { v ->
    val name = v.name.replaceFirstChar { it.uppercase() }
    val manifest = v.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
    val check = tasks.register("check${name}Permissions") {
        inputs.file(manifest)
        val ok = allowed
        doLast {
            val found = Regex("""<uses-permission[^>]*android:name="([^"]+)"""").findAll(manifest.get().asFile.readText()).map { it.groupValues[1] }.toSet()
            val extra = found - ok
            if (extra.isNotEmpty()) throw GradleException("These permissions aren't allowed in this app: $extra")
            println("Permissions: ${found.sorted().joinToString { it.substringAfterLast('.') }}")
        }
    }
    tasks.matching { it.name == "assemble$name" || it.name == "package$name" }.configureEach { dependsOn(check) }
}
