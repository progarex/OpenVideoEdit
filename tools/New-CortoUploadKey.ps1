[CmdletBinding()]
param(
    [string]$SigningDirectory = (Join-Path $env:LOCALAPPDATA 'Corto\signing')
)

$ErrorActionPreference = 'Stop'
if ($env:OS -ne 'Windows_NT') { throw 'This helper protects credentials with Windows DPAPI. Use an external keystore and environment variables on other systems.' }
$repo = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$directory = [IO.Path]::GetFullPath($SigningDirectory)
if ($directory.TrimEnd('\').Equals($repo, [StringComparison]::OrdinalIgnoreCase) -or
    $directory.StartsWith($repo.TrimEnd('\') + '\', [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Signing files must stay outside the repository.'
}
$key = Join-Path $directory 'corto-upload.p12'
$credentials = Join-Path $directory 'credentials.clixml'
$certificate = Join-Path $directory 'upload-certificate.pem'
foreach ($path in @($key, $credentials, $certificate)) {
    if (Test-Path -LiteralPath $path) { throw "Refusing to overwrite existing signing material: $path" }
}
$keytool = (Get-Command keytool -ErrorAction Stop).Source
[IO.Directory]::CreateDirectory($directory) | Out-Null
$identity = [Security.Principal.WindowsIdentity]::GetCurrent()
$acl = New-Object Security.AccessControl.DirectorySecurity
$acl.SetOwner($identity.User)
$acl.SetAccessRuleProtection($true, $false)
$rule = New-Object Security.AccessControl.FileSystemAccessRule(
    $identity.User,
    [Security.AccessControl.FileSystemRights]::FullControl,
    [Security.AccessControl.InheritanceFlags]'ContainerInherit, ObjectInherit',
    [Security.AccessControl.PropagationFlags]::None,
    [Security.AccessControl.AccessControlType]::Allow
)
$acl.AddAccessRule($rule)
Set-Acl -LiteralPath $directory -AclObject $acl
$bytes = New-Object byte[] 32
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
try { $rng.GetBytes($bytes) } finally { $rng.Dispose() }
$password = [Convert]::ToBase64String($bytes)
$protected = ConvertTo-SecureString $password -AsPlainText -Force
[pscustomobject]@{
    StoreFile = $key
    KeyAlias = 'corto-upload'
    StorePassword = $protected
    KeyPassword = $protected
} | Export-Clixml -LiteralPath $credentials
$previous = $env:CORTO_NEW_UPLOAD_PASSWORD
try {
    $env:CORTO_NEW_UPLOAD_PASSWORD = $password
    & $keytool -genkeypair -storetype PKCS12 -keystore $key -alias 'corto-upload' `
        -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Corto Upload' `
        -storepass:env CORTO_NEW_UPLOAD_PASSWORD -keypass:env CORTO_NEW_UPLOAD_PASSWORD -noprompt
    if ($LASTEXITCODE -ne 0) { throw 'Key generation failed. Protected credentials were retained for recovery; do not overwrite or discard existing files.' }
    & $keytool -exportcert -rfc -keystore $key -alias 'corto-upload' `
        -storepass:env CORTO_NEW_UPLOAD_PASSWORD -file $certificate
    if ($LASTEXITCODE -ne 0) { throw 'The key exists, but exporting its public certificate failed.' }
} finally {
    $env:CORTO_NEW_UPLOAD_PASSWORD = $previous
    $password = $null
    [Array]::Clear($bytes, 0, $bytes.Length)
}
Write-Output "Upload key created outside the repository: $key"
Write-Output "Windows-user-protected credentials: $credentials"
Write-Output "Public upload certificate: $certificate"
Write-Output 'Back up the keystore and password securely. The DPAPI file works only for this Windows user/profile; it is not a portable backup.'
