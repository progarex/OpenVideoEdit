# Corto

Corto is the chosen commercial name for this original, free, local-first Android video editor (repository: OpenVideoEdit). It replaces the provisional LibreFrame display name. Trademark/distribution clearance is still a release gate. This repository is an early editor with M1 reliability work in progress, not a feature-complete editor or a claim of parity with another product.

## Current build

**Latest signed handoff (0.2.2/code5, 2026-12-07):** includes the projects-home
Help and Rate us buttons. Help contains10 offline guides and18 FAQs;
Rate us explicitly opens the app's Play listing. The existing upload key
and Studio-only/no-FGS permission boundary are unchanged. See
[signing instructions](docs/google-play/signing-and-build.md).
This is a locally verified signed candidate, not a published Play release.

**Current Studio-only package (0.2.1/code4, 2026-12-03):** the launcher and
editor are Corto Studio only. Classic navigation, its registered Activity,
both foreground services, all foreground-service permissions and notification
permission are removed. Release shrinking checks that the old Activity and
service classes are not shipped. Existing Studio/Classic private data,
originals and URI grants are preserved; Classic drafts are not converted
or exposed in Studio. Keep Studio open during export. The Classic baseline
descriptions below are historical, not features of this Studio-only release.

The Android app provides a project list, video import through Android's document picker, a platform video preview, saved trim ranges, and MP4 sample-copy export. Project metadata is stored privately on-device; source media is not copied or uploaded.

Valid trim changes are now saved automatically before acknowledgement. Invalid fields stay editable, and the last valid trim is kept. The editor restores its project and picker state after recreation. Version-1 drafts remain readable, with a migration copy preserved before the first version-2 save; unreadable/newer-schema projects are shown with retry and original-file-copy recovery options instead of being silently hidden.

Read-grant and video-metadata checks run off the UI thread. Missing/revoked/changed sources leave the draft editable and offer in-project relinking; the replacement source and reconciled trim must be confirmed before saving. Project deletion removes private metadata and migration copies, never the original video. Shared or uncertain read grants are retained.

Export now reviews requested versus effective microsecond bounds before destination selection, with an approximate effective-range playback preview. Approved jobs have immutable project snapshots, encoded-content fingerprints, durable state and destination history. A foreground service owns sample copying across rotation/backgrounding; overlapping jobs and reused destinations are rejected. Only a foreground user action can start a job. Killed jobs recover as interrupted and require a fresh destination, never automatic resume.

The exporter deliberately accepts only progressive SDR H.264 **Baseline**, constant-frame-rate video up to 1080p/30 fps, with optional AAC-LC mono/stereo. It copies complete IDR-delimited GOPs from a preceding sync sample through the next sync boundary or validated end of source, using a common video/audio timestamp origin. Main/High profiles, B-frame/reordered timing, unsupported tracks, HDR, encrypted/partial samples and other unsupported inputs fail explicitly rather than being silently transcoded. It cannot mix tracks or render text/effects. A fresh, empty, seekable read/write document is required. Cleanup is checked; refusal or unverifiable deletion reports the exact output URI instead of claiming success.

Export notifications can be enabled on Android 13+. Denial does not prevent the foreground task: Android still lists it in the system task manager, and reopening the app exposes status/cancellation. These controls are reliability work, not broad media/device support or frame-accurate re-encoding.

See [the feature matrix](docs/feature-matrix.md) for all F01–F75 statuses, [architecture and validation](docs/architecture.md), and [privacy and licensing](docs/privacy-and-licenses.md).

The [release roadmap](docs/release-roadmap.md) proposes `0.2.0` as a reliable offline trimming alpha, followed by timeline editing, manual creative tools, layers/subtitles, and beta hardening. AI features are excluded from every planned phase; these are planned deliverables, not implemented capabilities.

See [roadmap completion](docs/roadmap-progress.md) for a short account of delivered work and the next phase. The current deliverable is a **local engineering package**, not public-release approval: M1's build foundation, draft protection, media recovery, trustworthy export and Corto design are implemented, with N5 qualification and unsigned packaging. Signing, physical-device qualification and external release gates remain open. The alpha is not complete.

## Corto Studio (engineering preview, main entry)

A single-screen editor built with Jetpack Compose and Media3 lives in the `:studio`, `:studio-domain`, `:studio-data` and `:studio-media` modules. **It is now what the app opens into:** the launcher shows the dark Studio projects home (New project, then a grid of project cards with cover, length, last-edited time, and Open/Rename/Duplicate/Delete), and each project opens in the Studio editor. Studio adds a multi-track timeline with trim and split, overlay/picture-in-picture, text, multi-track audio (including an explicit *Record voice* action), colour and speed adjustments, a 60-minute project cap, autosave and an MP4 export of the full layer stack.

The Classic implementation described above is retained as historical source
and evidence, not an installed editor in0.2.1. Its existing project data is
left untouched on upgrade and is not included in the Studio projects list.

