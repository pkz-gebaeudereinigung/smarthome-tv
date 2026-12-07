plugins { id("com.android.application") version "8.7.3" }
android {
    namespace = "community.smarthometv.fixture"
    compileSdk = 35
    defaultConfig {
        applicationId = "community.smarthometv.fixture"
        minSdk = 28
        targetSdk = 35
    }
    buildTypes { getByName("debug") { signingConfig = null } }
}
