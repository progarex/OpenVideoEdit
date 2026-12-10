[CmdletBinding()]
param(
    [string]$SigningDirectory = (Join-Path $env:LOCALAPPDATA 'Corto\signing')
)

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$names = @('CORTO_STORE_FILE', 'CORTO_STORE_PASSWORD', 'CORTO_KEY_ALIAS', 'CORTO_KEY_PASSWORD')
$prior = @{}
foreach ($name in $names) { $prior[$name] = [Environment]::GetEnvironmentVariable($name, 'Process') }

function Unprotect-Password([Security.SecureString]$Value) {
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Value)
    try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}

$pushed = $false
try {
    $present = @($names | Where-Object { -not [string]::IsNullOrWhiteSpace($prior[$_]) })
    if ($present.Count -eq 0) {
        $file = Join-Path $SigningDirectory 'credentials.clixml'
        if (-not (Test-Path -LiteralPath $file)) { throw 'No signing credentials. Run New-CortoUploadKey.ps1 or supply all four CORTO_* process environment variables.' }
        $credentials = Import-Clixml -LiteralPath $file
        $env:CORTO_STORE_FILE = $credentials.StoreFile
        $env:CORTO_KEY_ALIAS = $credentials.KeyAlias
        $env:CORTO_STORE_PASSWORD = Unprotect-Password $credentials.StorePassword
        $env:CORTO_KEY_PASSWORD = Unprotect-Password $credentials.KeyPassword
    } elseif ($present.Count -ne $names.Count) {
        throw 'Partial signing environment: supply all four CORTO_* variables, or clear them to use the protected local credentials.'
    }
    Push-Location $repo
    $pushed = $true
    & .\gradlew.bat :app:bundleRelease :app:assembleRelease :app:lintRelease -PcortoPlayRelease=true --no-daemon --console=plain
    if ($LASTEXITCODE -ne 0) { throw "Release build failed (exit $LASTEXITCODE). No upload or publication was performed." }
    $bundle = Join-Path $repo 'app\build\outputs\bundle\release\app-release.aab'
    $distribution = Join-Path $repo 'app\build\outputs\bundle\release\corto-0.2.3.aab'
    $signingArguments = @(
        '-keystore', $env:CORTO_STORE_FILE,
        '-storepass:env', 'CORTO_STORE_PASSWORD',
        '-keypass:env', 'CORTO_KEY_PASSWORD',
        '-sigalg', 'SHA256withRSA', '-digestalg', 'SHA-256',
        '-signedjar', $distribution, $bundle, $env:CORTO_KEY_ALIAS
    )
    & jarsigner @signingArguments
    if ($LASTEXITCODE -ne 0) { throw 'Distribution AAB signing failed.' }
    & jarsigner -verify $distribution
    if ($LASTEXITCODE -ne 0) { throw 'Distribution AAB signature verification failed.' }
    $sdk = $env:ANDROID_HOME
    if (-not $sdk) { $sdk = $env:ANDROID_SDK_ROOT }
    if (-not $sdk) { throw 'Set ANDROID_HOME to verify the APK with apksigner.' }
    $apk = Join-Path $repo 'app\build\outputs\apk\release\app-release.apk'
    & (Join-Path $sdk 'build-tools\36.0.0\apksigner.bat') verify --verbose --print-certs $apk
    if ($LASTEXITCODE -ne 0) { throw 'Release APK signature verification failed.' }
    Write-Output "Google Play upload bundle: $distribution"
    Write-Output "Direct-install release APK: $apk"
} finally {
    if ($pushed) { Pop-Location }
    foreach ($name in $names) { [Environment]::SetEnvironmentVariable($name, $prior[$name], 'Process') }
}
