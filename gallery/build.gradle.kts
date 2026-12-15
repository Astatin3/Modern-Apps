plugins {
    id("common-conventions-app")
    // Listing screenshots come from Compose previews (src/screenshotTest), not from an
    // instrumented test on a device. Same `:gallery:metadata` task name either way.
    id("common-conventions-preview-metadata")
    alias(libs.plugins.ksp)
}

launcherIcon {
    symbol = "photo_library"
}

android {
    // The convention derives com.vayunmathur.gallery from the Gradle path; the fork
    // ships its apps under dev.astatin3.ma, so both namespace and applicationId are
    // explicit here (same as music/ and camera/).
    namespace = "dev.astatin3.ma.gallery"
    defaultConfig {
        applicationId = "dev.astatin3.ma.gallery"
    }
}

dependencies {
    implementRoom(libs)
    implementation(project(":library:room"))
    implementation(project(":library:image"))
    implementation(project(":library:media"))
    implementation(project(":library:log"))
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui.compose.material3)

    testImplementation(libs.androidx.sqlite.bundled.jvm)
}
