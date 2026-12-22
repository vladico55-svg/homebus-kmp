import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.serialization)
}

kotlin {
    android {
        namespace = "homebus.shared"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget = JvmTarget.JVM_17 }
        androidResources { enable = true }
    }
    // Компьютер: здесь идут автопроверки и снимки экранов, без эмулятора
    jvm { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }
    // iPhone: добавить iosArm64() и iosSimulatorArm64(), затем написать iosMain/platform (карта, место, уведомления).
    // Весь остальной код уже общий и про Android не знает.

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.animation)
            implementation(libs.compose.resources)
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
            implementation(libs.datetime)
            implementation(libs.ktor.core)
            api(libs.okio)
        }
        androidMain.dependencies {
            implementation(libs.ktor.okhttp)
            implementation(libs.brotli)
            implementation(libs.activity.compose)
            implementation(libs.maplibre.android)
        }
        jvmMain.dependencies {
            implementation(libs.ktor.okhttp)
            implementation(libs.brotli)
            implementation(compose.desktop.currentOs)
        }
        jvmTest.dependencies { implementation(compose.desktop.uiTestJUnit4) }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.coroutines.test)
        }
    }
}

compose.resources {
    packageOfResClass = "homebus.res"
    publicResClass = false
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "1500m"
    testLogging { showStandardStreams = true }
    listOf("HOMEBUS_DATA", "HOMEBUS_LIVE").forEach { k -> System.getenv(k)?.let { environment(k, it) } }
}
