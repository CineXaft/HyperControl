# Build only this project's release APK, signed with the PUBLIC AOSP test identity.
# Usage: powershell.exe -NoProfile -File .\scripts\build-release.ps1
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$savedJava = $env:JAVA_HOME
$savedHome = $env:ANDROID_HOME
$savedSdk = $env:ANDROID_SDK_ROOT
$savedTls = [Net.ServicePointManager]::SecurityProtocol

try {
    if (-not $env:JAVA_HOME) {
        $jdk = Get-ChildItem -LiteralPath "$env:ProgramFiles\Microsoft" -Directory -Filter 'jdk-21*' |
            Sort-Object Name -Descending | Select-Object -First 1
        if (-not $jdk) { throw 'Set JAVA_HOME to JDK 21 or install Microsoft JDK 21.' }
        $env:JAVA_HOME = $jdk.FullName
    }
    $sdk = $env:ANDROID_HOME
    if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
    if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_SDK_ROOT = $sdk
    $java = Join-Path $env:JAVA_HOME 'bin\java.exe'
    $wrapper = Join-Path $root 'gradle\wrapper\gradle-wrapper.jar'
    $zipalign = Join-Path $sdk 'build-tools\35.0.0\zipalign.exe'
    $apksigner = Join-Path $sdk 'build-tools\35.0.0\apksigner.bat'
    $aapt2 = Join-Path $sdk 'build-tools\35.0.0\aapt2.exe'
    foreach ($file in @($java, $wrapper, $zipalign, $apksigner, $aapt2)) {
        if (-not (Test-Path -LiteralPath $file -PathType Leaf)) { throw "Required tool missing: $file" }
    }

    # SHA-256 of decoded files fetched from this exact official AOSP tag.
    # These are deliberately public test keys, NOT private release/platform credentials.
    $base = 'https://android.googlesource.com/platform/build/+/refs/tags/android-15.0.0_r1/target/product/security/'
    $hashes = @{
        'testkey.pk8' = '495675d32e89a149d5abe191f4e9c0e218b9068714e9b53a7c91e164a0741a23'
        'testkey.x509.pem' = 'a4384ba815b9499a5ce349b4e33c1755278873fe2eac150a068823f526e6dbde'
    }
    $cache = Join-Path $env:LOCALAPPDATA 'HyperControl\signing\aosp-android-15.0.0_r1'
    New-Item -ItemType Directory -Path $cache -Force | Out-Null
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    foreach ($name in $hashes.Keys) {
        $file = Join-Path $cache $name
        if (-not (Test-Path -LiteralPath $file -PathType Leaf)) {
            $response = Invoke-WebRequest -UseBasicParsing -Uri ($base + $name + '?format=TEXT')
            $bytes = [Convert]::FromBase64String([string]$response.Content)
            $sha = [Security.Cryptography.SHA256]::Create()
            try { $hash = [BitConverter]::ToString($sha.ComputeHash($bytes)).Replace('-', '').ToLowerInvariant() }
            finally { $sha.Dispose() }
            if ($hash -ne $hashes[$name]) { throw "Official download hash mismatch: $name" }
            [IO.File]::WriteAllBytes($file, $bytes)
        }
        if ((Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $hashes[$name]) {
            throw "Cached AOSP testkey hash mismatch; remove this file and retry: $file"
        }
    }

    Push-Location -LiteralPath $root
    try {
        & $java '-Dorg.gradle.jvmargs=-Xmx2g -XX:MaxMetaspaceSize=1g' '-classpath' $wrapper `
            'org.gradle.wrapper.GradleWrapperMain' '--no-daemon' ':app:assembleRelease'
        if ($LASTEXITCODE -ne 0) { throw "Gradle failed with exit code $LASTEXITCODE." }
    } finally { Pop-Location }

    $release = Join-Path $root 'app\build\outputs\apk\release'
    $metadata = Get-Content -LiteralPath (Join-Path $release 'output-metadata.json') -Raw | ConvertFrom-Json
    $elements = @($metadata.elements)
    if ($metadata.applicationId -ne 'com.cinexaft.hypercontrol' -or
        $metadata.variantName -ne 'release' -or $elements.Count -ne 1) {
        throw 'Expected exactly one HyperControl release APK in output-metadata.json.'
    }
    $entry = $elements[0]
    $version = [string]$entry.versionName
    $filename = [string]$entry.outputFile
    if ($version -notmatch '^[0-9A-Za-z][0-9A-Za-z._-]*$' -or
        $filename -cne 'app-release-unsigned.apk') {
        throw 'Unexpected release version or unsigned output filename.'
    }
    $unsigned = Join-Path $release $filename
    if (-not (Test-Path -LiteralPath $unsigned -PathType Leaf)) { throw "Missing APK: $unsigned" }
    $destination = Join-Path $release "HyperControl-$version-release.apk"
    $temporary = Join-Path $release ('.signing-' + [Guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Path $temporary | Out-Null
    $aligned = Join-Path $temporary 'aligned.apk'
    $signed = Join-Path $temporary "HyperControl-$version-release.apk"
    # The module reads its own strings by ID. Name-based lookups target host APKs only.
    $optimized = Join-Path $temporary 'optimized.apk'
    & $aapt2 'optimize' '--collapse-resource-names' '--deduplicate-entry-values' '-o' $optimized $unsigned
    if ($LASTEXITCODE -ne 0) { throw "Resource optimization failed; files retained in $temporary" }
    # SDK Zopfli recompresses deflated entries only; resources.arsc stays stored.
    & $zipalign '-P' '16' '-z' '-f' '4' $optimized $aligned
    if ($LASTEXITCODE -ne 0) { throw "zipalign failed; files retained in $temporary" }
    & $apksigner 'sign' '--key' (Join-Path $cache 'testkey.pk8') `
        '--cert' (Join-Path $cache 'testkey.x509.pem') '--v4-signing-enabled' 'false' '--out' $signed $aligned
    if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed; files retained in $temporary" }
    & $apksigner 'verify' '--verbose' '--print-certs' $signed
    if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed; files retained in $temporary" }
    & $zipalign '-c' '-P' '16' '4' $signed
    if ($LASTEXITCODE -ne 0) { throw "APK alignment verification failed; files retained in $temporary" }

    # Verify the signed APK still contains the single R8 DEX and the native DexKit library.
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $apk = [IO.Compression.ZipFile]::OpenRead($signed)
    try {
        $dex = @($apk.Entries | Where-Object { $_.FullName -cmatch '^classes[0-9]*\.dex$' })
        if ($dex.Count -ne 1 -or $dex[0].FullName -cne 'classes.dex') {
            throw 'Expected a single classes.dex in the signed APK.'
        }
        foreach ($name in @('classes.dex', 'lib/arm64-v8a/libdexkit.so')) {
            $part = $apk.GetEntry($name)
            if (-not $part -or $part.Length -eq 0) { throw "Missing or empty APK entry: $name" }
            Write-Host ("{0}: {1} bytes, {2} compressed" -f $name, $part.Length, $part.CompressedLength)
        }
    } finally { $apk.Dispose() }

    # Publish and remove unsigned/intermediate APKs only after successful verification.
    Move-Item -LiteralPath $signed -Destination $destination -Force
    Remove-Item -LiteralPath $unsigned -Force
    Remove-Item -LiteralPath $temporary -Recurse -Force
    Write-Host "Verified AOSP testkey release: $destination"
} finally {
    $env:JAVA_HOME = $savedJava
    $env:ANDROID_HOME = $savedHome
    $env:ANDROID_SDK_ROOT = $savedSdk
    [Net.ServicePointManager]::SecurityProtocol = $savedTls
}
