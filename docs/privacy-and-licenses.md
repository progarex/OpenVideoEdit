# Privacy, free access, and license manifest

## Data flow

| Data | Current handling |
|---|---|
| Imported media | Selected through Android `ACTION_OPEN_DOCUMENT`; the app requires persistent read access and preflights provider/video metadata or the separately qualified local AAC-LC M4A music profile. Relinking requires confirmation before changing saved mappings. Music URI/offered flags/prior grant ownership are journaled before acquisition/probing; unknown metadata is retained as an explicit pending check. No upload or media copy is made by the project store. |
| Project metadata | Stored as app-private AtomicFile JSON. Current schema 7 contains stable project/sequence/source/clip identities, source URIs/names/durations, microsecond mappings, reversible visual/canvas values, one optional user-written static title, clip mute/gain and one music track's source trim/placement/gain/fades, timestamps, monotonic revision, selected clip, bounded undo/redo snapshots/cursor and the last typed operation receipt. Accepted edits are durable before acknowledgement; v1-v6 migration originals are retained privately. Title text and earlier music/source references can remain in undo/redo and protected recovery copies after deletion/replacement. History is limited to 100 entries and the serialized record to 8 MiB; over-limit proposals are explicitly rejected without silent pruning. Editor journal5 records open project, request-bound picker/relink/approval and unfinished music-access context. The export journal stores the immutable approved project/revision/bounds/fingerprint, job state, destination-permission ownership and used destinations. These are metadata, not copies of footage or music. |
| Export | Written only to a fresh empty destination selected through Android `ACTION_CREATE_DOCUMENT`, requiring retained read/write access while the job owns it. Newly acquired permission bits are journaled before acquisition; a foreground service continues approved exports when the editor is backgrounded. After worker/resource/output cleanup, newly acquired unneeded permissions are released; pre-existing and saved/migration/uncertain/pending-source read access is preserved. Cold-process recovery retries owned cleanup, including terminal jobs. Cleanup failure retains ownership and blocks new jobs pending retry; successful retry clears the warning. Legacy unowned grants are never swept from history. Completed documents/history are retained. Failure/cancellation checks deletion and identifies the URI if deletion cannot be verified. No automatic interrupted-output resume. |
| Network, account, analytics | None. The app does not declare Internet permission, use accounts, or include analytics. |
| Deletion/retention | Confirmed project deletion removes its private project/edit-history/migration metadata, never original media. Retained undo/redo snapshots can keep earlier source URIs and their read access after relink. Unused read access is released only after checking current projects, retained history and migration copies; unreadable references conservatively retain access. Grant/storage failures are reported. Export destinations and source files remain under the user's control. |

The legacy project editor does not request camera, microphone, contacts, or broad storage permissions. SAF grants can be revoked by the user or provider; the app must not silently upload or substitute media. There is no backend, cloud sync, model service, or remote processing path.

**Corto Studio microphone policy change.** Corto Studio (the additive single-screen Compose editor, see [its README](../studio/README.md)) declares `android.permission.RECORD_AUDIO` plus an optional (`required="false"`) microphone feature solely for its explicit *Record voice* action, which the product request asked for. The permission is requested at runtime only after the user taps that action and has seen an in-app rationale; denial leaves importing audio from storage available; an interrupted take is kept as an audio clip with a Discard action and never resumes automatically; recordings are app-private files and nothing is uploaded. Because `:app` merges the `:studio` manifest, the merged application manifest now lists `RECORD_AUDIO`; the qualification evidence below predates that change and is not transferred to it. This is a product-policy decision that can be reversed by removing the permission and the Record voice chip; it adds no Internet, account or model path.

The internal M2 renderer additionally makes temporary **byte-exact private source snapshots**, not project-store footage copies: 16 MiB/source, 32 MiB encoded stage and 64 MiB aggregate including bookkeeping/partial files. Immutable raw hashes/format proofs gate their use; deterministic workspace ownership is journaled before service execution. Cleanup must verify absence or retain ownership and an explicit error. Current/history/migration/active-job/live-worker references retain source grants. Original bytes are never modified. This renderer is not exposed as UI; AAC is rejected after failed qualification.

That AAC rejection describes the historical M2 checkpoint. The staged-M3 prerequisite package enables normal internal AAC only through the measured qualified codec subset, with bounded private PCM framing/encoder-only after-end zeros and canonical MP4 clock verification. Unknown codecs fail; no original data or project timing is changed. Preview's detailed timestamp logging is opt-in, with capped failure traces. No new permission, dependency, network or account path is added.

