plugins {
  alias(libs.plugins.android.library)
}

android {
  namespace = "com.veltrix.sentinel.core"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    // Matches :app minSdk (24) to preserve Manifest Merger compatibility with VELTRIX AI
    // without breaking existing devices. Stage 2+ Android 10+ (API 29) security APIs
    // are guarded cleanly via Build.VERSION.SDK_INT checks.
    minSdk = 24
    consumerProguardFiles("consumer-rules.pro")
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
}

dependencies {
  implementation(libs.androidx.core.ktx)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.kotlinx.coroutines.android)

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
}
