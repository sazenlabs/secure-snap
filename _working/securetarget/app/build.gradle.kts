plugins {
    id("com.android.application")
}

android {
    namespace = "com.zeshan.securetarget"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.zeshan.securetarget"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
