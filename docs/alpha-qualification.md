# Corto alpha qualification

N5 is in progress. The deliverable is a **local engineering package**. This document and generated candidate metadata are evidence inventories, not a signed-alpha or public-release approval. Separate-context engineering review is complete; external distribution/legal/policy approval is not.

## Automated process-death check

Use a disposable emulator with JDK 17 and the existing Android SDK; run from the repository root:

```powershell
& "$env:JAVA_HOME\bin\java.exe" .\tools\TestProcessRecovery.java emulator-5554 10
```

The host builds/installs candidate-version debug and test APKs, waits for an acknowledged UI edit and a real foreground-service export blocked in a test-owned provider, checks the exact live PID, uses Android `am force-stop`, confirms the process disappeared, then verifies from a different process. This avoids relying on cross-domain `run-as kill` permissions on older Android versions. It checks the acknowledged trim, source hash, interrupted state and exact destination history. Invalid input is rejected before the kill; unacknowledged raw input is not promised to survive an abrupt foreground kill. Test-owned projects/documents/grants are removed and prior editor/job journals restored. The test runner/provider are not production components.

If interrupted externally, run the installed runner's cleanup phase before rerunning:

```powershell
& "$env:ANDROID_HOME\platform-tools\adb.exe" -s emulator-5554 shell am instrument -w -e phase cleanup org.libreframe.app.test/org.libreframe.app.RecoveryQualificationRunner
```

Results, exact APK hashes and each cycle's instrumentation output go to `app/build/reports/process-recovery/`. At least ten successful cycles and cleanup are required; a one-cycle smoke run does not pass that gate. This provider-blocked export interruption does not substitute for every possible interruption during sample writes or system storage exhaustion.

## Ten-minute decoded A/V reference

