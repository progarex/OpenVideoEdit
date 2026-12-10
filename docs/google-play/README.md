# Corto Studio — Google Play submission handoff

**DRAFT • researched 2026-12-02 • not authorization to publish.**

**Creative handoff verified (2026-12-07):** the current signed build
is **0.2.3/code6**, using the same upload key/package. It adds12 transitions,
15 video styles and6 color looks, fixes hidden Apply/pending choices, and
offers confirmed undoable source-handle preparation. Studio schema4 preserves
older draft defaults; older apps refuse newer drafts rather than discarding
styles. Grid/triptych repeat the selected clip; focus blur is fixed-region.
Updated listing text/release notes stay below Play limits. All12 native
transition cohorts, all15 effects, controls and focused save/upgrade checks
pass. The final signed app exports the combined grid/Circle-reveal graph,
independently decoded to348frames/11.6s at720p30 with audio within a frame.
Build/lint/signatures/bundle/identity/manifest/static64-bit16KB checks pass.
Use `app/build/outputs/play/0.2.3/` and
`app/build/outputs/play/corto-0.2.3-creative-release.zip`; exact identities and
separate debug/initial/final evidence cohorts are in the verification report.
Physical/performance/16KB-runtime and public-release gates remain open.
Do not upload a stale0.2.2 bundle expecting these features.

**Help release (2026-12-07):** the current upload candidate is
**0.2.2/code5**, signed with the same existing upload key, adding offline Help
and Rate us. Studio-only component/permission rules remain unchanged.
Use the0.2.2 handoff and its exact verification/checksums; historical
code3/code4 tables and ZIPs below are not the latest bundle.
No Play upload or public rollout was performed.

