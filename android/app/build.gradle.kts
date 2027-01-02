plugins {
  id("com.android.application")
  id("org.jetbrains.kotlin.plugin.serialization")
  id("com.google.devtools.ksp")
}

/**
 * versionCode 由版本号确定性派生：`major * 10000 + minor * 100 + patch`。
 * 于是 0.4.0 = 400、1.0.0 = 10000，单调、可读，而且能从版本号直接算出来。
 *
 * 为什么不再用 `github.run_number`：那个计数是按 workflow 独立累计的，和发布次序只是碰巧
 * 相关——重跑不变，一旦重命名 workflow 或再加一个也在 `v*` 上触发的 workflow 就会脱钩。
 * 真正的麻烦在于本地构建拿不到它，只能退回一个写死的常量，于是本地包和发布包的版本号活在
 * 两个互不相干的坐标系里。一旦本地值更高，之后的发布包就会因为「版本号倒退」被系统拒绝，
 * 而系统只会报一句「应用未安装」，不告诉你原因。
 *
 * 改这个公式前先确认新算出的一串值**全部大于已经发布过的最大值**（Android 只允许
 * versionCode 不低于已安装版本，相同可以、更低会被拒）。CI 里有一条断言守着这条线。
 */
fun versionCodeFrom(name: String): Int {
  // 容错：去掉 -debug / -rc1 之类后缀。
  val parts = name.substringBefore("-").split(".")
  require(parts.size >= 3) { "VERSION_NAME 必须是 x.y.z 形式，当前为 $name" }
  val numbers = parts.take(3).map { it.toIntOrNull() ?: error("VERSION_NAME 含非数字段：$name") }
  val (major, minor, patch) = numbers
  // 超过两位就和上一级撞号（0.4.100 会算成 0.5.0 的值），宁可构建失败也不要悄悄重号。
  require(minor < 100 && patch < 100) { "VERSION_NAME 的次版本号和修订号都必须小于 100：$name" }
  return major * 10_000 + minor * 100 + patch
}

/**
 * 本地构建兜底的版本名，CI 用 tag 覆盖它。
 *
 * 保持为「最后一个已发布版本」：派生出的 versionCode 就总是比下一个发布版本小 1，本地包装
 * 在设备上不会挡住随后的正式更新。
 */
val localVersionName = "0.6.2"
val resolvedVersionName = providers.environmentVariable("VERSION_NAME").orNull ?: localVersionName

// VERSION_CODE 只留作逃生口（例如修复性重发同一版本号时需要手动抬高）。CI 不再传它。
val resolvedVersionCode = providers.environmentVariable("VERSION_CODE").orNull?.toIntOrNull()
  ?: versionCodeFrom(resolvedVersionName)

android {
  namespace = "com.sextant.app"
  sourceSets.getByName("test").resources.directories.add(rootProject.file("crossplatform/tests/fixtures").path)
  // Keep the minor API level required by the Android and test libraries.
  compileSdk = 37
  compileSdkMinor = 2

  defaultConfig {
    applicationId = "com.sextant.app"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    minSdk = 26
    targetSdk = 37
    versionCode = resolvedVersionCode
    versionName = resolvedVersionName
    buildConfigField("String", "NSH_DEV_SERVER", "\"\"")
  }

  val releaseStoreFile = providers.gradleProperty("RELEASE_STORE_FILE").orNull
  val releaseStorePassword = providers.gradleProperty("RELEASE_STORE_PASSWORD").orNull
  val releaseKeyAlias = providers.gradleProperty("RELEASE_KEY_ALIAS").orNull
  val releaseKeyPassword = providers.gradleProperty("RELEASE_KEY_PASSWORD").orNull
  val hasReleaseSigning =
    !releaseStoreFile.isNullOrBlank() &&
      !releaseStorePassword.isNullOrBlank() &&
      !releaseKeyAlias.isNullOrBlank() &&
      !releaseKeyPassword.isNullOrBlank()

  signingConfigs {
    if (hasReleaseSigning) {
      create("release") {
        storeFile = file(releaseStoreFile)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }

  buildTypes {
    getByName("debug") {
      applicationIdSuffix = ".debug"
      versionNameSuffix = "-debug"
    }
    getByName("release") {
      signingConfig = signingConfigs.findByName("release")
      // Keep debug and live usable on emulators and 32-bit ARM devices.
      ndk { abiFilters += "arm64-v8a" }
    }
    // Separate app and Room store. Neither the shipped app nor the regular
    // debug APK accepts code from a development server.
    create("live") {
      initWith(getByName("debug"))
      applicationIdSuffix = ".live"
      versionNameSuffix = "-live"
      matchingFallbacks += "debug"
      val emulator = providers.gradleProperty("nshEmulator").orNull == "true"
      val host = if (emulator) "10.0.2.2" else "127.0.0.1"
      buildConfigField("String", "NSH_DEV_SERVER", "\"ws://$host:18790/ws\"")
    }
  }

  // A live build only needs the host. Editing TSX must not rebuild its APK.
  listOf("debug", "release").forEach { variant ->
    sourceSets.getByName(variant).assets.directories.add(layout.buildDirectory.dir("generated/nsh/assets").get().asFile.path)
  }

  // Compress native libraries in APKs distributed outside Play.
  packaging.jniLibs.useLegacyPackaging = true
  // QuickJS also ships 32-bit x86. NSH has no matching UI runtime for that ABI.
  packaging.jniLibs.excludes.add("lib/x86/libquickjs.so")

  buildFeatures {
    buildConfig = true
  }

  /**
   * Room 的 schema 导出。
   *
   * 导出的 JSON 是「当前版本的建表语句」的唯一权威记录：迁移测试和以后排查
   * 「用户库里的表结构和实体对不对得上」都要靠它。关掉导出会让 Room 在编译期报错，
   * 所以这里显式打开，并把文件提交进版本库。
   */
  ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.generateKotlin", "true")
  }

  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        providers.gradleProperty("robolectricDeps").orNull?.let { deps ->
          it.inputs.file(deps)
          it.systemProperty("robolectric-deps.properties", deps)
        }
        it.jvmArgs(
          "--add-opens=java.base/java.lang=ALL-UNNAMED",
          "--add-opens=java.base/java.util=ALL-UNNAMED",
          "--add-opens=java.base/java.io=ALL-UNNAMED",
          "--add-opens=java.base/java.net=ALL-UNNAMED",
          "--add-opens=java.base/java.security=ALL-UNNAMED",
          "--add-opens=java.base/java.text=ALL-UNNAMED",
          "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
          "--add-opens=java.desktop/java.awt.font=ALL-UNNAMED",
          "--add-opens=jdk.compiler/com.sun.tools.javac.api=ALL-UNNAMED",
        )
      }
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
  }
}