With one disposable emulator connected:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest -PcortoAlpha=true '-Pandroid.testInstrumentationRunnerArguments.class=org.libreframe.app.ExportCoreTest,org.libreframe.app.LongAvSyncTest' --no-daemon --console=plain
```

The test generates original 64x64, 30 fps Baseline H.264 and 48 kHz mono AAC-LC media. Three-frame flashes and 100 ms tone bursts originate at 2, 300 and 598 seconds. AAC encoder padding beyond the ten-minute reference is excluded; older AVC encoders receive both profile and level. The exported tracks are independently decoded through EOS: 18,000 video frames, all AAC buffers, actual image-plane luminance and actual PCM tone onsets. Every marker must exist and its absolute decoded A/V offset must be <= 50,000 microseconds. The duration/first-frame and unchanged-source assertions are separate from that measurement.

`AV_SYNC_JSON` in the `CortoQualification` log and instrumentation output records actual marker times, offsets, decoder names, fingerprint, source/output/APK hashes, export duration and **after-decode** process PSS. Archive it before another run overwrites logs. This is a tiny synthetic-media correctness check, not a 1080p corpus, a ten-minute real-time preview, peak-memory measurement, physical-device benchmark or thermal qualification.

## Full-resolution documents in airplane mode

`SupportedMediaQualificationTest` exercises these original, generated document-provider sources:

| Source | Encoded size | Rotation metadata | Audio |
|---|---|---|---|
| Landscape, two seconds at 30 fps | 1920x1080 | 0 | None |
| Native portrait, two seconds at 30 fps | 1080x1920 | 0 | None |
| Rotated portrait, two seconds at 30 fps | 1280x720 | 90 | AAC-LC mono |
| Rotated portrait, two seconds at 30 fps | 1280x720 | 270 | AAC-LC stereo |
| Upside-down, two seconds at 30 fps | 640x480 | 180 | None |
| Portable short clip, two frames / 80 ms at 25 fps | 64x64 | 0 | None |
| Additional platform-specific single frame, 40 ms at 25 fps | 64x64 | 0 | None |

The six positive-export cases comprise the five full-resolution/rotation/AAC sources and the two-frame short clip; all six exported on both APIs. A seventh subcase retains the original single-frame fixture, which exported on API 36. API 29's own muxer generates this fixture with zero sample duration and no video `KEY_DURATION`, so that subcase passed the exact missing-duration `IOException`, unchanged source/drafts/output and `status=rejected-missing-duration` assertions. This is a fixture-specific fail-closed result, **not** rejection of all externally generated valid one-frame MP4s on API 29; general single-frame support there remains unqualified. Production duration validation is unchanged: no guessed duration or container-writing workaround.

For each positive-export case it obtains real persisted read grants, probes provider metadata, saves an accepted trim, reopens it through a fresh production store, preflights the source and exports the reviewed effective bounds. Every selected compressed sample must match the source, without additional samples/watermark/end card. Output dimensions, rotation, channel count, first timestamp, duration and decoded video-frame count are checked; every exported track decodes through EOS. Source hashes must remain unchanged, and owned drafts, outputs and newly acquired persistent grants are cleaned up.

The AAC compositions use the existing encoder in the instrumented app process. A restricted, bounded descriptor transfer publishes only the two named test-owned compositions into the separate Java fixture provider; original-media write access remains prohibited. No runtime dependency is added to the app or the standalone provider.

For the explicit offline check, start **one disposable read-only emulator**, allow boot/launcher startup to settle, and verify that Android System UI is healthy before enabling airplane mode:

```powershell
& "$env:ANDROID_HOME\platform-tools\adb.exe" -s emulator-5554 shell cmd connectivity airplane-mode enable
& "$env:ANDROID_HOME\platform-tools\adb.exe" -s emulator-5554 shell svc wifi disable
& "$env:ANDROID_HOME\platform-tools\adb.exe" -s emulator-5554 shell svc data disable
.\gradlew.bat :app:connectedDebugAndroidTest -PcortoAlpha=true '-Pandroid.testInstrumentationRunnerArguments.class=org.libreframe.app.SupportedMediaQualificationTest,org.libreframe.app.ExportCoreTest' '-Pandroid.testInstrumentationRunnerArguments.requireOffline=true' --no-daemon --console=plain
```

The test does not silently toggle radios on a user's device. With `requireOffline=true`, it requires airplane mode **and no default or connected networks before and after each case**, using temporary shell permission only to inspect connectivity. It also checks the production package has no Internet permission. A normal run without that argument still tests the corpus but reports `offlineVerified=false`, not an offline pass. Shut down the read-only helper afterward to discard its radio changes; do not use these commands on a shared physical device.

`CORPUS_JSON` records the six positive-export cases and the platform-specific single-frame outcome, exact installed APK hashes, fingerprint, source/output hashes, effective bounds and decoded counts; archive it as `corpus.json` alongside the per-API reports. These are short, low-complexity synthetic provider/core-pipeline checks, not complete on-screen preview/service workflows, a camera-footage/provider corpus, physical hardware decoding or performance qualification. Those broader gates remain open.

## Real storage exhaustion without filling shared disks

Run only against a disposable, root-capable Google APIs **userdebug emulator**:

```powershell
& "$env:JAVA_HOME\bin\java.exe" .\tools\TestStorageExhaustion.java emulator-5554
```

The host builds/installs qualification APKs and mounts a new **4 MiB tmpfs** inside a dedicated test directory. It preserves app ownership/SELinux labeling without disabling SELinux, rejects an existing mount path and restores the previous adb-root state. The instrumentation independently requires a different filesystem device and exactly 4 MiB capacity before allocating anything; allocation is additionally bounded. It never fills Android userdata, the host disk or user media.

The test requires actual `ENOSPC` and zero available blocks, not permission denial. It checks byte-exact preservation of the last acknowledged production-store draft, explicit draft/job errors, no service launch or successful job, export failure with checked partial-output deletion, unchanged source hash and successful saving after space is reclaimed. It uses isolated store contexts, not a full-storage Activity interaction. The host requires successful unmount/directory cleanup and root-state restoration before recording a pass. JSON, exact APK hashes and instrumentation output are in `app/build/reports/storage-exhaustion/`.

This exposed an API 29 muxer that returned success despite writing an empty file. Production export now releases/syncs the output and reads it back before completion: track/codec configuration, orientation, every compressed sample/count, timestamps and duration. Container timestamp rounding is bounded to 1 ms, except that the first AAC packet may start at zero within one AAC packet and at most 50 ms; later packets must retain the shared timing. Duration tolerance follows the effective video-frame/audio-packet bounds, including platforms exposing movie duration on a video track. A failed verification uses the existing checked cleanup/error path. The extra bounded read-back adds I/O; broader provider compatibility and physical performance remain open.

Picker/recreation qualification additionally found that concurrent metadata readers could make `AtomicFile.openRead` remove an active writer's `.new` file. `AtomicTextFile` now serializes reads and writes across instances in the app process, with a concurrent-record regression alongside the real cancellation/recreation check. This does not claim cross-process coordination for arbitrary external writers.

An isolated filesystem reaching real `ENOSPC` is not whole-device userdata exhaustion, a physical storage-controller failure or every provider's quota behavior. Those broader checks remain release gates.

## Destination permission ownership

A separate-context engineering review found that repeatedly retaining every export's persistent read/write grant could exhaust Android's grant budget and evict an older saved-source grant. Export jobs now journal **only newly acquired permission bits before acquisition**. Job schema 2 records that ownership; schema 1 remains readable without assuming ownership of existing permissions.

Release happens only after sample copying, read-back, descriptor closure and attempted partial-file cleanup finish. Foreground-start/acquisition failures and interruptions without a worker clean up immediately; interruptions with a live worker defer cleanup until that worker unwinds. Cold-process recovery retries both interrupted and already-terminal jobs. Cleanup remains serialized with job ownership, before publishing idle.

Pre-existing grants are not revoked. Newly acquired read access is retained if saved projects, migration copies, uncertain metadata or pending replacement/approval state require it; export-only write access is released. Completed documents and destination reuse-prevention history are not deleted. A cleanup error is logged and shown in job status/recovery state, retains durable ownership for retry and blocks new exports until recovery succeeds. Legacy grants without recorded ownership are deliberately not bulk-revoked from destination history.

Six real-grant regressions cover durable-before-acquire ordering, cancellation, foreground-start failure, pre-existing read access, active/terminal process recovery, saved/pending/uncertain sources, cleanup retry and strict/legacy schema handling. The real five-successive-export service regression also requires no retained destination grants and an intact source grant after each job. Cleared cleanup retries remove the warning. The fix passed 31 targeted job/editor/grant tests and the final revised 77-test suite on each API. Latest unit/lint results are 20 passing tests and debug/release lint 0 errors / 53 warnings each. This is bounded ownership coverage, not a destructive test that deliberately fills Android's global grant table.

## Candidate packaging

```powershell
.\gradlew.bat :app:packageAlpha -PcortoAlpha=true --no-daemon --console=plain
```

Without signing variables this creates a clearly named **unsigned, not installable** candidate in `app/build/outputs/alpha/`. It includes APK/checksum, resolved runtime notices, both OFL files, release notes, this gate inventory, base Git commit/dirty flag and a build-source SHA-256 manifest. The source manifest identifies a dirty working tree; a base commit alone does not identify uncommitted changes. A clean committed revision and archived verification reports are still needed for a release evidence pack.

The local engineering package passed `:app:packageAlpha` and independent package verification: Corto `0.2.0-alpha01`, version code 2, minimum API 29, target API 36 and no Internet permission. APK checksum sidecar/properties agree; all **125 `source-files.sha256` entries** match their inputs and the source-manifest hash matches metadata. All three bundled documents match their source bytes; the APK dependency-notice asset and both OFL entries match the standalone notices. `apksigner` exits 1 with `DOES NOT VERIFY`, as expected for a genuinely unsigned APK. This verifies an **unsigned, not installable local package**, not a signed/public alpha. Generated sidecars contain the exact artifact hashes; none is hardcoded here.

To sign a later candidate, supply **all four** environment variables outside the repository: `CORTO_STORE_FILE`, `CORTO_STORE_PASSWORD`, `CORTO_KEY_ALIAS`, `CORTO_KEY_PASSWORD`. The keystore must exist outside this repository. Do not pass passwords on command lines, paste them into chat or commit them. Partial configuration fails; there is no debug-key fallback or generated release key. Verify the resulting APK and certificate with SDK `apksigner verify --verbose --print-certs` and archive the certificate fingerprint separately. Signing does not clear qualification gates or prove update compatibility with another key.

## Gate inventory

Both APIs passed the revised two-frame/seventh-subcase suite and host gates on matching frozen application/test APKs. Both persisted archives passed final shape, metric and provenance checks, and the unsigned local engineering package passed identity/checksum/source-input/document/notice verification. The failed intermediate API 29 76/77 run diagnosed its muxer-generated missing-duration fixture; it is not counted as a pass. The suite count stays 77.

| Gate | State |
|---|---|
| Ten real process-death cycles on API 29 and API 36 | Final runs passed ten cycles per API on the same application/test APKs as the full suites |
| Unit/device regressions and release build/lint | 20 unit tests and 77 device tests per API passed with no failures/errors/skips; debug/release lint 0 errors / 53 warnings each; unsigned candidate packaging/verification passed, including 125 source inputs |
| Offline runtime and font notices | Generated from resolved Maven license metadata, with bundled upstream notice texts and both OFL files |
| Supported-media corpus plus physical low-memory/midrange devices; ten full workflows per physical device | Partially closed: six strict-offline positive exports per API; seventh single frame exported on API 36 and safely rejected for fixture-specific missing duration on API 29. Broader media/provider/physical full workflows remain open |
| Ten-minute independently decoded A/V markers at start/middle/end, <= 50 ms error | Final runs passed on both APIs for the generated 64x64 reference, maximum 42.729 ms |
| Real ENOSPC on an isolated filesystem | Final runs passed on both APIs: guarded 4 MiB volume, preserved drafts/sources, rejected jobs/exports, checked cleanup and restored volume/root state |
| Whole-device/provider-quota failures, broader media/provider/offline physical checks and peak memory/thermal metrics | Open |
| Approved external signing key, certificate verification and signed artifact | Blocked: no signing choice/credentials supplied |
| Separate-context engineering review | Complete; destination-grant finding fixed; not external public-release approval |
| Clean commit-linked evidence and external name/brand/codec/privacy/target-policy clearance | Open |
| Hosted CI | Deferred by user; not silently considered passed |

## Latest accepted results (2026-10-30)

- **Final API 29:** targeted corpus 1/1 and full suite 77/77 passed, zero failures/errors/skips, with `requireOffline=true` on the frozen revised application/test APKs. The first six cases exported 60 / 60 / 60 / 60 / 60 / 2 video frames, with the final positive short clip lasting 80 ms. The seventh original `corpus-short.mp4` fixture records `status=rejected-missing-duration`, with exact error/source/draft/no-output assertions. Source hashes are unchanged.
- **Final API 36:** targeted corpus 1/1 and full suite 77/77 passed, zero failures/errors/skips, with `requireOffline=true` on the exact same application/test APKs as API 29. All seven corpus cases record `status=exported`, including the two-frame 80 ms clip and one-frame 40 ms clip; strict offline conditions and unchanged source hashes passed.
- Both APIs passed ten real force-stop/recovery cycles (`tenCycleGatePassed=true`) and guarded 4 MiB real ENOSPC (`volumeRemoved=true`, `adbRootStateRestored=true`). Each ten-minute reference decoded 18,000 video frames and 28,125 AAC buffers; marker offsets were 42,728 / 42,729 / 42,728 microseconds.
- **20 unit tests passed; debug/release lint each reported 0 errors / 53 warnings.** The extra warning over the earlier 52-warning result is an unsuppressed `UseKtx` suggestion for the existing-style `Uri.parse` call, not a build error.
- Evidence directories are `app/build/reports/qualification/api29/` and `api36/`, with `current-regressions/`, `corpus.json`, `av-sync.json`, `process-recovery/` and `storage-exhaustion/`. Final root XML, JSON case shapes/statuses, A/V metrics and host properties were directly parsed and verified against the exact same current application/test APK hashes; no hash is hardcoded here. API 29's stale/missing root JSONs were repaired from the final persisted logs before this accepted persistence/provenance check.
- Both helpers stopped cleanly and `adb devices` was empty after cleanup. The dedicated API 29 AVD was deleted; the original API 35/36 AVDs were retained. No shared/original AVD was deleted.
- Fixture administration now runs through a test-only owner-process bridge rather than depending on production destination grants. No production permission or main-manifest expansion was introduced.
- Unsigned local candidate identity/checksums, all 125 source inputs, three bundled documents and all three APK notice entries passed verification. External signing/certificate/update checks and clean commit-linked release approval remain open.

## Earlier local baseline (2026-10-30)

These results precede destination-grant hardening and the expanded corpus. They are retained as historical evidence, not final proof of the updated code. The latest accepted revised results above supersede both API baselines.

- API 29, Android 10 Google APIs x86_64: `google/sdk_gphone_x86_64/generic_x86_64:10/QSR1.211112.011/13135432:userdebug/dev-keys`.
- API 36, Android 16 Google APIs x86_64: `google/sdk_gphone64_x86_64/emu64xa:16/BE2A.250530.026.F3/13894323:userdebug/dev-keys`.
- Both used read-only, headless emulators with SwiftShader; no account or physical-device performance claim. The temporary API 29 AVD was removed after qualification.
- Candidate application builds were version `0.2.0-alpha01`. Each API passed all 70 tests with no failures/errors/skips, then ten real force-stop/relaunch cycles and isolated real-ENOSPC qualification against the same debug/test APK hashes. Source hashes and acknowledged trim values stayed intact.
- API 29 qualification found assumptions in the fixtures: stale temporary permission was mistaken for a newly completed persistable grant, `.new` file obstruction assumed a newer `AtomicFile` implementation, and round launcher icons were not accepted. These were corrected without weakening persistence/failure assertions.
- It also found a real preview issue: at source EOF the player can report a stale position despite decoding the whole source. Preview now handles actual completion explicitly, exposes accessible state and stops polling; an additional source-end regression runs on both APIs. Mid-source bounds still use the existing position threshold. Approximate preview remains distinct from independently inspected exported samples.
- Reports are archived under `app/build/reports/qualification/api29/` and `api36/`: `current-regressions/` is reserved for the latest accepted full-suite XML/logs; `corpus.json` records strict offline corpus evidence; `av-sync.json` contains decoded measurements and installed APK hashes; `process-recovery/` and `storage-exhaustion/` contain APK hashes, results and host-driven output. Earlier baseline/subset reports may also remain there; do not treat mixed APK hashes as one qualification pass. Unit/lint reports retain their normal build paths. These are local working-tree results, not clean-commit or public-release approval.
- Missing/partial signing variables and an in-repository keystore path were rejected explicitly. SDK inspection confirmed candidate package/version and unsigned status, and its generated SHA-256 matched the APK. Actual external-key signing and certificate/update verification remain blocked.

### Earlier decoded reference measurements

Both APIs decoded all 18,000 video frames and 28,125 AAC buffers through EOS, with unchanged source hashes:

| Reference marker (seconds) | API 29 audio minus video (microseconds) | API 36 audio minus video (microseconds) |
|---|---|---|
| 2 | 42,728 | 42,728 |
| 300 | 42,729 | 42,729 |
| 598 | 42,728 | 42,728 |

These are absolute decoded offsets, including the fixture codec's priming; no offset was subtracted to make the test pass. The **42.729 ms** maximum is below the unchanged **50 ms** gate. The fixture is synthetic 64x64 Baseline H.264/30 fps with 48 kHz mono AAC-LC, not the full supported-media or physical-device envelope.
