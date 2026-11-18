param([string]$Serial = 'emulator-5554', [switch]$Download, [switch]$Push)
$ErrorActionPreference = 'Stop'
$dir = Join-Path $PSScriptRoot '../../build/model-alternative'
$base = 'https://huggingface.co/istupakov/gigaam-v3-onnx/resolve/322c3b29492673eb7d0b434bfa9dfb8653e34d02'
$files = @{
    'v3_e2e_ctc.int8.onnx' = '2e3fcb7a7b66030336fd10c2fcfb033bd1dc7e1bf238fe5cfd83b1d0cfc9d28e'
    'v3_e2e_ctc_vocab.txt' = '142de7570b3de5b3035ce111a89c228e80e6085273731d944093ddf24fa539cd'
}
New-Item -Type Directory -Force $dir | Out-Null
function Device([string[]]$Arguments) {
    & "$env:ANDROID_HOME/platform-tools/adb.exe" -s $Serial @Arguments
    if ($LASTEXITCODE) { throw "adb failed: $Arguments" }
}
foreach ($f in $files.Keys) {
    $path = Join-Path $dir $f
    if ($Download -and !(Test-Path $path)) {
        curl.exe -fLsS --retry 2 "$base/$f" -o "$path.part"
        if ($LASTEXITCODE) { throw "download failed: $f" }
        if ((Get-FileHash "$path.part").Hash -ne $files[$f]) { throw "checksum mismatch: $f" }
        Move-Item "$path.part" $path
    }
    if ((Get-FileHash $path).Hash -ne $files[$f]) { throw "checksum mismatch: $f" }
    if ($Push) {
        $pkg = 'com.voicespace.app'; $target = "no_backup/speech-compact-v2/$f"
        $stage = "/data/local/tmp/ctc-$([guid]::NewGuid())"
        Device @('push',$path,$stage)
        try {
            Device @('shell','run-as',$pkg,'mkdir','-p','no_backup/speech-compact-v2')
            Device @('shell','run-as',$pkg,'cp',$stage,$target)
            $hash = Device @('shell','run-as',$pkg,'sha256sum',$target)
            if ($hash.Split(' ')[0] -ne $files[$f]) { throw "device checksum mismatch: $f" }
        } finally { Device @('shell','rm',$stage) }
    }
    Write-Output "Verified $f"
}
