import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val coreAssets = providers.gradleProperty("foxtokCoreAssets").orNull?.let { rootProject.file(it) }
val runtimeVersionDir = layout.buildDirectory.dir("generated/foxtok-version")
val runtimeVersionTask =
    tasks.register("generateRuntimeVersion") {
        val value =
            providers
                .fileContents(
                    layout.projectDirectory.file(
                        coreAssets?.resolve("bundled-runtime-version.txt")?.absolutePath
                            ?: "src/main/assets/bundled-runtime-version.txt",
                    ),
                )
                .asText
                .map { it.trim() }
        inputs.property("runtimeVersion", value)
        outputs.dir(runtimeVersionDir)
        doLast {
            val f = runtimeVersionDir.get().file("dev/foxtok/runtime/RuntimeVersion.java").asFile
            f.parentFile.mkdirs()
            f.writeText(
                "package dev.foxtok.runtime; public final class RuntimeVersion { public static final int VALUE = ${value.get().toInt()}; }",
            )
        }
    }

val signing =
    Properties().apply {
        val f = rootProject.file("../data/android-signing.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }

android {
    namespace = "dev.foxtok.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.foxtok.app"
        minSdk = 28
        targetSdk = 36
        buildConfigField(
            "boolean",
            "EMULATOR_QA",
            providers.gradleProperty("foxtokTestAssets").isPresent.toString(),
        )
        versionCode = providers.gradleProperty("foxtokVersionCode").orElse("33").get().toInt()
        versionName = providers.gradleProperty("foxtokVersionName").orElse("0.2.11").get()
    }
    signingConfigs {
        create("foxtok") {
            if (signing.isNotEmpty()) {
                storeFile = rootProject.file("../data/foxtok-release.p12")
                storePassword = signing.getProperty("password")
                keyAlias = "foxtok"
                keyPassword = signing.getProperty("password")
            }
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            signingConfig = signingConfigs.getByName("foxtok")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

android.sourceSets.getByName("main").java.srcDir(runtimeVersionDir)

// Bundle the exact schema from the embedded APK. OTA development can then
// advance independently of the settings used for offline recovery.
coreAssets?.let { android.sourceSets.getByName("release").assets.srcDir(it) }

providers.gradleProperty("foxtokTestAssets").orNull?.let { testAssets ->
    android.sourceSets.getByName("release").assets.srcDir(rootProject.file(testAssets))
}

tasks.named("preBuild").configure { dependsOn(runtimeVersionTask) }

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")
    implementation(project(":engine"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui:1.9.0")
    implementation("androidx.compose.ui:ui-tooling-preview:1.9.0")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.core:core-ktx:1.16.0")
    compileOnly(files("libs/xposed-api-82.jar"))
}