The subsequent bounded visual/title editor exposes qualified local rendered
preview/export. Manual title shaping uses platform system sans-serif/fallback
without downloading or copying font files. Native layout/raster proof is
device-specific; actual fallback-face identity may be UNKNOWN and is not inferred
from the family name. Authored text stays in local project/history/recovery or
transient editor state; no text service, generation, speech recognition or upload
is involved. New IME diagnostics are opt-in, bounded and record lengths/ranges,
not authored text. No runtime dependency or bundled-font addition is required.

The bounded music path additionally prepares owned private PCM for analysis,
audio-over-still audition and rendered AAC. The new audio-edited path permits
at most 28 MiB of source snapshots within the existing 64 MiB workspace cap;
the PCM16 stereo ten-second WAV stage is internal, not an advertised format
conversion or export. No music assets, recorder, microphone permission, network
service or new runtime dependency are added by this legacy music path (the
separate Corto Studio voice-record action is described above). Users supply their own authorized
music. Playback focus/route/lifecycle policy is independent of foreground export.
After a process kill, bounded audition cache may remain until the next audition
reconciles its dedicated owned root or Android evicts cache; this is not secure
erasure or immediate cold-start deletion. Current/history/pending/live/job
references protect grants, and failed selections do not release pre-existing
read access. Full physical audio-route and provider qualification remains open.

Resource-envelope hardening adds optional job-scoped current/high-water
ownership counters, not analytics or a persistent user-activity log. Snapshots
contain resource names/counts/bytes/phases, not authored text or media samples;
the trace retains no event history by default. Allocation ownership is distinct
from GC reclamation and sampled process memory. No permission, dependency,
schema, profile or network/account path is added by this instrumentation.

Media3 reads only verified owned file inputs during rendering, with no network datasource fallback. The merged development manifest was checked: no INTERNET, ACCESS_NETWORK_STATE or WAKE_LOCK; inherited network-state/wake permissions are explicitly removed. Existing foreground-service/notification and signature receiver permissions remain.

Current schema-4 alpha qualification passed all 106 device tests on each API 29/36, with strict offline conditions (airplane flag and no default/connected networks at each corpus boundary), unchanged source hashes and no production Internet permission. Six positive-export cases including a two-frame 80 ms clip passed on both APIs. The seventh exported a 40 ms frame on API 36 and passed fixture-specific missing-duration rejection on API 29; general API 29 one-frame support remains unqualified. Ten actual process-death cycles and guarded 4 MiB ENOSPC passed per API on the same frozen alpha application/test pair. Artifact/source/document/notice provenance is recorded separately from these runtime tests; historical 125-input candidate results are not transferred to the refreshed package. This partially closes local-media coverage, not broader provider/quota/global-storage or physical-device qualification. Fixture administration remains confined to test-only components; no production permission or main-manifest expansion was added. See [qualification evidence and release gates](alpha-qualification.md); technical notice verification is not legal clearance.

Foreground export declares the normal `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` and `FOREGROUND_SERVICE_MEDIA_PROCESSING` permissions. It uses `mediaProcessing` on API 35+ and `dataSync` for local processing on API 29-34. Android 13+ notification permission is requested only through the explicit notification button, not as an export/paywall gate. If denied, Android's foreground-task manager still lists the service; reopening the app provides status/cancellation. No network permission is added. Private destination history prevents unsafe reuse; explicit corrupt-journal reset preserves a recovery copy. Uninstall/private-data removal removes that app-owned metadata, not the user's source/export documents.

## Free-access contract

No billing library, entitlement check, subscription, credit, ad, trial, premium asset, watermark-removal path, export limit, or paid quality gate is present. No feature is unlocked through payment. Unsupported features are not exposed as mock controls. This is verified by source/dependency inspection only, not a release audit.

## License and rights inventory

