plugins { alias(libs.plugins.android.library) }
android {
    namespace = "com.example.lib"
    compileSdk = 34
    defaultConfig { minSdk = 24 }
}
