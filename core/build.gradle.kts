// The APRS protocol code shared by the phone app and the EOC hub: plain Kotlin, no Android.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

// Built for Java 17 (what the Android app targets) with whatever JDK runs Gradle.
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    testImplementation("junit:junit:4.13.2")
}
