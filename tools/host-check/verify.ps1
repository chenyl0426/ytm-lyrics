[CmdletBinding()]
param(
    [string]$Samples = 'ytm-apks',
    [string]$ToolsLib = "$env:ANDROID_HOME\cmdline-tools\latest\lib",
    [switch]$SyntheticOnly
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
Push-Location -LiteralPath $root
try {
    $platform = Join-Path $env:ANDROID_HOME 'platforms/android-36/android.jar'
    $classes = Join-Path $root 'build/host-check'
    New-Item -ItemType Directory -Force -Path $classes | Out-Null
    if (-not $SyntheticOnly) {
        $samplesFound = @(Get-ChildItem -LiteralPath $Samples -File | Where-Object Extension -In '.apk','.apks' | Sort-Object Name)
        if (-not $samplesFound.Count) { throw 'No local APK / APKS samples found. Use -SyntheticOnly for generated fixtures.' }
    }
    $libraries = Get-ChildItem -LiteralPath $ToolsLib -Recurse -File -Filter '*.jar'
    $cp = @($platform, $classes)
    foreach ($pattern in '^smali-dexlib2-.*\.jar$', '^guava-[0-9].*\.jar$', '^asm-[0-9].*\.jar$') {
        $dependency = $libraries | Where-Object Name -Match $pattern | Select-Object -First 1
        if (-not $dependency) { throw "Missing Android command-line tools dependency $pattern" }
        $cp += $dependency.FullName
    }
    $cp += Join-Path $env:ANDROID_HOME 'build-tools/36.0.0/lib/d8.jar'
    $classpath = $cp -join [System.IO.Path]::PathSeparator
    $sources = 'DexReader','DexIndex','HostProfile','HostPlaybackProfile','HostChecks','HostPanelFactory',
        'HostPlaybackType','HostCache','ProfileCodec','DiagnosticJournal','HostResolver','HostDiscovery',
        'PanelDiscovery','PlaybackDiscovery' | ForEach-Object { "app/src/main/java/dev/ytmlyrics/hook/$_.java" }
    $sources += 'core/src/main/java/dev/ytmlyrics/core/Song.java', 'tools/host-check/HostSampleCheck.java',
        'tools/host-check/SyntheticPlayers.java'
    & javac -encoding UTF-8 -cp $classpath -d $classes @sources
    if ($LASTEXITCODE) { throw 'Could not compile the local host check.' }
    & java -Xmx512m -cp $classpath dev.ytmlyrics.hook.SyntheticPlayers $classes $platform
    if ($LASTEXITCODE) { throw 'Synthetic host check failed.' }
    if (-not $SyntheticOnly) {
        & java -Xmx512m -cp $classpath dev.ytmlyrics.hook.HostSampleCheck $classes $samplesFound.FullName
        if ($LASTEXITCODE) { throw 'Host check failed.' }
    }
} finally { Pop-Location }
