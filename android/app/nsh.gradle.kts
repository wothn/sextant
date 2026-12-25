import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

// Android embeds a local TSX bundle. The standalone app's Rust extension is
// deliberately absent here. Room owns this app's ledger, including background writes.
val nshVersion = "0.10.1"
val cache = rootProject.file(".gradle/nsh/$nshVersion")
val release = "https://github.com/longbridge/nsh/releases/download/v$nshVersion/"
val app = rootProject.file("crossplatform")
val generated = layout.buildDirectory.dir("generated/nsh")
val runtime = generated.map { it.file("nsh.aar") }
val nshCli = providers.environmentVariable("NSH_CLI").orNull?.takeIf { it.isNotBlank() }
val cliArchives = mapOf(
  "nsh-linux-arm64.tar.gz" to "5930aa77a4ad1d809f06dabf4dafd65f474e6ac0e751d51923c14e68a4e3acbf",
  "nsh-linux-x86_64.tar.gz" to "2db39dbf996459f477d34d7ab95e730ec4af1902965fd0b6cb9ea34bc1a18ed6",
  "nsh-macos-arm64.tar.gz" to "cc5d47a2b914517ccf87d1077562daf8c4f1849ae2bd5a885290642f1aa50678",
  "nsh-macos-x86_64.tar.gz" to "c30785be36c32b79ab788fd0aa60a2b316a4bb188a43daf3311490b36f7835e3",
  "nsh-windows-arm64.zip" to "925eee18999207fdc5fec95db7b54af9003e67ba26c4bd89baf33cb0905fac76",
  "nsh-windows-x86_64.zip" to "85f8fd4be215834b92863a0fe882bab6fd4a35873017730331e6d3f253d0b896",
)

fun verifiedRelease(name: String, sha: String): File {
  val archive = cache.resolve(name)
  fun valid(file: File): Boolean {
    if (!file.isFile) return false
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { stream ->
      val bytes = ByteArray(65536)
      while (true) {
        val count = stream.read(bytes)
        if (count < 0) break
        digest.update(bytes, 0, count)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) } == sha
  }
  if (!valid(archive)) {
    cache.mkdirs()
    val temp = File.createTempFile("nsh-", ".part", cache)
    try {
      URI(release + name).toURL().openConnection().apply {
        connectTimeout = 30000
        readTimeout = 120000
      }.getInputStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
      check(valid(temp)) { "NSH $name 校验失败" }
      temp.copyTo(archive, overwrite = true)
    } finally {
      temp.delete()
    }
  }
  return archive
}

val prepareRuntime = tasks.register("prepareNshRuntime") {
  inputs.property("sdk", nshVersion)
  outputs.file(runtime)
  doLast {
    val file = verifiedRelease("nsh-embed-android.zip",
      "0ca6a19943dd2a2bbde5deb31962554875a0c6e41e157e8a350dc4931d68b888")
    ZipFile(file).use { zip ->
      val aar = runtime.get().asFile
      aar.parentFile.mkdirs()
      zip.getInputStream(zip.getEntry("nsh-embed-android/nsh.aar")).use { input ->
        aar.outputStream().use { input.copyTo(it) }
      }
    }
  }
}
dependencies.add("implementation", files(runtime).builtBy(prepareRuntime))

// The normal Gradle entry point also works on a clean machine. An explicit
// NSH_CLI can point at a preinstalled CLI in offline build environments.
val os = System.getProperty("os.name").lowercase().let {
  when {
    "windows" in it -> "windows"
    "mac" in it -> "macos"
    else -> "linux"
  }
}
val cpu = when (System.getProperty("os.arch").lowercase()) {
  "amd64", "x86_64" -> "x86_64"
  "aarch64", "arm64" -> "arm64"
  else -> System.getProperty("os.arch")
}
val windows = os == "windows"
val cliArchive = "nsh-$os-$cpu" + if (windows) ".zip" else ".tar.gz"
val cliRoot = cache.resolve("$os-$cpu")
val cliBinary = cliRoot.resolve("nsh/bin/" + if (windows) "nsh.exe" else "nsh")
val prepareCli = tasks.register<Sync>("prepareNshCli") {
  inputs.property("sdk", nshVersion)
  from(provider {
    val hash = checkNotNull(cliArchives[cliArchive]) { "请用 NSH_CLI 指向本机的 nsh 可执行文件" }
    val archive = verifiedRelease(cliArchive, hash)
    if (windows) zipTree(archive) else tarTree(resources.gzip(archive))
  })
  into(cliRoot)
  doLast {
    check(cliBinary.isFile) { "缺少 $cliBinary，请检查 NSH 归档" }
    if (!windows) check(cliBinary.setExecutable(true)) { "无法执行 $cliBinary" }
  }
}

val stage = tasks.register<Sync>("stageNshApp") {
  from(app.resolve("embedded"))
  from(app.resolve("Android.tsx"))
  from(app.resolve("src")) { into("src") }
  into(generated.map { it.dir("project") })
}
val bundle = tasks.register<Exec>("compileNshApp") {
  dependsOn(stage)
  if (nshCli == null) dependsOn(prepareCli)
  val output = generated.get().dir("bundle").asFile
  inputs.files(stage)
  inputs.property("sdk", nshVersion)
  outputs.dir(output)
  workingDir(generated.get().dir("project"))
  inputs.property("cli", nshCli ?: cliArchive)
  commandLine(nshCli ?: cliBinary.absolutePath, "build", "--release", "--out", output.absolutePath)
}
val assets = tasks.register<Sync>("bundleNshAssets") {
  dependsOn(bundle)
  from(bundle) {
    include("bundle.nshc", "capabilities.json", "assets/**")
  }
  into(generated.map { it.dir("assets/nsh") })
}
tasks.named("preBuild").configure { dependsOn(prepareRuntime, assets) }

// Test the same entry and capability manifest the APK uses. No device, Rust
// extension or cloud credentials are needed for the Android headless runner.
val testProject = generated.map { it.dir("host-tests") }
val stageTests = tasks.register<Sync>("stageNshHostTests") {
  from(stage) { include("nsh.json", "Android.tsx", "src/**") }
  from(app.resolve("Android.test.tsx"), app.resolve("tsconfig.json"))
  into(testProject)
}
val checkTypes = tasks.register<Exec>("checkNshHost") {
  dependsOn(stageTests)
  if (nshCli == null) dependsOn(prepareCli)
  workingDir(testProject)
  commandLine(nshCli ?: cliBinary.absolutePath, "check")
}
val hostTests = tasks.register<Exec>("testNshHost") {
  dependsOn(checkTypes)
  workingDir(testProject)
  val results = layout.buildDirectory.file("test-results/testNshHost/TEST-Android.xml")
  outputs.file(results)
  outputs.upToDateWhen { false }
  commandLine(nshCli ?: cliBinary.absolutePath, "test", "--junit", results.get().asFile.absolutePath)
}
tasks.matching { it.name == "testDebugUnitTest" }.configureEach { dependsOn(hostTests) }
