import java.net.URI
import java.security.MessageDigest
import java.util.zip.ZipFile

// Android embeds a local TSX bundle. The standalone app's Rust extension is
// deliberately absent here. Room owns this app's ledger, including background writes.
val nshVersion = "0.11.1"
val cache = rootProject.file(".gradle/nsh/$nshVersion")
val release = "https://github.com/longbridge/nsh/releases/download/v$nshVersion/"
val app = rootProject.file("crossplatform")
val generated = layout.buildDirectory.dir("generated/nsh")
val nshCli = providers.environmentVariable("NSH_CLI").orNull?.takeIf { it.isNotBlank() }
val cliArchives = mapOf(
  "nsh-linux-arm64.tar.gz" to "e5e0d2682134d42f060d3e081e18db92f96632b795269995d5ddeb85867a2e23",
  "nsh-linux-x86_64.tar.gz" to "2458511b198e31e2c561a5ca4ac34bc84d0f4bcf3359eff6980d3c23385087b5",
  "nsh-macos-arm64.tar.gz" to "d9256eac09a4ace10a65efadf1b0251a7bd8da655676c7fa828d42bcad7ecbbd",
  "nsh-macos-x86_64.tar.gz" to "e55aea7dc651340f83a15d0a3e35955ccd40bd8e31e25bb5a3bed71bae8aa607",
  "nsh-windows-arm64.zip" to "b78a87133f4de4ce191f59957b5bffda5e6de70e1ff722b3b099801c599d24d2",
  "nsh-windows-x86_64.zip" to "1fd76c6694523373cdcc0e7fdc9c9c18d3e8d4e8bd88e7c925d0a51134435be6",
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

fun attachRuntime(name: String, task: String, vararg builds: String) {
  val runtime = generated.map { it.file(name) }
  val prepare = tasks.register(task) {
    inputs.property("sdk", nshVersion)
    outputs.file(runtime)
    doLast {
      val file = verifiedRelease("nsh-embed-android.zip",
        "9102f125ad1effbe613f8ba07bb566d066819c179c7f1775907211337ca4e2c8")
      ZipFile(file).use { zip ->
        val aar = runtime.get().asFile
        aar.parentFile.mkdirs()
        zip.getInputStream(zip.getEntry("nsh-embed-android/$name")).use { input ->
          aar.outputStream().use { input.copyTo(it) }
        }
      }
    }
  }
  builds.forEach { dependencies.add("${it}Implementation", files(runtime).builtBy(prepare)) }
}
attachRuntime("nsh.aar", "prepareNshRuntime", "debug", "release")
attachRuntime("nsh-dev.aar", "prepareNshDevRuntime", "live")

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
  from(app.resolve("embedded/nsh.json"))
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
tasks.matching { it.name in setOf("preDebugBuild", "preReleaseBuild") }
  .configureEach { dependsOn(assets) }

// Test the same entry and capability manifest the APK uses. No device, Rust
// extension or cloud credentials are needed for the Android headless runner.
val testProject = generated.map { it.dir("host-tests") }
val stageTests = tasks.register<Sync>("stageNshHostTests") {
  from(stage) { include("nsh.json", "Android.tsx", "src/**") }
  from(app.resolve("Android.test.tsx"), app.resolve("Ledger.test.ts"), app.resolve("tsconfig.json"))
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
