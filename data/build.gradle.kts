plugins {
  alias(libs.plugins.android.library)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.hilt.android)
}

android {
  namespace = "com.aistudio.sevenzipmobile.data"
  compileSdk = 36

  defaultConfig {
    minSdk = 26
    consumerProguardFiles("consumer-rules.pro")
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
}

androidComponents {
  beforeVariants { variantBuilder ->
    variantBuilder.deviceTests.values.forEach { it.enable = false }
  }
}

dependencies {
  implementation(project(":domain"))

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.documentfile)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)

  implementation(libs.hilt.android)
  ksp(libs.hilt.compiler)
  implementation(libs.androidx.hilt.work)
  ksp(libs.androidx.hilt.compiler)

  implementation(libs.commons.compress)
  implementation(libs.zip4j)
  implementation(libs.tukaani.xz)
  implementation(libs.lz4.java)
  implementation("com.github.luben:zstd-jni:${libs.versions.zstdJni.get()}@aar")
  implementation(libs.libarchive.android)

  constraints {
    implementation("org.apache.commons:commons-lang3:3.22.0") {
      because("Fixes GHSA-j288-q9x7-2f5v in transitive commons-lang3")
    }
  }

  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.turbine)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.core)
  testImplementation(libs.zstd.jni)
}
