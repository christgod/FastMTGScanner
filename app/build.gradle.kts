import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The release key lives outside the project. Losing it means nobody can update the app any more.
val signingDir = File(System.getProperty("user.home"), ".local/share/fast-mtg-scanner-signing")
val signing = Properties().apply {
    signingDir.resolve("signing.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "app.fastmtgscanner"
    compileSdk = 37
    defaultConfig {
        applicationId = "app.fastmtgscanner"
        minSdk = 26
        targetSdk = 36
        // Raise both for every version you hand out.
        versionCode = 2
        versionName = "1.1"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    signingConfigs {
        if (!signing.isEmpty) create("release") {
            storeFile = signingDir.resolve(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("storePassword")
        }
    }
    // Without the key the APK stays unsigned and can't be installed by accident.
    buildTypes { release { signingConfig = signingConfigs.findByName("release") } }
    testBuildType = "release"
    buildFeatures { compose = true }
    // Card images for SampleImagesTest, kept outside the repository.
    providers.gradleProperty("sampleDir").orNull?.let { sourceSets["androidTest"].assets.directories.add(it) }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        variant.outputs.forEach { it.outputFileName.set("Fast-MTG-Scanner-${android.defaultConfig.versionName}.apk") }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.08.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    val camerax = "1.7.0"
    implementation("androidx.camera:camera-camera2:$camerax")
    implementation("androidx.camera:camera-lifecycle:$camerax")
    implementation("androidx.camera:camera-view:$camerax")
    // Bundled models: recognition works offline from the first start.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-japanese:16.0.1")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("com.google.mlkit:text-recognition-korean:16.0.1")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
}

// The unit tests read the card index directly.
tasks.withType<Test>().configureEach { inputs.file("src/main/assets/cards.bin") }