Studio has been verified only on one API 36 emulator, previews a single video layer (overlays appear in the export), and adds the `RECORD_AUDIO` permission, requested only after an in-app rationale. The merged manifest (including the new launcher activity) therefore differs from the build behind the 2026-10-30 evidence below, and that evidence is not transferred to builds that include Studio. See the [Studio README](studio/README.md) for the architecture, Media3 limits, verification status and known limitations.

## Corto design

The app applies the supplied [Corto Android design kit](assets/README.md): fixed coral/sun/ink/cream Material 3 light/dark themes, Nunito headings, Nunito Sans body/controls, adaptive/themed launcher icons, ink splash, context-appropriate logos/mascots and a branded export notification. About Corto includes both complete offline SIL font licenses. Project cards, dialogs and outlined trim fields preserve the existing edit/recovery/export behavior. The [design plan](docs/corto-design-plan.md) is inserted before N5 in the roadmap.

The application ID remains `org.libreframe.app` intentionally, preserving installed drafts, permissions and foreground jobs. No uninstall, package/data migration, Compose rewrite, account or font download is required. Supplied sticker artwork is not a new in-video editing feature.

## Build

Toolchain: JDK 17, Gradle 9.8.1 (included wrapper), Android SDK Platforms 36 and 37, Build Tools 36.0.0, and Android Gradle Plugin 9.0.1. Studio transitions require compile SDK 37 through Media3 1.12.0-rc01; target/min SDK are unchanged. AGP's newer-compile-SDK recommendation remains visible rather than suppressed. See the [transition development boundary](docs/architecture.md#studio-source-handle-transitions-2026-12-01). The repository uses AGP's built-in Kotlin support. Google Maven, Maven Central, and the Gradle distribution service must be reachable for initial dependency resolution.

Windows PowerShell:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon --console=plain
```

On Linux/macOS, use `./gradlew` with the same arguments. The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

The Android verification workflow runs these three checks on pushes, pull requests, and manual dispatch. It validates the wrapper JAR, installs the pinned SDK packages, and preserves commit-linked logs, reports, the debug APK, and its SHA-256 checksum. The wrapper also checks the Gradle distribution checksum. A debug APK is not a signed alpha release.

Latest accepted verification on 2026-10-30 passed **20 unit tests and all 77 device tests on each of API 29 and API 36**, with zero failures/errors/skips, plus **ten real process-death recovery cycles per API**, ten-minute decoded A/V (maximum **42.729 ms**) and guarded 4 MiB real ENOSPC on matching application/test APKs. Debug/release lint each reported **zero errors / 53 warnings**. Six generated full-resolution/portrait/rotation/AAC/short-clip cases passed strict offline export checks on both APIs. The seventh single-frame fixture exported on API 36; API 29 correctly rejected its own muxer-generated missing-duration fixture without changing source/drafts/output. This does not establish general API 29 single-frame support or rejection. These provider/store/planner/exporter checks partially close media coverage, not complete UI/service or physical/provider qualification. Both evidence archives and the **unsigned local engineering package** passed verification, including checksums, identity, all **125 source inputs**, bundled documentation and notices. Separate-context engineering review is complete, not external release approval. See [qualification details](docs/alpha-qualification.md) for evidence and limits. With a connected emulator/device, run `.\gradlew.bat :app:connectedDebugAndroidTest`. Physical workflows, broader media/provider/global-storage and performance checks, signing, clean commit-linked release evidence and external clearance remain open. Hosted CI is deferred.

For the explicit `0.2.0-alpha01` candidate, use `.\gradlew.bat :app:packageAlpha -PcortoAlpha=true`. Without externally supplied signing credentials, it produces a clearly labelled **unsigned, not installable** release APK with checksums, notices, release notes and source/Git provenance. Development builds remain `0.1.0` unless that flag is supplied. See [alpha qualification and signing](docs/alpha-qualification.md) and [candidate release notes](docs/alpha-release-notes.md). Runtime dependency notices are generated from resolved Maven metadata and bundled offline; no application network access is added.

The separately user-requested **0.2.2/code5 Google Play handoff** uses
`-PcortoPlayRelease=true` and requires an external upload key (never a debug
fallback). It produces a signed AAB and direct-install APK, plus a submission
kit with real release screenshots and supplied brand assets. See the
[publishing guide](docs/google-play/README.md) and
[key custody/rebuild instructions](docs/google-play/signing-and-build.md).
This is testing-first packaging, not public-release qualification or an
automatic Play upload. Contact/privacy hosting, rights and policy/engineering
owner gates remain explicit.

The app's minimum SDK is API 29; target SDK 36 is provisional and must be checked against Play release policy before publication. No reference-device or performance acceptance result has been measured yet.

## Free access and network

The app has no account, billing, ads, analytics, paid assets, model downloads, or network permission. Editing and the implemented export path are local. Unsupported tools are not represented as available actions.

## License

Original application code is licensed under Apache-2.0; see [LICENSE](LICENSE) and [the asset/dependency manifest](docs/privacy-and-licenses.md). Codec patent and distribution obligations require separate release review.