apply(from = "nsh.gradle.kts")

val piDir = rootProject.file("android/pi")
val piBundle = layout.buildDirectory.dir("generated/pi")
val npmCommand = if (System.getProperty("os.name").startsWith("Windows")) "npm.cmd" else "npm"
val installPi = tasks.register<Exec>("installPi") {
  workingDir(piDir)
  inputs.files(piDir.resolve("package.json"), piDir.resolve("package-lock.json"))
  outputs.dir(piDir.resolve("node_modules"))
  commandLine(npmCommand, "ci", "--ignore-scripts", "--no-audit", "--no-fund")
}
val bundlePi = tasks.register<Exec>("bundlePi") {
  dependsOn(installPi)
  workingDir(piDir)
  inputs.files(fileTree(piDir) { include("*.mjs", "LICENSE.pi", "package*.json") })
  outputs.dir(piBundle)
  commandLine(npmCommand, "run", "build")
}
android.sourceSets.getByName("main").resources.directories.add(piBundle.get().asFile.path)
tasks.named("preBuild") { dependsOn(bundlePi) }

// Android unit tests run on the desktop JVM, which cannot load the AAR's Android JNI binaries.
val piTestEngine = configurations.create("piTestEngine") { isTransitive = false }
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
  exclude(group = "io.github.dokar3", module = "quickjs-kt")
}

dependencies {
  implementation("androidx.activity:activity:1.13.1")
  implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.1")
  implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
  implementation("androidx.work:work-runtime:2.12.0")
  implementation("io.github.dokar3:quickjs-kt:1.1.5")
  piTestEngine("io.github.dokar3:quickjs-kt-jvm:1.1.5@jar")
  testRuntimeOnly(files(piTestEngine))
  implementation("io.ktor:ktor-client-okhttp:3.6.3")
  implementation("androidx.javascriptengine:javascriptengine:1.1.1")
  implementation("androidx.concurrent:concurrent-futures-ktx:1.3.0")
  implementation("com.squareup.okhttp3:okhttp:5.5.1")

  // Room 取代了原来的 SQLiteOpenHelper：实体/DAO/迁移都由编译期校验，
  // 表结构写错会在构建时就报出来，而不是等到用户打开某个页面才崩。
  implementation("androidx.room:room-runtime:2.8.5")
  implementation("androidx.room:room-ktx:2.8.5")
  ksp("androidx.room:room-compiler:2.8.5")

  testImplementation("org.robolectric:robolectric:4.19")
  testImplementation("junit:junit:4.13.2")
  androidTestImplementation("androidx.test:runner:1.7.0")
  androidTestImplementation("junit:junit:4.13.2")
  testImplementation("io.ktor:ktor-client-mock:3.6.3")
}
