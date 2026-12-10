# App content and permission declarations

**DRAFT • source/policy review 2026-12-02 • not submitted.**

**0.2.2/code5 (2026-12-07):** adds an offline Help reader and an explicit
Rate us link to the external Play Store/browser. It does not add Internet,
FGS/notification permissions, services, accounts or an in-app review SDK.
The Studio-only declarations below still apply; validate the final code5
bundle and select it in Play rather than relying on historical code4 hashes.

## Current Studio-only release: 0.2.1 / version code 4 (2026-12-03)

The user explicitly removed Classic rather than supplying service evidence.
Current production navigation offers Studio only. Classic Activity/service
registrations and `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`,
`FOREGROUND_SERVICE_MEDIA_PROCESSING`, and `POST_NOTIFICATIONS` are removed.
The release build guards the merged manifest and checks that R8 discards the
old Activity and both service classes. Final artifact verification is recorded
with the0.2.1 handoff; source changes alone are not a Play declaration pass.

For the verified Studio-only bundle: the app uses **no foreground services**;
do not submit Classic evidence videos as if those features still exist.
Studio export remains in-process, with no background-completion guarantee.
Optional `RECORD_AUDIO` remains for explicit foreground voice recording.
No microphone foreground service is added. Existing private data and grants
are preserved, not converted or deleted.

**Play Console:** upload/select code4, remove or replace code3 from the pending
release, and review all active test/production tracks and retained artifacts.
An older bundle that still requests these permissions can keep the declaration
requirement visible. Check App Bundle Explorer's permission list and the
actual App content form before clearing declarations. No Console change or
rollout has been performed here.

The remaining sections below document **the historical0.2.0/code3 package**.
Its Classic/FGS answers must not be copied as current0.2.1 declarations.
Privacy, data-safety, audience/IARC and support-contact requirements still apply.

**2026-12-03 update:** privacy policy hosting is now complete at
https://corto-studio-privacy.broken-spirals.workers.dev/ with a public project
contact mechanism and no draft placeholders. Details:
[privacy deployment](privacy-site/README.md). References below to absent
hosting/draft HTML are historical. The Play support email, owner identity/
audience declarations and in-app policy access remain outstanding; hosting
does not complete those declarations or update the signed Android app.

