# Signed release: build and key custody

Updated on 2026-12-07 at the user's explicit request. This is a signed
**testing-first release candidate**, not production or Google policy approval.
Nothing was committed, uploaded, published, or deployed.

## Frozen identity

- Application ID: `org.libreframe.app` (unchanged).
- Version: `0.2.3`; version code: `6`; adds12 transitions,15 video styles and6
  color looks, visible Apply & preview, confirmed handle preparation and updated
  offline Help. Studio only, no foreground-service or notification permissions.
- Minimum Android: API29 / Android10; target API36; compile API37.
- Label on the device: Corto. Proposed store name: Corto Studio.
- Media3 remains `1.12.0-rc01`; the AGP9.0.1/compile-SDK37 recommendation is
  visible, not suppressed.
- This package includes the existing dirty working tree, including transitions.
  The source manifest records actual file bytes; it is not a clean tagged commit.

If a higher version code was ever uploaded to this package in Play, choose a
strictly higher code and rebuild **before** upload. Package availability and
account ownership cannot be checked offline.

## Deliverables

The handoff ZIP contains:

- `corto-0.2.3.aab`: upload this to Play Console, not the APK.
- `corto-0.2.3.apk`: direct-install release APK for controlled testing.
- `upload-certificate.pem`: **public** upload certificate, safe to give Play.
- `SHA256SUMS.txt`, `source-files.sha256`, and `release-verification.json`.
- The listing/privacy/declaration documents and real screenshots/brand assets.
- Complete generated runtime/font notices.

Local build outputs:

```text
app\build\outputs\bundle\release\corto-0.2.3.aab
app\build\outputs\apk\release\app-release.apk
app\build\outputs\play\0.2.3\
app\build\outputs\play\corto-0.2.3-creative-release.zip
```

Google Play signs delivered APKs with its **app-signing** key, normally
Google-generated when enrolling a new app. This local key is the **upload**
key. Do not confuse their certificate fingerprints. The directly installed
APK uses the upload key and may therefore **not** update to/from a
Play-installed copy signed with Google's different key.

Likewise, an old debug installation has another certificate. Never uninstall
a user's working app to force an update: that removes private drafts,
recordings and grants. Use a separate test environment. The screenshot run
used a disposable read-only emulator clone, not a physical/user installation.

## Private key location — never upload these files

The new key is stored **outside the repository**:

```text
%LOCALAPPDATA%\Corto\signing\corto-upload.p12
%LOCALAPPDATA%\Corto\signing\credentials.clixml
%LOCALAPPDATA%\Corto\signing\upload-certificate.pem
```

The folder ACL grants only the current Windows user access. Passwords were
randomly generated, not printed or passed as plaintext arguments. The
credential file uses Windows DPAPI through SecureString/CLIXML; Gradle and
keytool receive credentials only in the build process environment.

**Back up the `.p12` and its actual password securely and separately.**
The DPAPI file alone is **not a portable backup**: it depends on this Windows
user/profile. Losing that profile can prevent decryption even if you copy
the CLIXML file. Use a trusted password manager and an encrypted offline key
backup. Do not put either in Git, the submission ZIP, email, screenshots,
chat, a public drive, or the Play listing. The helper does not promise secure
deletion of every process-memory copy.

For private local recovery on this Windows profile, import the CLIXML file
in a local PowerShell window and use a `PSCredential`'s
`GetNetworkCredential().Password` to transfer the SecureString into your
password manager. Do **not** paste that value into this conversation or
save it to an unencrypted file. Rebuilds below decrypt automatically and
do not require displaying the password.

Upload certificate SHA256:

```text
A8:D0:31:71:9F:3E:E4:62:C3:BC:E4:5C:DF:D4:33:23:
77:04:0B:64:10:F6:57:3E:16:3E:1D:87:F5:FD:58:2A
```

## Rebuild on the current Windows profile

Requirements are the existing JDK17, wrapper/SDK tools, Android platforms36/37,
and network access only for build-time dependency resolution.

From a PowerShell environment in which local scripts are authorized:

```powershell
.\tools\Build-CortoPlayRelease.ps1
```

On this machine the default policy blocks `.ps1` execution. It was **not
changed or bypassed**; the same native keytool/Gradle/JDK steps were executed
as explicit shell commands for this task. Have the machine owner approve a
local script-execution policy before using the helper. Do not weaken an
organization's execution policy.

The helper loads DPAPI-protected credentials, runs the signed release
bundle/APK build plus release lint with `-PcortoPlayRelease=true`, and restores
the calling process's signing environment in `finally`. A single-use Gradle
daemon is requested; passwords are not Gradle project/command-line properties.
It then signs the distribution AAB with standard JDK `jarsigner` so
`META-INF/MANIFEST.MF` precedes payload entries for streaming JAR readers.
The AAB payload was checked unchanged by this signing step. Self-signed
certificate/no timestamp warnings are normal for this upload certificate,
not a public-CA or timestamping claim.

To supply an existing key instead, configure all four **process** environment
variables without exposing passwords:

```text
CORTO_STORE_FILE
CORTO_STORE_PASSWORD
CORTO_KEY_ALIAS
CORTO_KEY_PASSWORD
```

The key must already exist outside this repository. Missing/partial signing
configuration fails closed for the Play release; no debug key fallback.
`-PcortoAlpha=true` remains the separate historical alpha path and cannot be
combined with `-PcortoPlayRelease=true`. Ordinary debug versions are unchanged.

`New-CortoUploadKey.ps1` exists only for a genuinely **new** upload identity.
Do **not** run it to update this app; preserve the key already created.
It refuses to overwrite an existing key or protected credentials.

## Verification and release boundary

The previous0.2.0/code3 archives remain untouched and still contain Classic
and foreground-service permissions. The0.2.1/code4 archives are Studio-only
but do not contain Help and Rate us. The0.2.2/code5 archives include those
home actions but not this new creative catalogue. None is the new0.2.3/code6
submission. Keep the same upload key and package identity. The current release
has R8 check-discard rules for Classic and a merged-manifest guard; final
bundle checks must also show no service components or FGS permissions.

See the new0.2.3 handoff's `release-verification.json` for exact hashes,
certificate, tool outputs/counts and actual smoke checks. Signatures and
static16KB checks do not substitute for Play-generated split/device testing,
physical-device correctness, policy declarations, rights, or owner approval.

The local candidate can enter a separately authorized testing workflow.
Before production, finish the unchecked items in [README.md](README.md),
including real contact/privacy hosting and in-app policy access, audience/
IARC, rights and the still-open engineering gates. FGS evidence is not needed
for the verified Studio-only artifact, but older active bundles can still
trigger Play's declaration requirements.
No placeholder privacy page or unconfirmed declaration should be submitted.
