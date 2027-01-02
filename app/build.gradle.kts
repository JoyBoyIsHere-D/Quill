plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

android {
    namespace = "dev.quill.journal"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.quill.journal"
        minSdk = 26
        targetSdk = 37
        versionCode = 5
        versionName = "0.4.0"
        buildConfigField("boolean", "TEST_UNLOCK_LEGACY", "false")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            val testing = providers.gradleProperty("quillTestingNoAuth").orNull == "true"
            buildConfigField("boolean", "TEST_UNLOCK_LEGACY", testing.toString())
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    sourceSets.getByName("androidTest").assets.directories.add("schemas")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.datastore)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.room.runtime)
    implementation(libs.sqlcipher)
    implementation(libs.tink)
    implementation(libs.argon2)
    ksp(libs.room.compiler)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.test.runner)
    // The transitive Espresso 3.5.0 input injector fails on API 37.
    androidTestImplementation(libs.test.espresso)
    androidTestImplementation(libs.compose.test)
}