Use **Monitor and improve → Policy and programs → App content → Start declaration / Manage → Save** for the relevant card. Some accounts use **Sign-in details** instead of **App access**, or a shorter **App content** path. Complete all actual **Needs attention** cards. Official sources G1–G21 are linked and dated in [README.md](README.md#official-source-register).

**Observed** means source/document inspection, not proof of the final release artifact or all runtime behaviour. **Suggested** is a draft Console answer conditional on the release audit. **Owner required** is not answered. The form covers the entire package **`org.libreframe.app`**, including both Studio and the reachable Classic editor and every shipped SDK.

## 1. Core app declarations

| Console subject | Observed | Suggested answer / owner action |
|---|---|---|
| Privacy policy | A repository privacy/license document exists; the accompanying standalone HTML remains a draft. No real contact/public URL was supplied and no final in-app policy surface was verified | **BLOCKED.** Finalize identity/contact/audience/support handling, approve, host and supply real URL; add accessible policy text/link in app |
| Ads | No ads/account/billing path in the reviewed source and dependency declarations; mascot graphics are editor assets, not an ad SDK | **No, my app does not contain ads**, after final SDK/UI review confirms no ad or sponsored-content placement |
| App access / Sign-in details | No authentication, membership, subscription, one-time password, geographic or account gate in the app | **All functionality is available without special access** (or equivalent no-restriction selection). Do not invent reviewer credentials. OS microphone/file consent is not a login |
| Account creation | None | **No account creation**. Account-deletion URL requirement for in-app accounts is not applicable; local deletion/privacy disclosures still apply |
| App pricing / in-app purchases | No billing SDK, subscription or purchase unlock observed | Free distribution; **no in-app purchases**. Owner confirms. The developer's US$25 registration fee is not an app purchase |
| Category | Manual local video editor | Proposed **Video Players & Editors**, app not game; owner confirms available category/tags |
| Target audience and content | Product age policy unknown. Mascot/stickers do not establish or exclude child targeting | **OWNER REQUIRED. Do not preselect any ages**, including 13+ or 18+, just to avoid Families requirements |
| Content ratings | No IARC questionnaire has been completed here | **OWNER REQUIRED: manually complete questionnaire**, review calculated regional ratings and submit; do not fabricate Everyone/PEGI 3 or another rating |
| Rights | Brand kit/user-supplied mascot and in-video sticker rights are unconfirmed | **BLOCKED:** clear redistribution, export use and store promotional use; confirm name/trademark, media/fonts/dependencies/codec obligations |

Other cards (for example advertising ID, news, government, health, finance or special permissions) depend on the actual Console and final bundle. A local video editor is not evidence that every legal declaration can be automatically marked “No.” If asked about Android Advertising ID, none is used/requested in the reviewed app; confirm the final merged artifact has no `AD_ID` and no advertising SDK before selecting No. Do not claim independent security certification or payment accreditation.

### Reviewer access notes — suggested factual text

> No account, password or paid access is required. Launch opens Studio projects. Choose New project and select a locally available video using Android's picker. Add Media opens further video selection; Text and Audio contain manual tools. Audio → Record voice asks for optional microphone permission after an explanation; denial leaves other editing available. Transitions require two adjacent main-track clips playing at normal speed, with spare trimmed footage at the join. The projects screen overflow opens Classic editor, which has a separate project store and export workflow. The reviewer supplies authorized local media; cloud file providers can need connectivity independently of Corto.

Review instructions must describe the shipped controls, not promise test media, demo accounts or bundled stock footage. Do not expose private media in evidence.

## 2. Data safety: precise draft answers

### Definitions first [G14–G15]

- Play defines **collection** as transmitting user data from the app **off the user's device**, including via SDKs. Local-only access/processing does **not** need to be disclosed as collection.
- **Sharing** can include an on-device transfer to another app, even without `INTERNET`. There is an exception for a **specific user-initiated transfer the user reasonably expects**, such as explicitly sharing the finished video. Do not interpret “no Internet permission” as proof that no transfer is possible.
- Cloud document/photo providers and recipients are separate actors. The proposed no-sharing answer assumes those paths are specific user-directed actions, not hidden transfers, and that no SDK independently transfers data.
- Data safety does not replace the privacy policy: disclose local microphone/media/text processing, drafts, diagnostics and retention there even if not reportable as collection.
- Closed/open/production tracks require the form, **even when nothing is collected**. An app exclusively active on **internal testing** is exempt from the Data safety section; this does not establish a general policy or privacy exemption and is not an excuse to leave the submission draft inaccurate.

### Proposed form path

| Prompt/topic | Suggested answer | Evidence/condition |
|---|---|---|
| “Does your app collect or share any of the required user data types?” | **No**, conditional on final release/SDK review | No app backend/telemetry/uploads observed; locally processed media/voice/text are out of scope for collection; explicit chooser sharing relies on the user-initiated exception |
| Photos, videos, audio files / voice or sound recordings | **Not collected / not shared** under those definitions and the exception above | Accessed and processed locally; content can be included in user-chosen output/shared files. Do not mark “not accessed” |
| Files/documents, other user-generated content | **Not collected / not shared**, same condition | Local project names, text, URI references, subtitle sidecars and output files exist |
| Crash logs, diagnostics, app interactions | **Not collected / not shared**, provided no release SDK uploads them | Bounded local error/recovery logs are not an app-operated remote analytics/crash service |
| Personal info, location, identifiers, payment/health/contacts categories | No corresponding collection observed | Do not infer identity/location analysis from people or scenes in imported footage; no detection or profiling is implemented |
| Account creation methods | **The app does not allow users to create an account** (if shown) | No sign-in UI/backend; Android's own Google account/provider login is not a Corto account |
| Encryption in transit | Follow the **No collection** branch; **not applicable** if the question is not shown | Do not assert HTTPS/end-to-end encryption for nonexistent app server traffic or for independent provider/recipient traffic |
| Deletion requests / account deletion | No app account; describe local project/delete/Android clear-storage controls if requested | Do not provide a fictional account-deletion URL or claim a developer can remotely delete local drafts |
| Independent security review / Families badge | **Do not claim** | No authorized independent certification or completed Families assessment was supplied |

Do not force answers to hidden/skipped prompts or choose a positive security badge to make the form look complete. Record the actual Console branch and final answers. If the delivered app has any undisclosed transfer, revise the top-level answer and describe each data type, recipient, purpose, optionality, retention, transit security and deletion honestly. Do not add analytics/billing or broad access simply to match a form.

**Owner sign-off required:** all active versions/tracks and all SDKs reviewed; provider/share exception applicable; app and privacy policy consistent; external support email/hosting practices separately understood. A user voluntarily emailing support may disclose information outside the app; do not promise the developer never receives any personal data in any context.

### Backup caveat

Observed app manifest: **`android:allowBackup="false"`**, no app backup service or explicit extraction-rule configuration observed. This opts out of Android cloud app-data Auto Backup. Google's current guidance says some Android 12+ manufacturers may still support **device-to-device transfer** despite that flag. Original files/gallery outputs may be backed up by other apps. Do not label this “no data anywhere,” “all backups disabled” or independently certified offline isolation. No device/OEM backup behaviour was tested here. [G20]

## 3. Permissions and system access

| Permission/access | Source observation | Declaration guidance |
|---|---|---|
| `RECORD_AUDIO` | Declared by Studio; optional microphone hardware. `StudioHost` presents rationale before requesting access; `VoiceRecordingController` starts after the explicit action/permission and stops on host background | Explain **local, user-initiated Record voice**. Denial must leave normal editing/audio import. Do not describe speech recognition, biometric voiceprints, always-on listening or background recording |
| `POST_NOTIFICATIONS` | Base app declaration for Classic service status; Classic docs describe an explicit notification action rather than an export gate | Explain export/gallery status and cancellation on supported Android versions. Do not claim permission is needed for Studio file import or recording |
| `FOREGROUND_SERVICE` | Base app declaration | Classic export/gallery services only; complete typed declarations below even though Studio exports lack FGS |
| `FOREGROUND_SERVICE_DATA_SYNC` | Base app; `ExportService` and `GalleryDeliveryService` | Local work, not app cloud sync; conditional API/mode use below |
| `FOREGROUND_SERVICE_MEDIA_PROCESSING` | Base app; Classic `ExportService` | User-approved local media export/processing on API 35+; declare actual feature/use case |
| Photo Picker / document URI grants | Studio uses `PickMultipleVisualMedia` (up to 20 videos), `PickVisualMedia` and `OpenDocument`; Classic uses SAF document selection. Grants are per selected item | No broad photo/video library permission; system picker availability/fallback depends on OS. Persisted read grants are local access, not all-library access |
| Gallery output | Studio inserts owned MediaStore output on API 29+; Classic gallery path also remains | Does not justify adding broad read/write storage permissions; saving an app-owned new item is not whole-library scanning |
| `INTERNET`, camera, contacts, location, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, broad storage / all-files access | None declared in the inspected source manifests. `ACCESS_NETWORK_STATE` and `WAKE_LOCK` are explicit removal directives, not production permissions requested here | Final merged release/AAB must confirm. Do not claim photo/media broad-access approval, camera capture or background microphone FGS |

The coordinator must compare the **final merged release manifest**, dependency contributions and permission list in Play after upload. Generated signature-only AndroidX receiver permissions are not evidence of networking; inventory the actual artifact rather than claiming the handwritten manifests are exhaustive.

### Photo/video policy [G16]

Current official guidance permits `READ_MEDIA_IMAGES`/`READ_MEDIA_VIDEO` only when minimum-scope system pickers are **insufficient for core functionality**; policy compliance was mandatory by **2025-05-28**. Being called a video editor or having a custom picker is **not automatic approval** for broad access. Corto's current picker model needs no such exemption.

Suggested response if Console asks: **The app uses Android system pickers to access only media selected by the user; it does not request broad photo/video permissions.** If the uploaded AAB unexpectedly triggers a restricted-permissions declaration, investigate the actual merged permissions and resolve the mismatch. Do not invent a broad-access use case, add all-files access or silently broaden storage permissions. No photo-picker/native-provider runtime qualification is supplied by these docs.

## 4. Foreground services — both editors matter [G17, G21]

**Do not answer “no foreground services” because Studio export is in-process.** Classic is reachable through Studio home and ships the following non-exported services:

| Component / runtime branch | Manifest / runtime type | Proposed purpose / use-case selection |
|---|---|---|
| Classic `ExportService`, non-sidecar video on API 35+ | Manifest `dataSync\|mediaProcessing`; starts as **`mediaProcessing`** | User-started media processing/export (choose Console media processing/transcoding use case, or describe the actual local export mode if its label differs) |
| Classic `ExportService`, API 29–34 video export | Starts as **`dataSync`** | Local import/export or local file processing; not upload/download |
| Classic `ExportService`, **subtitle sidecar** mode, including API 35+ | Starts as **`dataSync`** | Explicit local subtitle-file export. Do not state every API 35+ export uses mediaProcessing |
| Classic `GalleryDeliveryService`, all supported APIs | Manifest and start **`dataSync`** | User-started copy of completed output into gallery; local import/export |
| Studio `StudioExportEngine` | **No foreground service** | Runs in the app process; process death interrupts export. Do not borrow Classic's background guarantees |
| Studio Record voice | **No microphone FGS declared**; foreground activity recording stops when backgrounded | `RECORD_AUDIO` does **not** imply `FOREGROUND_SERVICE_MICROPHONE`. Do not select microphone FGS or add it solely for this form |

For **each used FGS type**, Console requires a feature description, impact of delay/interruption, matching use case and a **reviewer-accessible demonstration video URL** showing actual user initiation. Those URLs were **not supplied**; this is a blocker, not evidence that videos exist. A store-listing trailer is a different optional asset.

### Suggested `mediaProcessing` explanation

> Classic editor performs a local video export after the user reviews and approves the output, chooses a new destination and starts the job. The foreground notification identifies the export, reopens status and provides Cancel. The service runs only for that explicit task and stops when execution/cleanup finishes. Deferral delays the user's requested output; interruption can leave an incomplete output, which must be checked/cleaned and never reported as complete. Interrupted jobs require explicit recovery/retry, not silent resume.

Owner must choose the Console use case that actually fits the demonstrated export mode. Demonstrate a **Classic rendered media-processing export on API 35+**, not Studio's export dialog. Show entry via home overflow, project/media setup, approval/destination/start, notification and cancellation/status/completion. Verify notification-permission behaviour for the reviewed build.

### Suggested `dataSync` explanation

> Classic uses foreground execution for user-requested local export/file processing on supported older Android versions, explicit subtitle sidecar writing, and copying an already completed export into the gallery. No app-operated network synchronization, cloud backup, upload or download occurs. Notification/status allows the user to see and cancel the task. Deferral delays the chosen save/copy. Interruption can leave partial app-owned output requiring cleanup/recovery; source media is not overwritten.

Provide a video showing **gallery save** and the **sidecar path** on current Android; also demonstrate the older-API Classic export branch if needed to substantiate its use. One accessible video can cover multiple clearly identified features if Console accepts it, but each declared type needs its matching evidence. Never fabricate a video URL or promise unmeasured background survival.

`ExportService` handles OS timeouts and uses `START_NOT_STICKY`; gallery delivery also handles timeout/cancellation. Actual background limits and behaviour are version/device dependent. No boot-triggered export, `specialUse`, full-screen intent, camera, mediaProjection or microphone-FGS use is declared by the inspected app. A foreground-service permission is not proof of unrestricted background execution.

## 5. Target audience and IARC — manual owner decisions

**Target audience is a product declaration, not the IARC rating.** Owner must review intended ages, mascot/graphics/marketing appeal and local definitions of children. Do not choose all ages to maximize reach or exclude children just to skip policy work. If any selected audience includes children, evaluate the **Families** requirements, microphone/media practices and listing content before making that declaration. No “COPPA compliant” or Families badge is asserted. [G18–G19]

Manual sequence:

1. Complete truthful **Privacy policy**, **Ads** and **App access / Sign-in details** first.
2. **App content → Content ratings → Start**: owner supplies a real IARC contact email, chooses the questionnaire category appropriate to this non-game editing app, and answers each actual question.
3. Review bundled sticker/branding content, any supplied samples, external-link behaviour, user media import, file sharing, purchasing and communications according to each question's wording. No public social feed/chat is observed; an external Android share chooser is not a Corto-hosted social network, but do not assume it lets every sharing question be marked No.
4. Inspect the calculated regional ratings on **Summary → Submit** only when accurate. Record the resulting ratings/certificate; do not prefill a rating badge in store artwork.
5. **App content → Target audience and content → Start/Manage**: select **only owner-approved age groups**, complete related details, review summary and save. Update the policy's blocking audience placeholder consistently.
6. Revisit IARC and declarations if shipped content, audience, monetization, permissions or external functionality changes. Additional actual Console declarations require owner review.

## 6. Unresolved declarations and evidence

**Not supplied / not verified:** account type/date or verification, legal/developer identity, support/privacy/IARC contacts, actual public policy URL and in-app access, intended ages, completed IARC ratings, mascot/brand/media/export redistribution rights, FGS demonstration links, final AAB/merged release manifest/native alignment or actual Console answers.

Source observations are not Play policy approval. Media3 **1.12.0-rc01** remains an internal development dependency assumption. N5 physical/provider/performance, release-signing/update provenance and public-release gates are still open. Coordinator owns artifact verification in `release-verification.json`. No build, device run, key access, upload or submission occurred in this document task.