| Material | Current choice/state | Release requirement |
|---|---|---|
| Original application source | Apache-2.0; see repository `LICENSE` | Preserve notices and review any future dependency's license and obligations. |
| Android platform APIs | Platform-provided; no Android runtime library is bundled by this app | Review platform terms and distribution obligations. |
| Android Gradle Plugin 9.0.1 | Build-time Maven dependency only | Preserve its license/notice in any redistributed build tooling; no APK runtime code is intentionally added. |
| AndroidX Activity KTX 1.10.1 / Lifecycle ViewModel KTX 2.9.0 | Runtime lifecycle, activity-result, and ViewModel libraries; Apache-2.0, including their AndroidX transitive libraries | Include applicable license/notice texts in distribution; no AI/model or application backend is introduced. |
| Kotlinx Coroutines Android 1.10.2 | Runtime coroutine library; Apache-2.0 | Include applicable license/notice texts and transitive Kotlin runtime notices in distribution. |
| Material Components for Android 1.12.0 | Runtime Material 3 Views, buttons, fields, cards and dialogs; Apache-2.0 | Include applicable library/transitive notices; no Compose, backend or model dependency is added. |
| AndroidX Core SplashScreen 1.0.1 | Runtime platform/backported splash integration; Apache-2.0 | Include applicable AndroidX notices in distribution. |
| AndroidX Media3 Transformer / Effect 1.11.1 and reviewed transitive modules | Internal bounded sequence-renderer feasibility; Apache-2.0. No streaming/ad/model/Compose modules intentionally added | Preserve complete upstream notices; dependency/source review is not physical codec or distribution approval. |
| Checker Framework checker-qual 3.43.0 | Transitive annotation library; MIT, not Apache-2.0 | Runtime notice generation classifies this separately and requires its complete upstream MIT text. |
| AndroidX Test Runner 1.6.2 / Core 1.6.1 / JUnit extension 1.2.1 | Test-only instrumentation dependencies; Apache-2.0 | Preserve notices for redistributed test artifacts; these are not production application dependencies. |
| JUnit 4.13.2 | Test-only Maven dependency | Preserve its license/notice for redistributed test/build artifacts. |
| Nunito / Nunito Sans | Seven supplied static TTFs and font-family XML, bundled offline under SIL OFL 1.1 | Preserve both supplied copyright/license files in `assets/licenses/` and APK `assets/licenses/`. About Corto displays their complete text. No font download/service. |
| Corto logo, symbol, launcher/splash/notification artwork and mascot poses | User-supplied kit; original kit files retained under repository `assets/`; Android resources copied unchanged | User-supplied branding is not an independent trademark/rights clearance. Preserve geometry and confirm distribution rights before release. Store artwork remains source material, not a published listing. |
| Corto Studio built-in stickers (14 mascot PNGs in `studio-media/src/main/assets/corto-stickers/`) | Copies of the user-supplied mascot poses above, offered as editable in-video stickers at the owner's request; they are drawn into exported videos | Same clearance as the mascot kit, extended to in-video use and redistribution inside user exports. Treat as open until the owner confirms those rights. |
| User-imported stickers and pictures (Corto Studio) | Read from the user's chosen file through the system picker with a persisted read grant; never copied, uploaded or modified; decoded locally only | The user supplies and is responsible for authorized images. Deleting a project does not yet release the read grant. |
| Models/weights/synthetic voices | None bundled or downloaded; excluded from every phase of the non-AI release roadmap | Do not introduce model downloads, inference SDKs, AI services, or synthetic voice packs as part of planned work. |
| Music, sound effects, footage, editable stickers, templates, stock libraries | No music, sound effects, footage, templates or stock libraries bundled; the only editable stickers are the Corto Studio mascot stickers inventoried above | Record creator/source, exact license, attribution, redistribution, and export rights for each editable asset before adding it. |
| Codecs | Platform extractor/muxer APIs; no codec binary bundled | Codec patent, profile, and distribution obligations require independent legal review. |
| Media recovery/export test clips | Generated by original test code using platform Baseline H.264 and AAC encoding; flat-color/video-only, mono/stereo, full-resolution portrait/rotation, single-frame and ten-minute flash/sine-tone reference fixtures in private test storage/providers or owned MediaStore rows | No downloaded media/assets or model involved; fixtures and their provider/activity are not shipped in the production APK. Test-owned outputs are cleaned up. Explicit airplane-mode qualification changes radios only on a disposable read-only emulator, whose state is discarded after shutdown. Preserve source license with redistributed test code. |

No remote model, media-processing endpoint, or third-party asset source is configured. The [release roadmap](release-roadmap.md) excludes AI processing, whether local or remote, and does not plan a backend. Any future non-AI network feature requires a separate proposal and explicit consent identifying the operation, data, destination, retention, and deletion policy; keep local editing independent of backend availability.

## Name and release gates

**Corto** is the user-selected commercial name, replacing the provisional LibreFrame display name. The legacy `org.libreframe.app` application ID is retained to preserve installed drafts and grants, not as the product's display name. Perform trademark/name and technical package/distribution review before public release. Also review current Play target-API policy, codec/patent obligations, privacy disclosures, all dependency notices, and accessibility/localization before release. No competitive feature, price, entitlement, or parity claim is made.

N5 generates an offline notice asset for all 64 resolved runtime modules: published Maven POM licenses (including inherited declarations) are checked, the full Apache-2.0 text is bundled, and 18 upstream license/notice entries are preserved from the actual runtime archives. Unknown/unresolved/non-reviewed licenses fail the build rather than being silently labelled Apache-2.0. About Corto exposes this asset alongside both complete OFL files. Generation uses build-time dependency metadata; the installed app makes no network request. This is a technical inventory, not independent legal clearance. The alpha bundle includes the same notices; signing keys must remain outside the repository.
