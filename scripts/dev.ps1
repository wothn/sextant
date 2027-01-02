# Windows checks. Only the commands run by this script see the environment overrides.
param(
    [ValidateSet('Test', 'Android', 'Live', 'Standalone', 'Doctor')]
    [string]$Task = 'Test',
    [switch]$Online
)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$config = Join-Path $PSScriptRoot 'dev.local.psd1'
$localSettings = if (Test-Path -LiteralPath $config) { Import-PowerShellDataFile $config } else { @{} }
$saved = @{}
function Set-BuildVariable([string]$Name, [string]$Value) {
    if (!$saved.ContainsKey($Name)) { $saved[$Name] = [Environment]::GetEnvironmentVariable($Name) }
    [Environment]::SetEnvironmentVariable($Name, $Value)
}

Push-Location $root
try {
    $tmp = (New-Item -ItemType Directory -Force -Path .gradle/dev-tmp).FullName
    foreach ($name in 'TEMP', 'TMP', 'TMPDIR') { Set-BuildVariable $name $tmp }

    # Match the CLI Gradle verifies. Never silently use a different NSH release from PATH.
    $version = (Select-String -Path android/app/nsh.gradle.kts -Pattern '^val nshVersion = "([^"]+)"').Matches[0].Groups[1].Value
    $arch = if ($env:PROCESSOR_ARCHITECTURE -eq 'ARM64') { 'arm64' } else { 'x86_64' }
    $cli = if ($env:NSH_CLI) { $env:NSH_CLI } else { "$root\.gradle\nsh\$version\windows-$arch\nsh\bin\nsh.exe" }
    if (!$env:NSH_TSC -and $localSettings.NshTsc) {
        $tsc = $localSettings.NshTsc[$version]
        if ($tsc -and (Test-Path -LiteralPath $tsc -PathType Leaf)) { Set-BuildVariable NSH_TSC $tsc }
    }

    if ($Task -in 'Standalone', 'Doctor') {
        if (!$env:CARGO_HOME -and $localSettings.CargoHome) { Set-BuildVariable CARGO_HOME $localSettings.CargoHome }
        if (!$env:RUSTUP_HOME -and $localSettings.RustupHome) { Set-BuildVariable RUSTUP_HOME $localSettings.RustupHome }
        if ($env:CARGO_HOME) { Set-BuildVariable PATH "$env:CARGO_HOME\bin;$env:PATH" }
        if ($Task -eq 'Doctor') {
            foreach ($tool in 'java', 'npm.cmd', 'adb', 'cargo', 'rustc', 'gcc') {
                $path = (Get-Command $tool -ErrorAction SilentlyContinue).Source
                if ($path) { "$tool = $path" } else { Write-Warning "$tool missing from PATH" }
            }
            "NSH $version = $cli (available: $(Test-Path -LiteralPath $cli))"
            "NSH_TSC = $env:NSH_TSC"
            "TEMP = $tmp"
            return
        }
    }

    $options = @()
    if (!$Online) { $options += '--offline' }
    if ($Task -eq 'Standalone') {
        if (!(Test-Path -LiteralPath $cli)) { throw "Run .\gradlew.bat :android:app:prepareNshCli or set NSH_CLI for NSH $version." }
        if (!$env:CFLAGS -and (rustc -vV | Select-String 'host: .*windows-gnu')) { Set-BuildVariable CFLAGS '-pipe' }
        Set-Location crossplatform
        & $cli check @options
        if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
        & $cli test @options
    } else {
        if (!$Online) { Set-BuildVariable npm_config_offline true }
        # Robolectric's Maven resolver takes a write lock even on a cache hit.
        # Its properties resolver can instead read the same SDK jars directly.
        if (!$Online -and $Task -ne 'Live') {
            $sdkCache = Join-Path $HOME '.m2/repository/org/robolectric/android-all-instrumented'
            if (Test-Path -LiteralPath $sdkCache) {
                $entries = foreach ($jar in Get-ChildItem $sdkCache -File -Recurse -Filter '*.jar') {
                    $sdk = $jar.Directory.Name
                    if ($jar.Name -ne "android-all-instrumented-$sdk.jar") { continue }
                    $path = [regex]::Replace($jar.FullName.Replace('\', '/'), '[^\x00-\x7f]', {
                        param($m) '\u{0:x4}' -f [int][char]$m.Value
                    })
                    "org.robolectric\:android-all-instrumented\:$sdk=$path"
                }
                if ($entries) {
                    $deps = Join-Path $tmp 'robolectric-deps.properties'
                    $entries | Sort-Object | Set-Content -LiteralPath $deps -Encoding ascii
                    $options += "-ProbolectricDeps=$deps"
                }
            }
        }
        [string[]]$tasks = switch ($Task) {
            Test    { ':android:app:testDebugUnitTest' }
            Android { ':android:app:testDebugUnitTest', ':android:app:assembleDebug' }
            Live    { ':android:app:assembleLive' }
        }
        & .\gradlew.bat @tasks @options --console=plain
    }
    exit $LASTEXITCODE
} finally {
    Pop-Location
    foreach ($name in $saved.Keys) { [Environment]::SetEnvironmentVariable($name, $saved[$name]) }
}
