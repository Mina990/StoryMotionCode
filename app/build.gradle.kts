import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import com.storymotion.build.ValidateFirebaseConfigTask

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.storymotion.app"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.storymotion.app"
    minSdk = 26
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        val preInstalledM2 = file("/home/appuser/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7")
        if (preInstalledM2.exists()) {
          it.systemProperty("robolectric.offline", "true")
          it.systemProperty("robolectric.dependency.dir", preInstalledM2.absolutePath)
        }
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

val rawTaskTokens = gradle.startParameter.taskNames

fun isStrictAppUnitTestInvocation(tokens: List<String>): Boolean {
  if (tokens.isEmpty()) return false
  var idx = 0
  var lastWasPermittedUnitTest = false
  while (idx < tokens.size) {
    val token = tokens[idx]
    if (token == ":app:testDebugUnitTest") {
      lastWasPermittedUnitTest = true
      idx += 1
    } else if (
      token == "--tests" &&
      lastWasPermittedUnitTest &&
      idx + 1 < tokens.size &&
      tokens[idx + 1].isNotBlank() &&
      !tokens[idx + 1].startsWith("-")
    ) {
      idx += 2
    } else {
      return false
    }
  }
  return true
}

val isUnitTestOnlyInvocation = isStrictAppUnitTestInvocation(rawTaskTokens)

val allowMissingConfigForUnitTestsOnly =
  providers.gradleProperty("storymotion.allowMissingGoogleServicesForUnitTests")
    .map { it.equals("true", ignoreCase = true) }
    .getOrElse(false) && isUnitTestOnlyInvocation

googleServices {
  missingGoogleServicesStrategy = if (allowMissingConfigForUnitTestsOnly) {
    MissingGoogleServicesStrategy.WARN
  } else {
    MissingGoogleServicesStrategy.ERROR
  }
}

val validateFirebaseConfig = tasks.register<ValidateFirebaseConfigTask>("validateFirebaseConfig") {
  group = "verification"
  description = "Validates canonical app/google-services.json without printing credentials and rejects variant overrides."
  val overridePath = providers.gradleProperty("storymotion.googleServicesConfigPath").orNull
  val allowOverrideForValidationTask =
    rawTaskTokens == listOf(":app:validateFirebaseConfig") ||
      rawTaskTokens == listOf("validateFirebaseConfig")
  val targetFile = if (allowOverrideForValidationTask && !overridePath.isNullOrBlank()) {
    layout.projectDirectory.file(overridePath)
  } else {
    layout.projectDirectory.file("google-services.json")
  }
  appProjectDir.set(layout.projectDirectory)
  googleServicesFiles.from(targetFile)
  forbiddenVariantFiles.from(
    layout.projectDirectory.dir("src").asFileTree.matching {
      include("**/google-services.json")
    }
  )
  expectedProjectId.set("storymotion-1d8cb")
  expectedPackageName.set("com.storymotion.app")
  allowMissingForUnitTestsOnly.set(allowMissingConfigForUnitTestsOnly)
}

fun isDisallowedUnderUnitTestException(taskName: String): Boolean {
  return taskName == "build" ||
    taskName == "check" ||
    taskName == "packageDebug" ||
    taskName == "packageDebugAndroidTest" ||
    taskName.startsWith("assemble") ||
    taskName.startsWith("packageRelease") ||
    taskName.startsWith("packageDebugBundle") ||
    taskName.startsWith("packageDebugUniversalApk") ||
    taskName.startsWith("bundle") && !taskName.startsWith("bundleDebugClassesTo") ||
    taskName.startsWith("install") ||
    taskName.startsWith("uninstall") ||
    taskName.startsWith("connected") ||
    taskName.startsWith("lint") ||
    taskName.startsWith("validateSigning") ||
    taskName.startsWith("sign") ||
    taskName.startsWith("dexBuilder") ||
    taskName.startsWith("mergeDex") ||
    taskName.startsWith("mergeExtDex") ||
    taskName.contains("AndroidTest") ||
    taskName.contains("Release")
}

// Supplemental cache-miss safeguard only: when Configuration Cache is reused, whenReady is not invoked;
// primary enforcement relies on the exact CLI allowlist keyed into Configuration Cache entries.
gradle.taskGraph.whenReady {
  if (allowMissingConfigForUnitTestsOnly) {
    val disallowed = allTasks
      .filter { it.project.path == ":app" && isDisallowedUnderUnitTestException(it.name) }
      .map { it.path }
    if (disallowed.isNotEmpty()) {
      validateFirebaseConfig.configure { allowMissingForUnitTestsOnly.set(false) }
      throw GradleException(
        "Unit-test-only Firebase bypass is restricted strictly to :app:testDebugUnitTest; disallowed tasks scheduled: " +
          disallowed.joinToString(", ")
      )
    }
  }
}

tasks.configureEach {
  if (
    (name.startsWith("process") && name.endsWith("GoogleServices")) ||
    name.startsWith("assemble") ||
    name.startsWith("package") ||
    name.startsWith("bundle") ||
    name.startsWith("lint") ||
    name.startsWith("install")
  ) {
    dependsOn(validateFirebaseConfig)
  }
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  // implementation(libs.androidx.room.ktx)
  // implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  implementation(libs.firebase.firestore)

  // Firebase Auth and Google Sign-In via Credential Manager
  implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  // "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
