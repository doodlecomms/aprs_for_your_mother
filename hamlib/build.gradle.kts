import java.security.MessageDigest

// CAT over the phone's USB port with Hamlib (LGPL-2.1-or-later), and keying a DigiRig. From FieldMail (MIT).
// libhamlib.so is the build FieldMail pinned; this module compiles only the small JNI bridge that links to it.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

val prebuilt = file("prebuilt")
val pins = mapOf(
    "arm64-v8a" to "bd9fb9dc27f2222bddd476d8400701ad5b7e5ec1aec2ebe010e1951c003db5cf",
    "x86_64" to "23079f3e34876ad90eb77b9d0aa72739f6bac07cc88ff934db9198f20942f2d3",
)

android {
    namespace = "io.github.x0rro.hamlib"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    defaultConfig {
        minSdk = 31
        ndk { abiFilters += pins.keys }
        externalNativeBuild { cmake { arguments += "-DHAMLIB_JNILIBS=${prebuilt.absolutePath}" } }
        consumerProguardFiles("consumer-rules.pro")
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    sourceSets["main"].jniLibs.srcDir(prebuilt)
}

dependencies {
    implementation("com.github.mik3y:usb-serial-for-android:3.11.0") { exclude(group = "org.jetbrains.kotlin") }
}

val verifyHamlibPin by tasks.registering {
    doLast {
        for ((abi, want) in pins) {
            val got = MessageDigest.getInstance("SHA-256").digest(prebuilt.resolve("$abi/libhamlib.so").readBytes()).joinToString("") { "%02x".format(it) }
            if (got != want) throw GradleException("$abi/libhamlib.so isn't the pinned build")
        }
    }
}
tasks.named("preBuild") { dependsOn(verifyHamlibPin) }
