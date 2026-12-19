import java.util.Properties

plugins { `java-library` }

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    val sdk =
        Properties()
            .apply { rootProject.file("local.properties").inputStream().use { load(it) } }
            .getProperty("sdk.dir")
    compileOnly(files("$sdk/platforms/android-36/android.jar"))
    testImplementation("junit:junit:4.13.2")
}
