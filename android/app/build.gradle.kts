plugins {
    id("com.android.application") version "8.9.2"
    id("org.jetbrains.kotlin.android") version "2.1.20"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.20"
}

android {
    namespace = "com.habitraid.app"
    compileSdk = 35
    defaultConfig {
        applicationId = providers.gradleProperty("acceptanceApplicationId").getOrElse("com.habitraid.app")
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-dev"
        val apiBaseUrl = providers.gradleProperty("apiBaseUrl").getOrElse("http://10.0.2.2:8080/")
        require(apiBaseUrl.startsWith("http") && apiBaseUrl.endsWith("/") && '"' !in apiBaseUrl && apiBaseUrl.none { it.isWhitespace() })
        buildConfigField("String", "API_BASE_URL", '"' + apiBaseUrl + '"')
        manifestPlaceholders["appLabel"] = providers.gradleProperty("acceptanceAppName").getOrElse("HabitRaid")
        testInstrumentationRunner = "com.habitraid.app.SignOutStorageInstrumentation"
    }
    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.microsoft.signalr:signalr:8.0.17")
    implementation("androidx.room:room-runtime:2.7.1")
    implementation("androidx.datastore:datastore-preferences:1.1.4")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
