plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.oakstack.paymentsdk"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
}

kotlin { explicitApi() }

dependencies {
    api(libs.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.zxing)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.robolectric)
}
