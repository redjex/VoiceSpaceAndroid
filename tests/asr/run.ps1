param([string]$Sdk = $env:ANDROID_HOME)
$ErrorActionPreference = 'Stop'
$root = Resolve-Path "$PSScriptRoot/../.."
if (!$Sdk) {
    $Sdk = ((Get-Content "$root/local.properties" | Select-String '^sdk\.dir=').Line -replace '^sdk\.dir=', '').Replace('\:', ':').Replace('\\', '\')
}
$jar = Join-Path $Sdk 'platforms/android-36/android.jar'
$out = New-Item -ItemType Directory -Force "$root/build/asr-checks"
$src = "$root/app/src/main/java/com/voicespace/app"
& javac -cp $jar -d $out.FullName "$src/AudioDecoder.java" "$src/GigaAmFrontend.java" "$src/AsrBoundary.java" "$src/PcmChunks.java" "$PSScriptRoot/AsrQualityChecks.java"
if ($LASTEXITCODE) { exit $LASTEXITCODE }
& java -Xmx32m "-Djava.io.tmpdir=$($out.FullName)" -cp "$($out.FullName)$([IO.Path]::PathSeparator)$jar" com.voicespace.app.AsrQualityChecks
exit $LASTEXITCODE
