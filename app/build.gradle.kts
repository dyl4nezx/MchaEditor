import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.dylnezx.matcha.animator"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.dylnezx.matcha.animator"
    minSdk = 29
    targetSdk = 36
    versionCode = 1
    versionName = "v0.10a"

    ndk {
      abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
    }

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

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
      signingConfig = signingConfigs.getByName("release")
    }
    debug { signingConfig = signingConfigs.getByName("debugConfig") }
    create("fastDebug") {
      initWith(getByName("release"))
      signingConfig = signingConfigs.getByName("debugConfig")
      matchingFallbacks += listOf("release")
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
  testOptions { unitTests { isIncludeAndroidResources = true } }
  packaging {
    jniLibs {
      // Ensures uncompressed, page-aligned .so packaging for Android 15/16+ (16 KB pages)
      useLegacyPackaging = false
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

val rustCrateDir = rootProject.layout.projectDirectory.dir("rust/matcha_core").asFile
val rustJniLibsDir = layout.projectDirectory.dir("src/main/jniLibs").asFile
val skipRust = providers.gradleProperty("skipRust").map { it.toBoolean() }.getOrElse(false)

val rustHostTools = run {
  val pathEntries = providers.environmentVariable("PATH").orNull
    ?.split(File.pathSeparator)
    .orEmpty()
    .map(::File)
  val userHome = System.getProperty("user.home")?.let(::File)
  val searchDirs = buildList {
    addAll(pathEntries)
    if (userHome != null) {
      add(File(userHome, ".cargo/bin"))
    }
  }
  fun findExe(name: String): File? {
    val suffixes = if (System.getProperty("os.name").lowercase().contains("win")) {
      listOf(".exe", ".cmd", "")
    } else {
      listOf("")
    }
    for (dir in searchDirs) {
      for (suffix in suffixes) {
        val candidate = File(dir, "$name$suffix")
        if (candidate.isFile && candidate.canExecute()) return candidate
      }
    }
    return null
  }
  findExe("cargo") to findExe("cargo-ndk")
}

val resolvedNdkDir: File? = run {
  val envNdk = providers.environmentVariable("ANDROID_NDK_HOME").orNull
    ?: providers.environmentVariable("ANDROID_NDK_ROOT").orNull
  if (!envNdk.isNullOrBlank()) {
    val dir = File(envNdk)
    if (dir.isDirectory) return@run dir
  }
  val sdkDir = providers.environmentVariable("ANDROID_HOME").orNull
    ?: providers.environmentVariable("ANDROID_SDK_ROOT").orNull
  if (!sdkDir.isNullOrBlank()) {
    val ndkRoot = File(sdkDir, "ndk")
    if (ndkRoot.isDirectory) {
      return@run ndkRoot.listFiles()
        ?.filter { it.isDirectory }
        ?.maxByOrNull { it.name }
    }
  }
  null
}

val canBuildRust = !skipRust && rustHostTools.first != null && rustHostTools.second != null && resolvedNdkDir != null
val cargoExecutablePath = rustHostTools.first?.absolutePath
val resolvedNdkPath = resolvedNdkDir?.absolutePath
val rustSkipReason: String? = when {
  skipRust -> "-PskipRust=true"
  rustHostTools.first == null -> "cargo not found on PATH"
  rustHostTools.second == null -> "cargo-ndk not found on PATH"
  resolvedNdkDir == null -> "ANDROID_NDK_HOME / NDK not found"
  else -> null
}

fun registerRustBuildTask(
  taskName: String,
  release: Boolean,
  enabled: Boolean,
  skipReason: String?,
  crateDir: File,
  outDir: File,
  cargoPath: String?,
  ndkPath: String?
) {
  tasks.register<Exec>(taskName) {
    group = "build"
    description = if (release) {
      "Builds libmatcha_core.so (release) via cargo-ndk into app/src/main/jniLibs"
    } else {
      "Builds libmatcha_core.so (debug) via cargo-ndk into app/src/main/jniLibs"
    }
    onlyIf {
      if (!enabled) {
        logger.lifecycle("Skipping $taskName (${skipReason ?: "unavailable"}); using Kotlin fallbacks.")
      }
      enabled
    }
    workingDir = crateDir
    inputs.dir(File(crateDir, "src"))
    inputs.file(File(crateDir, "Cargo.toml"))
    inputs.file(File(crateDir, ".cargo/config.toml"))
    outputs.dir(outDir)
    if (ndkPath != null) {
      environment("ANDROID_NDK_HOME", ndkPath)
    }
    val cargoCmd = cargoPath ?: "cargo"
    val argsList = buildList {
      add(cargoCmd)
      add("ndk")
      add("-t"); add("arm64-v8a")
      add("-t"); add("armeabi-v7a")
      add("-t"); add("x86_64")
      add("-o"); add(outDir.absolutePath)
      add("build")
      if (release) add("--release")
    }
    commandLine(argsList)
  }
}

registerRustBuildTask("buildRustDebug", false, canBuildRust, rustSkipReason, rustCrateDir, rustJniLibsDir, cargoExecutablePath, resolvedNdkPath)
registerRustBuildTask("buildRustRelease", true, canBuildRust, rustSkipReason, rustCrateDir, rustJniLibsDir, cargoExecutablePath, resolvedNdkPath)

tasks.configureEach {
  when (name) {
    "preDebugBuild" -> dependsOn("buildRustDebug")
    "preReleaseBuild", "preFastDebugBuild" -> dependsOn("buildRustRelease")
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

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
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  implementation(libs.firebase.appcheck.recaptcha)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.jump3r)
  implementation(libs.opencv)
  // implementation(libs.play.services.location)
  implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
