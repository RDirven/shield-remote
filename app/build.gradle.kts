plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "nl.shieldremote.app"
    compileSdk = 37

    defaultConfig {
        applicationId = "nl.shieldremote.app"
        minSdk = 34
        targetSdk = 37
        versionName = providers.gradleProperty("appVersion").get()
        versionCode = versionName!!.split(".").map(String::toInt).let { (major, minor, patch) -> major * 10_000 + minor * 100 + patch }
        // Voor testen te overschrijven met -PupdateUrl=...
        val updateUrl = providers.gradleProperty("updateUrl")
            .getOrElse("https://api.github.com/repos/RDirven/shield-remote/releases/latest")
        buildConfigField("String", "UPDATE_URL", "\"$updateUrl\"")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Bewust dezelfde sleutel als debug: anders kan een update niet over de bestaande app heen.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.pickFirsts += "META-INF/LICENSE.md"
        resources.excludes += setOf("META-INF/versions/9/OSGI-INF/MANIFEST.MF", "META-INF/*.proto", "*.proto")
    }
}

dependencies {
    implementation(project(":protocol"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    testImplementation(libs.junit)
}
