plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
}

android {
    namespace = "local.swipe.cleaner"
    compileSdk = 36
    defaultConfig {
        buildConfigField("boolean","DEEP_SCAN","false")
        applicationId = "io.github.nishantprime.storageflick"
        minSdk = 30
        targetSdk = 36
        versionCode = 27
        versionName = "0.13.0"
    }
    flavorDimensions += "mode"
    productFlavors {
        create("deep") {
            dimension = "mode"
            resValue("string", "app_name", "StorageFlick")
            buildConfigField("boolean","DEEP_SCAN","true")
        }
        create("review") {
            dimension = "mode"
            applicationIdSuffix = ".review"
            resValue("string", "app_name", "StorageFlick Review")
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
        resValues = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// Keep developer builds separate from the publicly distributed package.
androidComponents.onVariants(androidComponents.selector().withBuildType("debug")) { variant ->
    variant.applicationId.set("local.swipe.cleaner." + variant.flavorName)
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.material3:material3")
    testImplementation("junit:junit:4.13.2")
}
