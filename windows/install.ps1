# Owner: GHOST-NOTE (created 2026-12-30)
# Installs the melody program and its model for the Generate mod, on Windows 10 or later. No administrator, no Python.
#   install.cmd                      download the model, then test the program with it
#   install.cmd -OwnModel F.gguf     also offer a model of your own as "My melodies"
#   install.cmd -From FOLDER         take the model from a folder instead of downloading it
param([string]$OwnModel, [string]$From)
$ErrorActionPreference = 'Stop'
$Version = '0.1.1'
$ModelUrl = 'https://github.com/Taikakim/patchbay-tools/releases/download/v0.1.0/orpheus-melody-q8.gguf'
$Model = 'orpheus-melody-q8.gguf'
$Here = $PSScriptRoot
$To = Join-Path $env:LOCALAPPDATA 'patchbay-tools'
$Bin = Join-Path $To "engine-$Version"
$Config = Join-Path (Join-Path (Join-Path $env:USERPROFILE '.config') 'sao') 'note_generator.properties'   # where the mod looks
$Utf8 = New-Object System.Text.UTF8Encoding($false)

function Fail($text) { Write-Host "Not installed: $text" -ForegroundColor Red; exit 1 }
function Good($file) {
    if (-not (Test-Path -LiteralPath $file)) { return $false }
    $want = ([IO.File]::ReadAllText((Join-Path $Here 'model.sha256')) -split '\s+')[0]
    return (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -eq $want
}
# One short melody, to see that it works before anything points to it.
function Try-Model($file) {
    $ask = '{"id":1,"task":"continue","tempo":120,"notes":[{"start":0,"length":0.5,"key":60,"velocity":0.8},{"start":0.5,"length":0.5,"key":63,"velocity":0.8}],"key":null,"in_key":false,"length_beats":4,"takes":1,"variety":50,"max_jump":null,"range":null,"shape":"free","seed":1}'
    $in = Join-Path $To 'test-in.txt'; $out = Join-Path $To 'test-out.txt'; $log = Join-Path $To 'test.log'
    [IO.File]::WriteAllText($in, $ask + "`n", $Utf8)
    $run = Start-Process -FilePath (Join-Path $Bin 'melody-engine.exe') -ArgumentList "--model `"$file`"" -NoNewWindow -Wait -PassThru `
        -RedirectStandardInput $in -RedirectStandardOutput $out -RedirectStandardError $log
    if (-not [IO.File]::ReadAllText($out).Contains('"notes"')) { Fail "the program wrote no melody with $file (code $($run.ExitCode)); see $log" }
}

try {
    if (-not (Test-Path -LiteralPath (Join-Path (Join-Path $Here 'engine') 'melody-engine.exe'))) { Fail 'unpack the whole ZIP first (right-click it, Extract All), then run install.cmd from the unpacked folder' }
    if ($OwnModel) {
        if (-not (Test-Path -LiteralPath $OwnModel)) { Fail "no such file: $OwnModel" }
        $OwnModel = (Resolve-Path -LiteralPath $OwnModel).ProviderPath
    }
    New-Item -ItemType Directory -Force -Path $Bin, (Split-Path $Config) | Out-Null
    foreach ($file in Get-ChildItem -LiteralPath (Join-Path $Here 'engine')) {
        $copy = Join-Path $Bin $file.Name
        if ((Test-Path -LiteralPath $copy) -and (Get-FileHash -LiteralPath $copy).Hash -eq (Get-FileHash -LiteralPath $file.FullName).Hash) { continue }
        try { Copy-Item -LiteralPath $file.FullName -Destination $copy -Force } catch { Fail "$copy can't be written. Quit Bitwig and try again" }
        try { Unblock-File -LiteralPath $copy } catch { }     # the mark that it came from the internet
    }
    $modelFile = Join-Path $To $Model
    if (Good $modelFile) { Write-Host "have $Model" }
    else {
        $part = Join-Path $To "$Model.part"
        if ($From) { Copy-Item -LiteralPath (Join-Path $From $Model) -Destination $part -Force }
        else {
            Write-Host "downloading $Model (510 MB)"
            $curl = Get-Command curl.exe, curl -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
            if (-not $curl) { Fail "curl is missing (Windows 10 has it since 2018). Download $ModelUrl yourself and run install.cmd -From FOLDER" }
            & $curl.Source -fL --progress-bar -C - -o $part $ModelUrl
            if ($LASTEXITCODE -ne 0) { Fail "the download stopped, see above. Run this again to go on with it. If it goes on failing, delete $part" }
        }
        if (-not (Good $part)) { Fail "the download is damaged: delete $part and run this again" }
        Move-Item -LiteralPath $part -Destination $modelFile -Force
    }
    Try-Model $modelFile
    if ($OwnModel) { Try-Model $OwnModel }

    # Other lines of the config stay as they are. Forward slashes: a backslash means something else in this file.
    $set = [ordered]@{ program = (Join-Path $Bin 'melody-engine.exe'); model = $modelFile }
    if ($OwnModel) { $set['own_model'] = $OwnModel }
    $lines = @()
    if (Test-Path -LiteralPath $Config) { $lines = @([IO.File]::ReadAllLines($Config, $Utf8)) }
    foreach ($name in $set.Keys) {
        $lines = @($lines | Where-Object { -not $_.StartsWith("$name=") }) + "$name=$($set[$name].Replace('\', '/'))"
    }
    [IO.File]::WriteAllLines($Config, [string[]]$lines, $Utf8)
    Write-Host 'The note engine works. Next: add the mod in Patchbay (see the README on GitHub).' -ForegroundColor Green
} catch { Fail $_ }
