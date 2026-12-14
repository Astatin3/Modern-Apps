plugins {
    id("common-conventions-library")
}

dependencies {
    // Permission-free by design: the only project dependency is the pure-JVM
    // media container helpers (:library:media), which declare no permissions.
    // HTTP(S) image fetching is opted into per call site via
    // ImageLoader.Builder.remote(), with the fetch function built from
    // NetworkClient in the consuming app — so this module declares no INTERNET
    // and offline consumers gain no network permission from it (#884).

    // Trailing video-poster box codec (shared with camera).
    implementation(project(":library:media"))

    // Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // SVG rendering is now internal via Android stdlib (Canvas/Path/Paint/XmlPullParser) – no third-party

    // Foundation needed for Image composable in AsyncImage
    implementation(libs.androidx.compose.foundation)

    // EXIF orientation for the BitmapFactory fallback (already in the
    // version catalog, used by photos/camera; no new third-party dep).
    implementation(libs.androidx.exifinterface)
}