**Studio-only update (2026-12-03):** use the new signed **0.2.1/code4**
handoff, not code3, to remove the foreground-service declarations. Classic
navigation/components and FGS/notification permissions are removed; the
release build checks its merged manifest and discards Classic's Activity
and two service classes. Studio export remains in-process. Stored projects,
originals and grants remain untouched. See [current declarations](app-content.md#current-studio-only-release-021--version-code-4-2026-12-03).
Replace older pending bundles and review active/retained bundles in every
Play track: code3 still requests the old permissions. The historical code3
tables and evidence below are not declarations for code4.

**Privacy website update (2026-12-03):** the user authorized deployment, and
the public policy is now live at
**https://corto-studio-privacy.broken-spirals.workers.dev/**.
Use that address for the Play privacy-policy URL. The current policy uses
the verified public `progarex/OpenVideoEdit` contact tracker rather than
publishing an unconfirmed login email or legal identity. See
[deployment and verification](privacy-site/README.md).
This supersedes only the older draft-policy/no-hosted-URL statements below.
Listing support email, developer-identity consistency, in-app policy access,
audience/IARC and other owner gates remain open. No app or Play release was
uploaded as part of this website deployment.

This package prepares documents, not a production-ready app. No Play Console account, device, key, build, upload or deployment was accessed for this documentation work. Official Google pages below were opened on **2026-12-02**; recheck them and the actual Console before submission. Menu wording can vary by account or staged Console rollout.

## Frozen submission choices and boundaries

| Item | Selected handoff value / status |
|---|---|
| Store name | **Corto Studio**; app, not game; English (United States), `en-US` |
| Permanent application ID | **`org.libreframe.app`**, unchanged; do not rename the package for branding |
| First Play artifact version | **`0.2.0` / versionCode `3`**; release flag implemented and signed AAB/APK verified by the coordinator |
| Upload signing | **New external upload key** used for the signed artifacts; public certificate fingerprint recorded below; private material stays outside the repository |
| Distribution signing | Play App Signing, Google-generated app signing key(s), distinct from the upload key |
| Pricing/category | Free distribution; proposed **Video Players & Editors** category; owner confirms Console choices |
| Contacts / public privacy URL | **BLOCKED: none supplied.** No contact address or hosted URL has been invented |
| Rights | **BLOCKED: unconfirmed**, including branding, mascot redistribution and use inside exported videos |
| Release artifact evidence | Coordinator owns separate **`release-verification.json`** in this directory; coordinator-reported results are summarized below, not independently rerun by this documentation owner |

Files to use:

- `store-listing.en-US.txt`: copy only each field's content, not headings or editorial notes. Release notes include Console language tags.
- `privacy-policy.html`: standalone, public-hostable **draft**, not a live policy. Replace every blocking placeholder and approve it before publishing.
- `app-content.md`: suggested declarations, source observations and owner-only decisions.
- [signing-and-build.md](signing-and-build.md): **planned coordinator-owned** supported rebuild and external upload-key backup instructions; follow that handoff when supplied, not legacy alpha-packaging commands.
- Artwork/screenshot filenames below are an interface with the coordinator, **not an assertion that files are present, valid or cleared**.

Preserve the dirty working tree and installed project/grant identity. These documents do not authorize a new package, destructive uninstall, code change, signing or release.

## Source reconciliation: what is being submitted

The current launcher is **Studio projects home**; its overflow opens the separate **Classic editor**. Both are in the same application, so permissions, Data safety and review access cover **both**, not only the launcher.

Initial source inspection on 2026-12-02, with the coordinator's subsequent release-version correction noted explicitly:

- `app\src\main\AndroidManifest.xml`: `allowBackup="false"`; Classic export/gallery foreground services; notification permission; Studio home launcher; no declared `INTERNET` or broad media/storage permission. Network-state/wake permissions are explicitly removed.
- `studio\src\main\AndroidManifest.xml`: `RECORD_AUDIO` and optional microphone hardware; Studio editor/home activities.
- `app\build.gradle.kts`: application ID, minSdk **29**, targetSdk **36**, compileSdk **37**, and Media3 **1.12.0-rc01**. The coordinator subsequently implemented the release flag and verified signed **`0.2.0` / code `3`** AAB/APK artifacts. The initial legacy-version warning is resolved; artifact provenance remains coordinator-owned in `release-verification.json`.
- `studio\README.md`, `studio\...\StudioHost.kt` and `presentation\VoiceRecordingController.kt`: photo/document selection, microphone rationale/runtime consent, stopping recordings on background, explicit read-granted share chooser.
- `studio-data\...\MediaStoreOutputPublisher.kt`: Studio publishes completed video to `Movies/Corto/`.
- `app\...\ExportService.kt`, `GalleryDeliveryService.kt`: Classic `mediaProcessing`/`dataSync`, including subtitle-sidecar export and gallery delivery.
- `docs\privacy-and-licenses.md`: local projects/history/recovery, temporary Classic processing copies, recorded voice, local diagnostics, no app backend/analytics/ads/billing, unconfirmed asset rights.

Reconciled with `docs\feature-plans\README.md`, `design-review.md`, `f39-f75-platform.md`, `roadmap-progress.md`, `architecture.md`, `alpha-qualification.md`, `release-roadmap.md` and the dirty Git status. Older skills/roadmap tables describe a narrower Classic baseline; they do **not** override current Studio code, including its microphone permission.

**Still open:** Media3 RC use is an internal development assumption, not a production dependency approval. N5 physical-device/provider/storage/performance, external release/legal approval, Play signing enrollment and distribution/update-path qualification remain open. Local signed-artifact checks below are completed facts, not unresolved signing blockers; historical emulator/debug passes still do not transfer to them.

Studio supports project organization, manual multi-track editing, text/images/stickers, local audio/voice, adjustments, speed,12 source-handle transitions and15 video styles. Keep the listing's actual limitations:

- Android 10+; project cap 60 minutes is an editing limit, not a measured long-export guarantee.
- HDR/wide-colour inputs and Screen/Multiply export are unsupported.
- No-transition preview displays one video layer; video overlays have an export-only notice. Transition projects use a different multi-input path.
- Studio export runs in-process, **not** in a foreground service and not as a durable background job; killing the process interrupts it.
- Requested frame-rate chips do not yet disclose the source-dependent effective rate.
- Classic projects are separate and do not appear in the Studio library.
- No compulsory application watermark/end card is intended; branding in the UI is separate from explicitly added mascot stickers and marks already in source footage. Audit actual release outputs; do not claim every render path has been qualified.

## Current policy requirements and conditional rules

### AAB, signing and permanent identity [G1–G4]

New Google Play apps have required **Android App Bundles (`.aab`) since August 2021** and use Play App Signing. An installable/debug APK or historical alpha APK is not the first Play publishing artifact.

The **upload key** signs the AAB to authenticate uploads; keep its private keystore, passwords and recovery backups outside the repository. Google uses separate **app signing key(s)** to sign APKs installed from Play. Upload-key reset is not an app-signing-identity reset. The current signing help page describes automatic Google-generated **quantum-ready hybrid signing** for new apps, with a separate classical key for older Android versions; follow the actual enrollment screen rather than assuming there will be exactly one app-signing certificate. Archive public fingerprints for every applicable distribution certificate and the upload certificate separately.

Package names are unique and permanent. Verify that `org.libreframe.app` is available to this account and has not already been registered with a different signing lineage. A Play build will not update an existing debug/externally signed installation unless signing identity is compatible. **Do not uninstall an existing working installation to bypass this:** protect its drafts/recordings/grants and resolve the migration/testing plan first. Use an appropriately separate test environment when necessary.

For a supported rebuild, use the release flag and external signing configuration documented in the coordinator-owned [signing-and-build.md](signing-and-build.md) handoff (planned), rather than guessing flags or reusing the historical alpha command. Keep a recoverable, access-controlled backup of the **new upload keystore**, its alias and credentials outside the repository; transfer secrets through an appropriate separate channel, not these documents. Preserve the existing upload identity for later uploads unless following Play's explicit upload-key reset process. Backup/recovery custody still requires owner confirmation.

Do not silently enable optional bundle enhancements, AI translation, SDKs or services that change this app's offline/non-AI contract. Any Play-side modification requires reinspection of the actual delivered artifact and disclosures.

### Target API and 16 KB pages [G5–G7]

For this **phone/tablet** app, the current official rule is **target Android 16 / API 36 or higher** for new apps and updates from **2026-08-31**. The described extension to **2026-11-01** has already elapsed. API 35 is not an adequate new-app target on this research date. Source targetSdk 36 matches the stated floor; compileSdk 37 alone would not prove compliance. Verify the final AAB.

Do not treat “written in Kotlin” or AGP 9.0.1 as proof of **16 KB memory-page compatibility**. Transitive SDKs can contain native `.so` libraries. Inventory the final AAB and Play-generated APKs for **all ABIs**. For native libraries in the **64-bit 16 KB policy scope**, check both ELF LOAD-segment alignment (at least `2**14`) and ZIP packaging alignment for uncompressed libraries; current Android guidance also calls out RELRO layout. AGP 8.5.1+ and NDK r28+ supply defaults, not proof that third-party prebuilts are compliant. An actual `zipalign -c -P 16` result alone is not an ELF check. Pure Java/Kotlin **including every dependency** is the conditional no-native-code case.

**Date nuance:** Google's 2025 announcement says new apps/updates with native code targeting Android 15+ must support 16 KB from **2025-11-01**. The live Android guide checked today still requires compatibility for API 35+ on 64-bit devices, but now explicitly says incompatible **updates** cannot be released from **2027-02-01**. These are differently dated statements, not evidence that a *new* app is exempt until 2027. Require demonstrated compatibility and review this app's current Console warnings; record any account-specific extension, rather than inventing a blanket exemption. Coordinator-reported static artifact checks are recorded below; **16 KB runtime qualification has not been established**.

### Account, fees and testing [G8–G11]

- Account registrant must be **18+**; current registration is **US$25 one time**, not per app. Google may require government ID/payment verification. This is separate from any app price or in-app billing.
- Owner must choose personal or organization truthfully and complete identity, legal-address, contact-email/phone and public-developer-profile verification. Organization enrollment normally needs a matching **D-U-N-S number** and organization website/details; Google describes limited government/unsupported-region alternatives, not a general waiver. Trader/region-specific disclosures may also apply. No identity/address/region is assumed here.
- **Personal accounts created after 2023-11-13:** current help confirms a **closed test with at least 12 testers opted in continuously for the preceding 14 days**, still opted in when applying, then **Dashboard → Apply for production** with genuine feedback/engagement/readiness answers. This is conditional on account type/date, **not every account**. Older personal and organization accounts are not automatically subject to this specific gate.
- Internal testing does **not** substitute for that closed test; elapsed time does not guarantee production access. Google can request more testing.
- New personal-account device verification, where required, uses the account owner's Play Console mobile app and a **non-rooted physical Android 10+ phone**. This account check is not Corto's physical-device qualification.

### Store assets and text [G2, G12]

All paths below are relative to `docs\google-play`. Coordinator supplies exact brand-kit copies under `assets\logos\`; do not recreate or recolour supplied marks. No graphics were generated here.

| Handoff file | Current phone-listing rule / intended content |
|---|---|
| `assets\app-icon512.png` | Required **512×512**, **32-bit PNG with alpha**, maximum **1024 KB**; follow Play icon specification. This is a listing icon, not the Android adaptive launcher asset |
| `assets\feature-graphic1024x500.png` | Required **1024×500**, JPEG or **24-bit PNG without alpha** |
| `assets\screenshots\01-projects.png` | Actual current Studio projects home |
| `assets\screenshots\02-timeline.png` | Actual timeline/trim/split experience |
| `assets\screenshots\03-text-audio.png` | Actual manual text/audio controls; do not stage nonexistent automation |
| `assets\screenshots\04-transitions.png` | Actual join panel with supported transition, duration and source-handle limits |

Phone screenshots: **2–8**, JPEG or 24-bit PNG **without alpha**, up to **8 MB each**, each side **320–3840 px**, longer side at most **2.3×** shorter side. The general minimum is **two**; it is not “four required for basic publication.” Google **highly recommends at least four** app screenshots at **1080×1920 portrait (9:16)** or **1920×1080 landscape (16:9)** for recommendation formats; those formats make the four-image guidance an eligibility condition. Our planned four are **1080×1920**.

Use actual app captures and cleared sample media; don't stretch screenshots, hide material errors or imply unsupported features. Verify dimensions/colour mode/size and personal-data redaction. Avoid ranking, price/free badges, third-party logos, misleading awards or unsupported export claims. Supply accurate alt text (Google recommends ≤140 characters). Larger-screen/foldable/TV/Wear/XR distribution has separate asset requirements; do not opt into an unqualified form factor merely to reuse these phone assets. A preview video is optional for this phone listing, distinct from required FGS declaration evidence videos.

Name ≤**30**, short description ≤**80**, full description ≤**4000** characters. Localized release notes ≤**500 Unicode characters per language**. Copy is intentionally free of universal export, 4K capability and competitor-comparison claims.

## Operator workflow — perform only after blockers are owned

These are manual instructions, **not actions taken**. Stop on any unowned declaration or mismatch; do not submit placeholder contacts/policies.

1. **Account owner:** sign in to [Play Console](https://play.google.com/console), finish account verification/tasks under **Home / Manage account → Account details**, accept the distribution agreement and pay registration if needed. Resolve public identity/trader disclosures and conditional device verification. [G8–G11]
2. **All apps → Create app:** name **Corto Studio**; package **`org.libreframe.app`** if requested; language **English (United States)**; **App**; **Free**; provide the real required support email; review policy/export-law declarations and Play App Signing terms; **Create app**. If the Console derives the package from the first AAB instead, verify it before accepting. A selected free app is not a claim that rights are cleared. [G2]
3. **Dashboard → Set up your app:** follow remaining setup tasks. Under **Grow users → Store presence → Store settings**, choose category/contact details; under **Store listings → Main store listing** (some accounts show Main store listing directly), paste the three fields and upload validated graphics/phone screenshots in order. **Save**. Choose only owner-approved countries/regions and supported form factors. [G2, G12]
4. **Monitor and improve → Policy and programs → App content** (some Console labels shorten this to **App content**): open **Privacy policy → Start declaration/Manage**, enter the actual public URL and save. Complete **Ads**, **App access / Sign-in details**, **Content ratings**, **Target audience and content**, **Data safety** and **Foreground service permissions**, using `app-content.md`. Review every additional **Needs attention** card triggered by the actual bundle; do not invent declarations in advance. Save each. [G13–G18]
5. **Signing owner / coordinator:** use the already built and verified **`0.2.0` / code `3`** upload-signed AAB identified by `release-verification.json`; do not rebuild merely because the earlier version warning existed. If a rebuild is necessary, follow [signing-and-build.md](signing-and-build.md) (planned coordinator handoff), rebind artifact hashes/source provenance and rerun affected artifact checks. Confirm remaining Play enrollment/distribution/update implications. Keep private key material/passwords out of documents, source control, screenshots and Console notes.
6. **Test and release → Testing → Internal testing → Create new release:** configure Play App Signing when prompted, upload the **verified AAB**, inspect errors and app identity/version/target/permissions, name release `0.2.0 (3)`, paste the `<en-US>` notes. **Save as draft → Next / Preview and confirm**. Signing details are now under **Protected with Play → Play Store protection → Manage Play app signing**; older navigation may call this **App integrity → App signing**. Confirm upload and distribution certificates separately. **Stop before rollout until owner approves this test distribution.** [G3, G4]
7. Once approved, configure **Internal testing → Testers** (email list or Google Group), save and share its opt-in link privately; inspect Play-delivered installs and reports rather than equating upload success with correct output. Account-specific review can delay availability. No timelines or checks are claimed here.
8. For the conditional new-personal gate: **Testing → Closed testing → Create track / Manage track → Testers**, add real participants, configure countries if requested, create/reuse the verified release, review and submit/start the **closed** rollout when authorized. Preserve genuine feedback and continuous opt-in evidence for 12 testers/14 days. Then **Dashboard → Apply for production**; answer actual testing questions and wait for the access decision. [G10]
9. **Only after engineering, legal and owner gates close**, go to **Test and release → Production → Create new release** (or promote the tested AAB through **Add from library**), verify the exact version, release notes, countries and declaration changes; **Save as draft → Next / Preview and confirm**. Resolve blocking errors; explicitly review warnings. [G4]
10. **Publishing overview → Changes ready to send for review → Send for review** only with release-owner authorization. Review outcome is not guaranteed. **Publish / Start rollout to production** is a separate consequential action where offered; for a **first** production release there is no staged rollout percentage, so don't assume a 1% safety net. Managed publishing controls apply only where Console offers them; do not assume they can hold a first launch. Recheck the confirmation screen before any action that can go live. [G4]

## Completed artifact checks — coordinator-owned evidence

The coordinator reported the following **2026-12-02** results for the current signed **`0.2.0` / code `3` AAB/APK**. They were not independently rerun by this documentation owner. Exact artifact paths/hashes, commands, logs and source provenance belong in **`release-verification.json`**; these facts are not remaining blockers:

- Signed release AAB and APK built; lint completed with **0 errors / 141 warnings**. Warnings have not been relabelled as resolved.
- APK signature verified: **v2**, **RSA 3072-bit**.
- AAB validated using **bundletool 1.18.3**; signature verified; bundle configuration reports **`PAGE_ALIGNMENT_16K`**.
- All **four 64-bit native libraries** have **16 KB ELF LOAD alignment**. Two Media3 **32-bit** libraries (armeabi-v7a and x86) have **4 KB LOAD alignment**; they are outside the stated **64-bit 16 KB policy scope**, not a failed in-scope alignment result.
- Release install and cold launch passed on an **isolated read-only API 36** environment.
- New **upload certificate SHA-256**: `a8d031719f3ee462c3bce45cdfd4332377040b6410f6573e163e1d87f5fd582a`. This identifies the upload certificate, **not** a Google Play distribution/app-signing certificate.

These are static packaging/signature checks plus one isolated install/launch check, **not complete native 16 KB runtime qualification**, Play-generated APK verification, production readiness, physical/provider/performance qualification or confirmed Play distribution/update compatibility. No contacts or rights were confirmed.

## Remaining blocking owner checklist — all unchecked

- [ ] **Developer/account owner:** legal/developer identity, account type/date, contacts, fee/verification status, trader/territory declarations; actual Console access and package availability.
- [ ] **Support/privacy owner:** working public support and privacy contact, approved effective date, support-message handling/retention, intended audience statement, publicly hosted final HTML policy at a real HTTPS URL. Test logged-out worldwide access, valid TLS, non-PDF/non-download/non-editable response, no geographic/login restriction. Review host logging/trackers separately.
- [ ] **Android owner:** make the same policy/link accessible **inside the app**. A public file/Console URL alone is insufficient; no final in-app policy surface was verified here. Keep bundled text available offline if using that route.
- [ ] **Product/legal owner:** target ages (not guessed 13+ or 18+), manual IARC answers/assigned ratings, approved countries and pricing; review mascot child appeal and selected audience.
- [ ] **Rights owner:** app/name/trademark, logo/mascot/brand kit, fonts/notices/dependencies, codec/distribution obligations and **bundled sticker export/redistribution rights**. User-supplied assets are not automatic clearance. Clear screenshot media/audio/people as well.
- [ ] **Release/signing owner:** confirm external upload-key backup/recovery custody and finish the [signing-and-build.md](signing-and-build.md) handoff; complete Play signing enrollment/distribution-certificate and Play-delivered update-path checks when authorized. Preserve the coordinator's completed artifact results in `release-verification.json`; do **not** repeat signed version/signature/static 64-bit alignment checks as unresolved blockers or imply complete 16 KB runtime qualification.
- [ ] **Engineering owner:** explicit production dependency decision for Media3 **1.12.0-rc01**; current Studio/Classic correctness, N5 physical/provider/storage/performance and release/update evidence remain open, not inherited from earlier APKs. Resolve material listing limitations before changing copy.
- [ ] **Policy owner:** sign off Data safety across Studio **and Classic** and all shipped SDKs; no-ads/no-login/no-backend assertions; microphone rationale/denial; `dataSync` and `mediaProcessing` explanations and real reviewer-accessible demonstration URLs for both service features. Do not select microphone FGS merely because `RECORD_AUDIO` exists.
- [ ] **Store owner:** coordinator's asset files and exact-brand copies exist and pass image rules, actual screenshot provenance, no private/uncleared content, final copy matches delivered build.
- [ ] **Account/test owner:** determine whether 12-testers/14-days and device verification apply; complete genuine closed testing and receive production access if required.
- [ ] **Release owner:** explicitly approve review submission and production launch after all blockers. **These documents authorize no further signing, upload, publishing or deployment; the coordinator's completed local signing checks are reported separately above.** No Play upload/publication is reported. CI remains deferred.

## Official source register

All links below were opened and their relevant text verified **2026-12-02**. This is an access/research date, not an invented publication/update date. Follow live Google text and actual account-specific notices when they change.

| ID | Official source | Verified subject |
|---|---|---|
| G1 | [Android App Bundles](https://developer.android.com/guide/app-bundle) | New-app AAB requirement since August 2021 |
| G2 | [Create and set up your app](https://support.google.com/googleplay/android-developer/answer/9859152?hl=en) | Create-app steps, permanent package, text limits, listing/settings |
| G3 | [Use Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756?hl=en) | Upload vs distribution keys, current hybrid defaults, certificate/reset/navigation |
| G4 | [Prepare and roll out a release](https://support.google.com/googleplay/android-developer/answer/9859348?hl=en) | Track/release clicks, release-note limit, review, first-release rollout limits |
| G5 | [Target API level requirements](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en) | API 36 new-app/update floor from 2026-08-31, expired 2026-11-01 extension |
| G6 | [Support 16 KB page sizes](https://developer.android.com/guide/practices/page-sizes) | Current compatibility/update-enforcement wording; native detection, ELF/ZIP/RELRO checks |
| G7 | [Transition to 16 KB with Android Studio](https://android-developers.googleblog.com/2025/07/transition-to-16-kb-page-sizes-android-apps-games-android-studio.html) | Historical 2025 new-app/update deadline; not substituted for current guide |
| G8 | [Get started with Play Console](https://support.google.com/googleplay/android-developer/answer/6112435?hl=en) | US$25 once, age 18+, account/identity/device verification |
| G9 | [Required account information](https://support.google.com/googleplay/android-developer/answer/13628312?hl=en) | Personal vs organization, contacts, public identity, D-U-N-S/trader specifics |
| G10 | [Testing for new personal accounts](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en) | Created after 2023-11-13; 12 continuous opt-ins/14 days; apply for access |
| G11 | [Device verification requirements](https://support.google.com/googleplay/android-developer/answer/14316361?hl=en) | Conditional owner/device task and non-rooted physical Android 10+ device |
| G12 | [Preview assets](https://support.google.com/googleplay/android-developer/answer/9866151?hl=en) | Icon/feature/screenshot rules; two minimum vs four recommendation formats |
| G13 | [Prepare your app for review](https://support.google.com/googleplay/android-developer/answer/9859455?hl=en) | App content, ads/access, public privacy URL and in-app policy |
| G14 | [User Data policy](https://support.google.com/googleplay/android-developer/answer/10144311?hl=en) | Sensitive microphone/media, consent, privacy contact/retention, non-PDF public URL |
| G15 | [Data safety form](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en) | Local processing vs collection; sharing exceptions; internal-only exemption |
| G16 | [Restricted permissions/minimum-scope alternatives](https://support.google.com/googleplay/android-developer/answer/16935362?hl=en) | Photo/video policy; pickers; broad access only when necessary |
| G17 | [FGS declarations](https://support.google.com/googleplay/android-developer/answer/13392821?hl=en) | Per-type purpose, impact, use case and demonstration video |
| G18 | [Content rating questionnaire](https://support.google.com/googleplay/android-developer/answer/9859655?hl=en) | Manual IARC process; do not fabricate ratings |
| G19 | [Target audience and content](https://support.google.com/googleplay/android-developer/answer/9867159?hl=en) | Owner age selection and conditional Families obligations |
| G20 | [Android Auto Backup](https://developer.android.com/identity/data/autobackup) | `allowBackup=false`; OEM device-to-device caveat on Android 12+ |
| G21 | [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) | Local import/export `dataSync`; typed media/microphone requirements |
