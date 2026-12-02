param(
    [string]$Iscc = 'ISCC.exe',
    [switch]$UseBuiltImage
)
$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
$dist = Join-Path $repo 'dist\windows'
$image = Join-Path $repo 'desktopApp\build\compose\binaries\main\app\ChickenDay'
$proc = [Diagnostics.Process]::GetCurrentProcess()
$priority = $proc.PriorityClass
$mask = $proc.ProcessorAffinity.ToInt64()
Push-Location $repo
try {
    $proc.PriorityClass = 'BelowNormal'
    $proc.ProcessorAffinity = [IntPtr]($mask -band (-$mask))
    if (!$UseBuiltImage) {
        & "$PSScriptRoot\quiet-gradle.ps1" ':desktopApp:createDistributable'
        if ($LASTEXITCODE) { throw 'Gradle did not produce a distributable' }
    }
    if (!(Test-Path -LiteralPath "$image\ChickenDay.exe")) { throw "Application image missing: $image" }
    New-Item -ItemType Directory -Force -Path $dist | Out-Null
    & $Iscc "/DAppImage=$image" "/DDistDir=$dist" "$PSScriptRoot\installer.iss"
    if ($LASTEXITCODE) { throw 'Inno Setup failed' }
    $shellDir = Join-Path $repo 'desktopApp/build/portable-shell'
    New-Item -ItemType Directory -Force -Path $shellDir | Out-Null
    & $Iscc "/DIntegrationOutput=$shellDir" "$PSScriptRoot\portable-shell.iss"
    if ($LASTEXITCODE) { throw 'Portable integration packaging failed' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = Join-Path $dist 'ChickenDay-1.0.0-windows-x64-portable.zip'
    $temp = Join-Path $dist ([Guid]::NewGuid().ToString()+'.tmp')
    try {
        $archive = [IO.Compression.ZipFile]::Open($temp,[IO.Compression.ZipArchiveMode]::Create)
        try {
            foreach ($file in [IO.Directory]::EnumerateFiles($image,'*',[IO.SearchOption]::AllDirectories)) {
                $relative = [IO.Path]::GetRelativePath($image,$file).Replace('\','/')
                [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive,$file,"ChickenDay/$relative",
                    [IO.Compression.CompressionLevel]::Fastest) | Out-Null
            }
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive,
                (Join-Path $shellDir 'ChickenDay-Register.exe'), 'ChickenDay/ChickenDay-Register.exe',
                [IO.Compression.CompressionLevel]::NoCompression) | Out-Null
        } finally { $archive.Dispose() }
        [IO.File]::Move($temp,$zip,$true)
    } finally {
        if ([IO.File]::Exists($temp)) { [IO.File]::Delete($temp) }
    }
    Get-FileHash -Algorithm SHA256 -LiteralPath $zip,(Join-Path $dist 'ChickenDay-1.0.0-windows-x64-setup.exe')
} finally {
    Pop-Location
    $proc.ProcessorAffinity = [IntPtr]$mask
    $proc.PriorityClass = $priority
}
