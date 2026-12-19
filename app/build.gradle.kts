import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import groovy.json.JsonSlurper
import java.io.File
import java.math.BigDecimal
import java.math.BigInteger
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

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
      isMinifyEnabled = true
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
  bundle {
    language {
      enableSplit = false
    }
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
  if (tokens.isEmpty() || tokens[0] != ":app:testDebugUnitTest") return false
  var idx = 1
  var filterPairCount = 0
  while (idx < tokens.size) {
    val token = tokens[idx]
    if (
      token == "--tests" &&
      idx + 1 < tokens.size &&
      tokens[idx + 1].isNotBlank() &&
      !tokens[idx + 1].startsWith("-") &&
      !tokens[idx + 1].startsWith(":")
    ) {
      filterPairCount += 1
      idx += 2
    } else {
      return false
    }
  }
  return filterPairCount >= 1
}

val isUnitTestOnlyInvocation =
  gradle.startParameter.excludedTaskNames.isEmpty() &&
    isStrictAppUnitTestInvocation(rawTaskTokens)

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

abstract class ValidateFirebaseConfigTask : DefaultTask() {
  @get:InputFiles
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val googleServicesFiles: ConfigurableFileCollection

  @get:InputFiles
  @get:PathSensitive(PathSensitivity.RELATIVE)
  abstract val forbiddenVariantFiles: ConfigurableFileCollection

  @get:Internal
  abstract val appProjectDir: DirectoryProperty

  @get:Input
  abstract val expectedProjectId: Property<String>

  @get:Input
  abstract val expectedPackageName: Property<String>

  @get:Input
  abstract val allowMissingForUnitTestsOnly: Property<Boolean>

  @TaskAction
  fun validate() {
    val projectDir = appProjectDir.get().asFile.toPath().toAbsolutePath().normalize()
    val forbiddenPaths = mutableListOf<String>()
    for (variantFile in forbiddenVariantFiles.files) {
      if (variantFile.exists()) {
        val normalized = variantFile.toPath().toAbsolutePath().normalize()
        val displayPath = if (normalized.startsWith(projectDir)) {
          projectDir.relativize(normalized).toString().replace('\\', '/')
        } else {
          variantFile.name
        }
        forbiddenPaths.add("app/$displayPath")
      }
    }
    if (forbiddenPaths.isNotEmpty()) {
      forbiddenPaths.sort()
      throw GradleException(
        "Variant-specific Firebase overrides are prohibited; use canonical app/google-services.json only. Found: " +
          forbiddenPaths.joinToString(", ")
      )
    }

    if (allowMissingForUnitTestsOnly.get()) {
      return
    }

    val expectedProject = expectedProjectId.get()
    val expectedPackage = expectedPackageName.get()

    val configFile: File? = googleServicesFiles.files.firstOrNull { it.exists() }
    if (configFile == null) {
      throw GradleException(
        "Missing app/google-services.json. Runnable StoryMotion APKs require valid Firebase configuration for project '$expectedProject' and package '$expectedPackage'. Provision app/google-services.json locally or via the protected CI Environment ci-firebase-config."
      )
    }

    val rawParsed = try {
      JsonSlurper().parse(configFile)
    } catch (_: Exception) {
      throw GradleException("Invalid app/google-services.json: content is not valid JSON.")
    }

    val parsed = rawParsed as? Map<*, *>
      ?: throw GradleException("Invalid app/google-services.json: content must be a JSON object.")

    val projectInfo = parsed["project_info"] as? Map<*, *>
    val actualProjectId = (projectInfo?.get("project_id") as? String)?.trim().orEmpty()
    if (expectedProject != actualProjectId) {
      val foundDisplay = actualProjectId.ifEmpty { "<missing>" }
      throw GradleException(
        "Firebase configuration project mismatch: expected '$expectedProject', found '$foundDisplay'."
      )
    }

    val clients = parsed["client"] as? List<*> ?: emptyList<Any?>()
    val matchingClients = mutableListOf<Map<*, *>>()
    for (entry in clients) {
      val clientMap = entry as? Map<*, *> ?: continue
      val clientInfo = clientMap["client_info"] as? Map<*, *> ?: continue
      val androidInfo = clientInfo["android_client_info"] as? Map<*, *> ?: continue
      val pkg = androidInfo["package_name"] as? String ?: continue
      if (expectedPackage == pkg.trim()) {
        matchingClients.add(clientMap)
      }
    }

    if (matchingClients.isEmpty()) {
      throw GradleException(
        "Firebase configuration package mismatch: missing Android client entry for '$expectedPackage'."
      )
    }
    if (matchingClients.size > 1) {
      throw GradleException(
        "Invalid Firebase configuration: duplicate Android client entries (${matchingClients.size}) found for '$expectedPackage'."
      )
    }

    val matchingClient = matchingClients.first()
    val clientInfo = matchingClient["client_info"] as? Map<*, *>
    val appId = (clientInfo?.get("mobilesdk_app_id") as? String)?.trim().orEmpty()
    if (appId.isEmpty()) {
      throw GradleException(
        "Invalid Firebase configuration for '$expectedPackage': missing client_info.mobilesdk_app_id."
      )
    }

    val apiKeys = matchingClient["api_key"] as? List<*> ?: emptyList<Any?>()
    val hasApiKey = apiKeys.any { entry ->
      val keyMap = entry as? Map<*, *>
      val key = keyMap?.get("current_key") as? String
      key != null && key.trim().isNotEmpty()
    }
    if (!hasApiKey) {
      throw GradleException(
        "Invalid Firebase configuration for '$expectedPackage': missing non-empty api_key."
      )
    }

    val directOauth = matchingClient["oauth_client"] as? List<*> ?: emptyList<Any?>()
    val services = matchingClient["services"] as? Map<*, *>
    val appInvite = services?.get("appinvite_service") as? Map<*, *>
    val otherOauth = appInvite?.get("other_platform_oauth_client") as? List<*> ?: emptyList<Any?>()

    if (!hasWebClient(directOauth) && !hasWebClient(otherOauth)) {
      throw GradleException(
        "Invalid Firebase configuration for '$expectedPackage': missing Web OAuth client (client_type 3)."
      )
    }
  }

  private fun isClientTypeThree(typeObj: Any?): Boolean = when (typeObj) {
    is BigDecimal -> typeObj.compareTo(BigDecimal.valueOf(3)) == 0
    is BigInteger -> typeObj == BigInteger.valueOf(3)
    is Double -> typeObj == 3.0
    is Float -> typeObj == 3.0f
    is Number -> typeObj.toLong() == 3L
    else -> false
  }

  private fun hasWebClient(entries: List<*>): Boolean = entries.any { entry ->
    val map = entry as? Map<*, *> ?: return@any false
    val typeObj = map["client_type"]
    val id = map["client_id"] as? String
    isClientTypeThree(typeObj) && id != null && id.trim().isNotEmpty()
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
