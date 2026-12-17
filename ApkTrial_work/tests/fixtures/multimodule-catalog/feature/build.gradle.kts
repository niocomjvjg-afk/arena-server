plugins { id("com.android.dynamic-feature") }
android {
    namespace = "com.example.feature"
    compileSdk = 34
    defaultConfig { minSdk = 24 }
}
dependencies {
    implementation(project(":app"))
    ksp("com.example:processor:1.0")
}
