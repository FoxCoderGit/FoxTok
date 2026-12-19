import java.util.Properties

plugins { id("com.android.application") }

val signing =
    Properties().apply {
        rootProject.file("../data/android-signing.properties").inputStream().use { load(it) }
    }
val code = providers.gradleProperty("foxtokRuntimeVersionCode").orElse("48")

android {
    namespace = "dev.foxtok.runtime"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.foxtok.runtime"
        minSdk = 28
        targetSdk = 36
        versionCode = code.get().toInt()
        versionName = providers.gradleProperty("foxtokRuntimeVersionName").orElse("0.2.10").get()
    }
    signingConfigs {
        create("foxtok") {
            storeFile = rootProject.file("../data/foxtok-release.p12")
            storePassword = signing.getProperty("password")
            keyAlias = "foxtok"
            keyPassword = signing.getProperty("password")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            signingConfig = signingConfigs.getByName("foxtok")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    compileOnly(project(":engine"))
    testRuntimeOnly(project(":engine"))
    testImplementation("junit:junit:4.13.2")
}

val versionDir = layout.buildDirectory.dir("generated/foxtok-version")
val versionTask =
    tasks.register("generateRuntimeVersion") {
        inputs.property("runtimeVersion", code)
        outputs.dir(versionDir)
        doLast {
            val f = versionDir.get().file("dev/foxtok/runtime/RuntimeVersion.java").asFile
            f.parentFile.mkdirs()
            f.writeText(
                "package dev.foxtok.runtime; public final class RuntimeVersion { public static final int VALUE = ${code.get().toInt()}; }",
            )
        }
    }

android.sourceSets.getByName("main").java.srcDir(versionDir)

providers.gradleProperty("foxtokRuntimeTestAssets").orNull?.let { testAssets ->
    android.sourceSets.getByName("release").assets.srcDir(rootProject.file(testAssets))
}

tasks.named("preBuild").configure { dependsOn(versionTask) }
