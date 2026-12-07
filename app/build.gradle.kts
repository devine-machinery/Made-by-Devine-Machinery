plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "devine.machinery.reverse"
    compileSdk { version = release(37) { minorApiLevel = providers.gradleProperty("sdkMinor").orElse("2").get().toInt() } }
    defaultConfig {
        applicationId = "devine.machinery.reverse"
        minSdk = 24
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging { resources.excludes += setOf("META-INF/DEPENDENCIES", "META-INF/LICENSE", "META-INF/NOTICE", "META-INF/LICENSE.txt", "META-INF/NOTICE.txt") }
}
dependencies {
    implementation("top.yukonga.miuix.kmp:miuix-ui-android:0.9.5-beta04")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("org.smali:dexlib2:2.5.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
}
