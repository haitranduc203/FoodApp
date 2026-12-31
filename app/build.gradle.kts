plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.google.gms.google.services)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt.android)
}

val firebaseEmulatorHost =
    providers.gradleProperty("firebaseEmulatorHost").orElse("10.0.2.2").get().trim().also { host ->
        require(host.isNotEmpty() && !host.contains('"') && !host.contains('\\')) {
            "Invalid firebaseEmulatorHost Gradle property"
        }
    }

val firebaseEmulatorPort =
    providers
        .gradleProperty("firebaseEmulatorPort")
        .orElse("9000")
        .get()
        .trim()
        .toIntOrNull()
        ?.takeIf { it in 1..65535 }
        ?: error("Invalid firebaseEmulatorPort Gradle property; expected integer 1..65535")

val firebaseAuthEmulatorPort =
    providers
        .gradleProperty("firebaseAuthEmulatorPort")
        .orElse("9099")
        .get()
        .trim()
        .toIntOrNull()
        ?.takeIf { it in 1..65535 }
        ?: error("Invalid firebaseAuthEmulatorPort Gradle property; expected integer 1..65535")

val firebaseEmulatorDbUrl = "https://demo-uilovefoodapp-default-rtdb.firebaseio.com"
val firebaseProductionDbUrl =
    "https://foodapp-6ac14-default-rtdb.asia-southeast1.firebasedatabase.app"

android {
    namespace = "com.example.foodapp"
    compileSdk { version = release(37) }

    defaultConfig {
        applicationId = "com.example.foodapp"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            val sandboxAppId = providers.gradleProperty("zaloPaySandboxAppId").orElse("2554").get().toInt()
            buildConfigField("int", "ZLP_SANDBOX_APP_ID", sandboxAppId.toString())
            buildConfigField("String", "FIREBASE_DATABASE_URL", "\"$firebaseEmulatorDbUrl\"")
            buildConfigField("String", "FIREBASE_EMULATOR_HOST", "\"$firebaseEmulatorHost\"")
            buildConfigField("int", "FIREBASE_EMULATOR_PORT", "$firebaseEmulatorPort")
            buildConfigField("int", "FIREBASE_AUTH_EMULATOR_PORT", "$firebaseAuthEmulatorPort")
        }
        release {
            buildConfigField("String", "FIREBASE_DATABASE_URL", "\"$firebaseProductionDbUrl\"")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets {
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.generateKotlin", "true")
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    // Align transitive kotlinx-serialization-core (pulled by lifecycle-viewmodel-savedstate) with
    // room-testing/room-migration 2.8.5 (compiled against kotlinx-serialization 1.8.1).
    implementation(platform(libs.kotlinx.serialization.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material)
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.constraintlayout.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.firebase.auth)
    implementation(libs.firebase.database)
    implementation(libs.hilt.android)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    ksp(libs.hilt.compiler)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.gson)
    testImplementation(libs.gson)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.room.testing)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(files("libs/zpdk-release-v3.1.aar"))
    debugImplementation(libs.zxing.core)
}
