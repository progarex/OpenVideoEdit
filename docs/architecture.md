# Architecture, build, and validation

## Current implementation (M1 reliability, bounded M2 and staged M3/M4 editing)

### Studio creative catalogue and transition Apply fix (2026-12-07)

The coordinator reproduced a concrete silent path in the shipped signed0.2.2:
open a valid join, select Wipe left, then close without scrolling. The Apply
button was below the initial viewport and the saved graph still contained
Cross-dissolve. This is evidence of a UI commit/review problem, not proof
that every existing shader was broken. The new panel keeps Apply & preview
and applied/draft state outside the scrolling settings, labels closing as
Close, and starts review at the committed seam. Preview applied replays it.

An explicit Trim handles... confirmation can prepare missing tail/head footage
and insert a transition atomically. It discloses main-video shortening and
downstream movement, keeps global layer clocks, never modifies source bytes,
and supports one Undo. No silent fallback, overlap or automatic trim is added.

Independent transition and effects engineers own12 shader transition styles
and15 deterministic per-clip video effects/6 original color looks. Coordinator
owns UI, schema4 persistence/commands, integration and signing. Existing
color recipes and the first3 transition names remain stable. One style plus
manual/color grading is bounded; multi-panel styles repeat one selected clip,
and focus is a fixed region, not AI. New project nodes use typed version1
strength parameters and unknown versions fail before preview/export.
Current source beats older skill “unscheduled/no renderer” baselines; this
specific user request authorizes the expansion without closing full-feature
or physical/release gates.

Research and selection limits are in the
[design review](feature-plans/design-review.md#creative-catalogue-research-2026-12-07).
Final coordinator checks: draft store34 passed/1 Windows symlink skip,
Help3/3 and transition presentation9/9; debug application/test APK assembly
passes. Native controls3/3 verify Apply visibility without scrolling, explicit
handle preparation/cancel, style selection from zero strength and removal.
The earlier Help search failure was a wording fixture, fixed and rerun.

The effects engineer's final native cohort passes4/4, with all15 styles visibly
different, exact neutral zero, two strengths, deterministic seeks and a
trimmed2x segmented preview/export containing320 independently decoded frames.
The maximum per-channel mean absolute preview/export RGB error is5.63 against
the unchanged12 limit (128x96 mathematical fixture, not device-performance
qualification). Initial RGB split13.38 and triptych12.82 codec-fixture failures
were retained; only the original fixture/bitrate was corrected. Evidence:
`studio-media/build/video-styles-native-proof/final-native.xml` and its metrics/
APK identity. No transition-observer passes are inferred from that APK.

The final all12 transition method passes1/1, covering24 type/layer-parity
cohorts; the boundary/transform method and focused parity1 each pass1/1 on
the same native APK. Playback produces15..28 frames and14..28 colors with
unchanged>=10 frames/>=3 colors/deadlines, pixel, decoded-export, endpoint,
duration and AAC hard-cut assertions. A transition-owned observer waits for
the actual seek frame and drains all images; no production/shared-engine
fallback was added. Earlier owner/observer failures remain preserved in
`studio-media/build/reports/transition-12-native/verified-native-summary.json`.

Signed0.2.3/code6 builds/lints (0errors/141warnings), same-certificate AAB/APK,
bundle/manifest/DEX and static64-bit16KB checks pass. The actual signed APK
updates0.2.2 in place, preserving the old draft and both source hashes before
launch. It confirms12→11.6s handle preparation, keeps Cancel byte-identical,
saves/replays Circle reveal, and applies repeated2x2 at100% with a27.80 mean
RGB/channel paused-preview difference. The initial GUI scripts assumed enum
labels “Iris/Grid”; actual labels are Circle reveal/Repeated2×2, and the
corrected app workflow passes. Signed export/decode results follow below;
final identities and exact evidence belong to the0.2.3 handoff, not old APKs.

The initial signed cohort's real11.6s grid/Circle-reveal export independently
decodes348frames at720p30, video timestamps0..11.566667s and11.581333s audio,
within one video frame of the intended duration. Both originals retain their
SHA256. That cohort is preserved under `initial-signed-generation`, not the
final handoff: a directly coupled pre-upgrade-draft-copy gap was then fixed.
Before a schema1/2/3 rewrite, the store writes/verifies a unique durable
`migrations/draft-v<version>-<time>.json`; backup failure blocks replacement.
Focused draft35passed/1Windows skip, domain21/21 and debug assembly pass.
The final same-key signed rebuild/lint and fresh signed smoke pass separately;
the rendering operators did not change. Both older/styled draft bytes survive
the update before launch. A real Fade-through-white edit on the1s-offset
schema3 fixture saves schema4 only after its byte-exact migration copy exists.
The reopened grid/Circle-reveal graph exports348720p30 frames at0..11.566667s
with11.581333s audio (within one frame of11.6s). Protected source hashes match.
Final package/manifest/DEX, certificate, bundle and static64-bit16KB checks
pass; lint retains141warnings/0errors. Final screenshots are actual24-bit PNGs.
See `app/build/outputs/play/0.2.3/release-verification.json` for source/artifact
identities and explicit initial/final/debug cohorts. No public Play upload,
CI, full regression, physical/performance or16KB-runtime pass is implied.

### Studio Help and Rate us (2026-12-07)

The projects home adds two labeled support actions without altering the
editor, storage, grants or export graph. Help is a native Compose full-screen
dialog backed by bundled pure Kotlin guides/FAQs, category-scoped all-word
search and expandable articles. Query/category/expanded state use saveable
UI state; closing returns to the library without an edit command.

Rate us emits one user-triggered navigation effect. It first targets the
current package's Play listing in `com.android.vending`, then tries the same
HTTPS listing in a browser. Missing/denied handlers are logged and a visible
snackbar reports when both fail; unrelated exceptions are not hidden.
No review SDK, automatic prompt, rating filter, network permission, new
Activity/service or package/version change is introduced. This direct
listing action follows [Google's button guidance](https://developer.android.com/guide/playcore/in-app-review#quotas).
The external recipient needs its own connectivity/eligibility.

Owners: coordinator (home navigation/dialog/rating integration), content
engineer (verified offline guide/search content). Skills: F75/F03 using the
existing project/library contracts. The reader includes10 guides/63 steps
and18 FAQs/46 answer paragraphs. Focused JVM checks pass17/17 (home14,
content3); debug app and instrumented APK builds pass.

The initial API36 native selection passed5/6: four rating-handler checks and
the existing home operations passed, while the new help test matched both
the search field and an article title. Stable article targets fixed the
test ambiguity; only the affected help selector was rerun and passes1/1,
covering search, expansion, no results, FAQ switching, Activity recreation
and return to the same project. No full6/6 rerun is claimed.
On the installed debug app, an additional bounded smoke in airplane mode
at200% text verifies labeled Help/Rate us, reader opening/scrolling and
closing to home. Store-handler tests intercept launches: no rating was
submitted and Play account/region/review eligibility is not claimed verified.

Debug APK SHA256
`5E1E06BD237A6954B6B52591DF681D24D50001E2D4D660BFB9C9C6D994F95516`;
UI test APK SHA256
`ED95E137F7AF51A991DACCE88C520B496EE0E6FCFF7CFFACC2357C34068EA8E2`.
The built APK permissions remain optionalmicrophone plus the signature-only
receiver permission: no Internet/FGS permission or new component.
No signed/hosted release or version bump is implied. Broader TalkBack,
keyboard/switch, physical/accessibility and N5/release gates remain deferred.

**Subsequent signed handoff (same date):** the user requested signing this
feature. Release0.2.2/code5 uses the existing external certificate and
shrink-only configuration. Release build/lint0errors/141warnings, exact
bundle identity/signatures/structure,64-bit static alignment and Studio-only
manifest checks pass. The installed signed APK separately opens Help
offline and returns to home with Back. This does not relabel the earlier
debug/native cohorts as signed-release tests or verify review eligibility.
Exact artifacts and hashes are in the0.2.2 handoff's verification JSON.
No Play upload or key rotation occurred.

### Studio-only packaging (2026-12-03; 0.2.1/code4)

The user removed Classic instead of preparing foreground-service evidence.
Studio home/editor are now the only registered editing Activities. Classic
navigation/effects/metadata, both service registrations, everyFGS permission
and notification permission are removed. A merged-release-manifest guard and
R8 check-discard rules prevent accidental reintroduction. Release shrinking
is used only to discard unreachable code, without optimizing or obfuscating
the existing Studio media pipeline. Historical Classic implementation/tests
remain in source; its Activity/services are not shipped.

Identity and the existing upload key are unchanged. Studio/legacy stores,
originals and URI grants are not deleted or migrated; Classic drafts are
not converted/exposed in Studio. In-process export still needs the app open.
Current checks and exact source/APK generations belong to the
[Studio-only handoff](google-play/studio-only-release.md), not the older
Classic/N5 qualification below. Physical/provider/performance/16KB-runtime
and full release gates remain separate.

### Studio source-handle transitions (2026-12-01)

The user explicitly selected real cross-dissolve, wipe-left and slide-left
with extra source handles and unchanged timeline length, including fixing
the two-video transition preview rather than adding export-only controls.
This is an additive Studio package; the Classic editor's fixed-six-frame
native transition and its schemas/evidence are unchanged.

The shared contract stores typed adjacent main-track transitions separately
from clip trims in Studio project schema3 (schema1/2 default to no transitions).
Durations are integer microseconds, 0.1..2 seconds, centered with
`before = duration / 2`, `after = duration - before`. Source speeds are 1x:
the outgoing picture reads up to `after` beyond its trim-out and the incoming
picture reads `before` ahead of its trim-in. Both sides are bounded by source
handles and half the clip duration so successive seam windows cannot overlap.
Source audio keeps the original unextended clip ranges and cut.

The coordinator owns Compose join targets, panel and integration; separate
domain/data and media engineers own schema/command rules and shared rendering.
Skills: F08/F01/F03/F22/F35/F64. Join targets and Previous/Next traversal lead
to original Corto controls, numeric duration, explicit maximum choice,
Apply/Remove and undo/redo. Invalidating edits reject rather than silently
dropping transitions or altering timing. No permission, account, network,
signing or release change is implied. Research sources and
scope decisions are in the [design review](feature-plans/design-review.md#studio-transition-research-2026-12-01).

The old Media3 multi-input graph does not support seeking. The official
maintainer directs clients to the newer frame-processor pipeline, requiring
the synchronized Media3 version to move from1.11.1 to1.12.0-rc01. The explicit
dependency question could not be answered because the user was unavailable;
the coordinator selected the current officially published RC for this
internal-debug implementation rather than an unsupported graph patch. This
is a documented development assumption, not separate user RC/release approval.
No new Media3 feature such as model-backed processing is enabled.
Because both editors are packaged in one app, Classic also resolves the
synchronized RC runtime. Its implementation is untouched, but its older
device/render results do not qualify that changed dependency generation.
RC AAR validation additionally requires compile SDK37 for app/Studio/media;
the platform-only SDK installation and those compile-SDK changes leave
target/min SDK unchanged. AGP9.0.1's newer-SDK recommendation is not suppressed.
The supported transition frame processor needs API28: the reusable Studio
modules on API26/27 explicitly refuse transition preview/add/update without
deleting draft metadata, while removal remains available. The packaged app
minimum is already API29 and remains unchanged, with target API36.
No-transition preview retains its existing path.

Each transformed/graded main picture is flattened onto black before
transitioning. With normalized progress`p`, dissolve uses the SDR
working-value blend`(1-p)*left + p*right` over an opaque bottom picture
(not two alpha fades); wipe-left replaces pixels at`x >= 1-p`;
slide-left moves the outgoing/incoming pictures by`-p`/`1-p` canvas widths.
Canvas clipping is explicit. Video overlays remain above main pictures;
graphics and titles compose afterward. Both transition preview and export
use the supported frame-processor path; ordinary preview stays on its
existing single-input path.

Focused checks on this generation:

- Domain25/25; draft persistence30 passed/1 Windows symlink skip.
- Media planner35/35. The initial focused Studio JVM selection was68/69:
  the new draft assertion incorrectly omitted the existing autosave timestamp.
  Correcting that expected timestamp (not removing a content assertion)
  passes the affected ViewModel6/6; the other63 are not relabelled as a new
  full-suite run.
- Actual Compose panel Apply/type/exact duration/Remove and timeline join
  target2/2 on API36. [UI XML](../studio/build/outputs/androidTest-results/connected/debug/TEST-CortoStableApi36_57f2c612%28AVD%29%20-%2016-_studio-.xml)
  and [HTML](../studio/build/reports/androidTests/connected/debug/index.html).
- The earlier media native cohort2/2 (70ms container allowance) verifies all three genuinely changing
  transitions, timestamp-confirmed paused/backward seeks and playback,
  independently decoded output/source clocks, unchanged original audio
  windows, graphics/titles/video overlays, and ordinary preview.
  Paused-frame timestamps are within33,334us; decoded RGB tolerance is
  45/channel on a short720p30 fixture. Audio checks exclusive440/880Hz
  windows around the seam, not a sample-exact cut claim.
- `:app:assembleDebug` and`:studio:assembleDebugAndroidTest` pass. The only
  Classic source adjustment removes forwarding of a Media3 API that no
  longer exists, with no remaining application call sites. The built app
  manifest has no Internet permission or added permission category.
- Final [Debug APK](../app/build/outputs/apk/debug/app-debug.apk)
  SHA256`BBB3E419C6CFE9AA0424CA63C08142E5BA9A03B4C0FF185457C273DDF73550DE`;
  UI test APK SHA256`263F0CA1054BAB935EF22379247326AE0BD4A65504155E058C83CE255F4B183C`.
  Library-native and UI APKs are separate evidence, not an actual whole-app
  import-to-export or Classic-runtime requalification.

Broad regression, physical devices, second API, long-media/performance and
full F08/M4/N5/release qualification remain open; historical passes are not
transferred. Tightening duration to one30fps frame initially **failed**, without
relaxation: all three four-second outputs had120 video frames and exactly
4,000,000us video duration, but AAC duration4,055,100us and container4055ms.
This was an output-audio tail, not transition video shortening/extension.
The [strict failure XML](../studio-media/build/reports/transition-duration-EAA2455E-failed.xml)
is retained; failing native APK SHA256
`EAA2455ECF99B746F4FF657DF50F06584A0BC2BBFD023BC70B8005883C38B484`.
The bounded correction wraps the supported muxer for transition exports only:
it retains priming and all in-range packets, excludes packets beginning beyond
the composition end, and writes supported EOS timestamps. No-transition export
behavior is unchanged. The affected native selector now passes1/1 across all
three types at the stricter gate, retaining the existing preview/source/pixel/
audio assertions and adding independently decoded audio duration and final
in-range tone checks. Each container is4000ms, both tracks4,000,000us, and decoded
audio4,003,990us. The earlier70ms passes are not relabelled as strict passes.

Final [native XML](../studio-media/build/outputs/androidTest-results/connected/debug/TEST-CortoStableApi36_57f2c612%28AVD%29%20-%2016-_studio-media-.xml)
and [HTML](../studio-media/build/reports/androidTests/connected/debug/index.html);
native test APK SHA256
`3D0491FC44BA58B87FEECD03B47FAC1046C8534140BB68B3E87DE04B574F5AD5`.
The app was rebuilt after this correction, installed and cold-launched to
Studio home on the same API36 emulator. The UI2/2 cohort predates the muxer
correction and retains its separate APK hash; no repeated UI/full-app pass
is inferred. Physical/long-media/other-rate and codec qualification remain open.

### Corto Studio Compose modules (2026-11-06; additive engineering preview)

A user-requested, additive single-screen editor lives in four new modules beside the
unchanged Views editor in `:app`: `:studio-domain` (pure Kotlin model, command
history, 60:00 cap, trim/snap rules), `:studio-data` (atomic JSON draft,
thumbnail/waveform caches, probe, recorder, MediaStore publishing), `:studio-media`
(Media3 `CompositionPlayer` preview, Transformer export, GL colour/title effects) and
`:studio` (Compose UI, `EditorViewModel`, manual DI). `:app` depends on `:studio` and
opens it from the project list; the legacy graph, schema and exporter are untouched.

A spike decided the media architecture. Export builds a true multi-layer
`Composition` with one `EditedMediaItemSequence` per video or audio lane and gap
items where a lane has no clip (`CompositionBuilder`); the production
`StudioEngineSmokeTest` export case checks its windows, title and mixed audio on
device. The preview draws one video layer plus titles and the audio mix, because
Media3 1.11.1's multi-input video graph delivered no frame after a seek, so
preview/export parity is partial and the preview says so. The surface-resize fix,
Media3's 500 ms release timeout and the bounded engine replacement are in the
[Studio README](../studio/README.md#limits-that-come-from-media3-and-android).

Shared build edits outside the Studio modules: `settings.gradle.kts` includes them,
the root build declares the library/Kotlin plugins, `:app` depends on `:studio`, its
runtime-notice task lists Maven components only (project modules have no POM) and the
`packageAlpha` source manifest includes `studio*/src/**`. The notice task runs on
every variant and lists the new Compose, serialization and Media3 libraries;
`packageAlpha` and a release build were not re-run.

Evidence: 1,049 JVM tests (218/108/135/588), 20/20 media, 5/5 data and 34/34 UI
instrumented tests on one API 36 emulator, plus real-UI swipe/Undo and
unreadable-source runs.
`LayeredCompositionSpikeTest` (one export assertion plus six logging probes of the
multi-input preview) was not re-run. API 26-35, physical devices, TalkBack, HDR,
4K/H.265, long/stress runs and the on-device Audio/Export/Text flows are deferred,
and the earlier N5 evidence is not transferred (the merged manifest now declares
`RECORD_AUDIO`). Skills: F01/F02/F03.

### M5 idempotent gallery-copy delivery (2026-11-05; bounded F73)

The approved package copies an exact verified completed MP4 into scoped
MediaStore without moving, rewriting or deleting its SAF original. Repeated
Save on the same completed export reopens and verifies the same saved row;
it never silently creates a replacement if that row is missing or changed.
Different jobs requesting the same filename receive fresh rows, preserving
the existing video. This extends delivery, not the edit/render graph or
profile. Skills: F73/F64/F70/F74.

Separate AtomicFile `gallery-delivery.json` schema1 binds the operation token,
completed job/receipt, exact pending row, monotone copy phase and saved identity.
The foreground service owns copying, cancellation and publication. Admission
is durable before service start; pending ownership is durable before byte
transfer. An insert-to-journal interruption is located only through the exact
owned pending-name token, owner package and relative path. Cold recovery
interrupts unfinished work; it does not automatically copy or publish.

Copying uses bounded descriptor reads/writes, cancellation/deadline checks,
fsync, exact byte count and full SHA256. A pending MediaStore catalog `_SIZE`
may still be zero after close; admission still requires a regular-file
descriptor stat, complete bounded read and matching receipt hash. A nonzero
wrong catalog size rejects. Publication follows durable VERIFIED, then fresh
published ownership/name/MIME/size/hash verification before SAVED. Uncertain
publication reconciles the exact row; published videos are never cleanup
targets. Refused pending deletion retains its exact URI and explicit status.

The delivery tray separates export completion, gallery copy and chooser
status. Copy/recheck/retry/cancel are explicit, generation/job bound and
accessible; recreation does not launch a new operation. New export admission
cannot supersede an active gallery worker. Existing Share continues to use
the original completed MP4, not a source or an unverified pending gallery row.
The built APK has no network or broad storage/media permission.

Current local checks: host8/8 and debug application/test assembly pass. The
API36 transport/widget cohort is30/31, followed by corrected MIME-fixture1/1
on the unchanged application. The original fixture tried to alter MediaStore
protected metadata in the same update that made it pending; the corrected
fixture first establishes pending state, then changes MIME/name and asserts
the actual provider declaration before testing rejection. The additional
same-name/different-job collision check passes1/1, including unchanged first
row/full SHA and repeated-save reuse. These are separate cohorts, not an
invented clean32-case rerun.

Evidence: [`gallery-copy/final/`](../app/build/reports/gallery-copy/final/),
[`mime-fixture/`](../app/build/reports/gallery-copy/mime-fixture/) and
[`collision/summary.json`](../app/build/reports/gallery-copy/collision/summary.json).
Application SHA256:
`C2A519B27CB49705A86B8715BDDE51CD0422BF96A9DA0A194864C7D6A6D5CD1F`.
Final actual-workflow test APK SHA256:
`ED4B877E878C44F3E04ED388D58EE23CE6776ADD5DCCB85B9B2FF2807B98D700`.
The final520-input source manifest and exact APK pair are frozen alongside
the native ledger. Earlier failed provider-size and fixture generations
remain retained, not relabelled clean.

The actual UI/export-service/gallery-copy/native-decode workflow passes
**1/1 API36 in19.501s**. It renders six original-source frames/9,600 mono PCM
frames into the verified SAF output, taps the actual Save control, backgrounds
the Activity while the gallery service copies, and independently checks the
published row's owner/MIME/path/name/size/hash and decoded frame/sample timing.
Real Activity recreation and repeated Save retain the same operation/URI,
one named row, unchanged gallery/export journals, project revision, original
source/export hashes and released worker/service ownership. The copied MP4
SHA256 is `939206499eb83919041c40ded310b8733c908b9c4bbeb72b17e13b679f0f2c3c`.

Two sessions initially collided on one emulator; subsequent exclusive JVM
captures localized the remaining test hang to ActivityScenario's unbounded
`waitForIdleSync` before recreation, after successful gallery publication and
decode. Only this gallery harness now uses bounded main-looper observation
and actual Activity lifecycle callbacks for recreation/finish; assertions and
the application are unchanged. Failed raw logs, exact APKs, thread captures
and durable receipts remain under `workflow-initial/` and
`recreation-idle-failure/`. The corrected affected selector alone was rerun.

| Gate | Current state |
|---|---|
| Current-APK local engineering | Passed bounded build/host, distinct transport/widgets/MIME/collision cohorts and final actual UI-to-gallery native1/1 above; no broad-suite pass inferred |
| Physical/provider/performance | Physical devices, API29, broader providers, long media and actual process-death publication windows unverified/deferred |
| Signing/release/external approvals | Open and non-blocking for internal engineering; no signing, commit, publishing, deployment or CI run |
| Dependency-ready internal work | This bounded gallery slice is delivered; another separately bounded dependency-ready editing/platform package may proceed; full F73/M5 remains partial |

### M5 verified completed-output sharing (2026-11-04; bounded F73)

The next dependency-ready M5 slice shares only an exact verified completed
MP4 through Android chooser. It does not add gallery copying/moving, a remote
integration, network/account permission or a new format/profile. Two engineers
owned service/receipt/preflight storage and UI/controller scopes; the coordinator
owned actual export-to-intent verification. Skills: F73/F64/F68/F70/F74.

The durable foreground service creates a strict completed-output receipt
(job ID, exact content URI, MIME, byte count and SHA256) only after successful
existing verification, before durable COMPLETE. Render transfer reuses its
verified digest; copy/other supported completion follows bounded checks.
Job schema5 protects exact `.v4`; old completed records with no receipt remain
history, not invented verified files. The edit record21/content13, editor
journal12, render approvals/profiles and original media are unchanged.

Separate `output-delivery.json` schema1 stores READY/CHOOSER_OPENED/UNAVAILABLE
with exact operation/job/receipt. Preparing reopens the current completed URI
read-only, bounds its full hash/length, checks MIME and rechecks job identity
after I/O. Changed/revoked/stale/failed/incomplete inputs reject explicitly;
corrupt/newer bytes are preserved. Existing URI grant retention is unchanged:
later unavailable access is not misrepresented as durable permission.

The accessible delivery tray shares only after an explicit user action.
The chooser contains ACTION_SEND, exact video/mp4, one completed EXTRA_STREAM/
ClipData URI and temporary READ only, with no project-source/private path,
WRITE/PERSIST/PREFIX grant or direct post. READY after recreation never
automatically relaunches. Chooser opened is not uploaded/delivered; cancel does
not fail or change the completed export. UI cancellation/stale generation/
specific missing-target errors remain explicit and readonly.

Host12/12, debug pair and API36 focused34/34 pass coherently in64.155s.
The actual workflow exports a six-frame200ms rendered MP4 in the foreground
service, verifies its receipt and independently decodes6 video/9,600 mono PCM
frames, then intercepts exactly one chooser request. MIME/URI/ClipData/read-only
flags, cancellation/COMPLETE status, raw recreation/no relaunch and unchanged
source/output hashes pass. The output SHA256 is
`8ac269c90d2d296efc7c40e9b7d21b2179883484bc36064934f92500fab29946`.
Core tests cover modified/revoked/current-job races, strict metadata recovery
and exact legacy backups; no original or user document is rewritten for sharing.

Evidence: [`completed-share/final/summary.json`](../app/build/reports/completed-share/final/summary.json),
host XML, native output, exact507-input manifest and actual ledger.
App SHA256:
`CAB2B86CD0CAE2B8698CE673F2EAA614D38AC157255CD1BC6AC3128B14438832`;
test:
`8ED2668C6C57894DE44ED83C2A5F9E7755CF66734E81C55A1B389E18003F32B9`.
The monitor proves the intent contract, not an actual receiving app's OS grant
or remote delivery. Those checks, API29/physical, MediaStore, full F73/M5,
broad regression/N5/release-signing/CI remain unverified/deferred. Current Kotlin
copy-visibility/deprecation warnings are not presented as lint or future-toolchain
passes. No commit, release-signing, publishing or deployment occurred.

### Combined three-role compositor (2026-11-04; bounded M4 reference)

The user approved three simultaneous video decoder roles/one encoder for
fixed dissolve plus independently timed PiP at current720p30/four-audio limits.
One NORMAL monotone base sequence across at most2 originals supplies outgoing/
incoming roles; PiP has an independent role even when sharing original B.
The existing4-media/3-PNG/byte/duration caps remain. Removing a transition
retains valid multiclip PiP/audio, not an instruction to erase another layer.

Data, media and UI engineers had exclusive scopes; the coordinator owned an
independent three-clock/pixel/PCM oracle and serial verification. Skills:
F01/F02/F03/F08/F22/F35/F64/F65/F70/F74. Record21/content13 protects exact
`.v20` and frozen readers fail closed for newly admitted combinations.
Approval11 binds complete role mapping, actual source PTS/canonical output,
profile/geometry/blend/window/raster/font/cue/full-four-lane PCM. Journal12,
workspace4 and job4 remain unchanged; old default approval profiles1-10 retain
their interpretation. Layered review constructors now accept their exclusive
typed proof while checking exact node identity.

The shared native driver samples BASE:A, BASE:B and OVERLAY:B independently.
Source transforms/color precede the fixed linear-BT709 dissolve, independent
PiP normal alpha follows, then ordered PNG/caption/title. Real GPU preview and
encoder output share that evaluator. Third-sampler code is isolated from the
legacy A/B-only shader and seven-sampler profile; fully bound validation/
resource/error checks remain. Source timestamps are original frame-index
lookups; four-lane audio keeps its existing hard-cut clocks, gain/fade/mix
and serial-before/after-video resource policy. Export retains full service
approval/pins/workspace and checked owned-output transfer/cleanup.

Initial verification exposed misplaced declarations and one old shader guard;
proper scopes and C-only layered specialization fix them without weakening
the assertion. Initial host32/33 and affected shader10/10 are separate runs.
New state/mapping/UI24 passed before the shader correction. Device data/widget/
current-reader15 passed; a nested metadata test and legacy review invariant
prevented complete acceptance. Both were fixed; metadata6 then passed with
one EACCES alias-fixture setup failure. Its authorized canonical alias now
asserts ownership/device/inode and preserves all rejection/byte assertions.

The first complete native workflow reached a flat-patch oracle issue at frame39:
probe742,180 maps to the third mirrored/scaled source's internal flash edge
x768, where GPU pixel-center/four-tap sampling differs from integer lookup.
Probe740 is closer to the PiP boundary yet safely within that flat source
patch. Geometry/barcode/corner coverage and8/14 pixel gates remain unchanged;
no GL math or production behavior changed for this correction.

Final affected alias plus actual combined UI/service2/2 pass in292.312s.
Review/global frame18 binds A700000us, base-B200000us and PiP-B500000us,
with genuine composed pixels. Apply/recreation/Undo/Redo and Remove/Undo
preserve the complete PiP/four-audio/global-overlay graph. Independent service
decode verifies all51 video frames/five dissolve mixtures and81,600 stereo
PCM frames: preview/timeline scene2/ink0, export scene3/ink2 meet8/14.
Prepared/reference PCM SHA256
`aee65266ef9af01ed5a3ab250847b94a96f02cae05645ef7109b0041e29e04e7`
matches. Eight carrier/channel gain errors<=0.264dB meet0.5dB; base/PiP
reference onsets232000/534000us agree and meet50ms nominal. Actual native
decoder peak3/encoder<=1, all original hashes and released ownership pass.

Evidence: [`combined-compositor/final/summary.json`](../app/build/reports/combined-compositor/final/summary.json),
distinct failures/host/device cohorts and exact493-input final source manifest.
App SHA256:
`A8149595515E523BA8AFF53E39D49B24820129FD844B2ABC1D2F3B8EEDC0DAC7`;
test:
`F6DEFEDB6DD667033683FF142E7BAB7478763A1D11816DB84353B1E1B259D52B`.
No manufactured full-suite pass. This short combined reference does not close
all F02/F08/F35/M4, layer locks, arbitrary transitions/retiming/formats,
long/physical/API29, broad regression or N5/release/CI qualification.

### Four-audio reference profile (2026-11-04; bounded F35)

The user selected base sound, optional PiP sound and two imported tracks.
PiP stays muted by default; enabling it/gain is explicit. Music0/1 are
independently nullable slots, with no automatic promotion/deletion when the
other changes. Each keeps its own source/project mapping, gain and fades.
Base/overlay visuals, original bytes and previous sound defaults remain intact.

Data/storage, media and UI engineers had exclusive scopes; the coordinator
owned a four-lane independent oracle, actual controls/picker/Listen workflow
and serial validation. Skills: F35/F02/F03/F64/F65/F68/F70/F74. Record20/
content12 protects exact `.v19`; journal12 protects `.v11` and binds immutable
music slot0/1 to request/revision/track identity before grant acquisition.
Audio changes preserve unrelated geometry/IDs/source catalogs; receipt-first
retry, failed-save protection and historical/shared-source accounting remain.

The shared mixer sums BASE, PiP, music0, music1 in deterministic order using
existing rounding, layout/resampling, gain/fade and clipping rules. PiP uses
its own source offset/placement and has no implicit fade. Full-source PCM is
prepared serially before video; AAC/mux follows video release. Exact prepared
PCM is fsynced/read back and shared by whole-mix audio-over-still Listen and
service export. No fake music/sequence node represents PiP audio. Clipped
proposals retain truthful warnings/save/still-preview behavior, while Listen/
approval/export block under the existing policy; no normalization is invented.

Approval10/content12/native PiP proof2 binds every lane/source/clock/layout/
PCM proof; older default approvals1-9 retain their profiles/fingerprints.
Declared workspace4 permits at most4 media plus3 PNG inputs only for this
profile. Existing byte/duration bounds, two video decoders/one encoder,
shared fresh/alias/readback/cancel/cleanup and durable job4 are unchanged.
Overlay geometry/source edits preserve its audio; unselected imported slots
remain untouched, including across stale picker/recreation/history paths.

Host24/24 and debug pair pass. The original API36 selector runs28:27 pass,
including actual four-lane UI/service; one shared-URI test fails because its
AAC fixture was never published. The fixture now authors real owned AAC
before the unchanged probe; only that affected selector reruns and passes1/1
in7.277s. Production APK remains byte-identical; both test APK/source generations
are frozen. This is not a manufactured final28/28.

The passing actual workflow enables PiP sound/gain, uses the second-slot SAF
picker, restores raw source/range/slot identity, auditions the full mix,
reviews/Applies, recreates/Undo/Redo and backgrounds the service export.
Independent decode verifies51 video frames (scene3<=8/ink2<=14),81,600 stereo
PCM frames and exact prepared/reference SHA256
`874770a321eedf1f40b96b53229ac543710b5aa402d76beff335d1f5dd72c988`.
Eight channel/carrier gain checks cover all four lanes; maximum0.264dB
meets0.5dB. Base/reference onset232000us and PiP/reference534000us agree
and meet the unchanged50ms nominal gate. All original hashes/resources pass.

Evidence: [`four-audio/final/summary.json`](../app/build/reports/four-audio/final/summary.json).
Production APK SHA256:
`7479DB688C1F67FAE4D6D0F04E3B0813AB959452009D2647A37C88D42D1214CA`.
Actual-workflow test:
`EA57396D4285F2A88D58B378DB57FDD999182026CCCE40DA33E82091608207D4`;
fixture-only supplement:
`F97E620B47F9477B7D7AADCDEAD92D5F1BB18AE6E84C6B521E0B8E3424AD19A7`.
Both482-input manifests are retained. The short two-visual/four-audio reference
is a bounded debug result, not a ten-minute/physical, combined dissolve/PiP,
general track, advanced DSP, broad/API29/full M4 or release qualification.

### Production PiP-first video overlay (2026-11-04; bounded F02)

The user approved one base plus one silent independently timed video overlay,
upright1280x720CFR30, preserving the two-decoder bound and existing sound/
music/PNG/text. This first profile uses one NORMAL base clip, one NORMAL overlay
with explicit source handles/project placement/normalized box/opacity, and no
simultaneous dissolve. Audio on the overlay is explicitly muted, not silently
dropped. Project duration stays fixed; existing base picture/audio, canvas,
three PNGs, captions/title and music/fades remain intact.

The data/SAF, native media and UI engineers had exclusive scopes; the coordinator
owned independent actual workflow/pixel/PCM evidence and serial device access.
Skills: F01/F02/F03/F04/F22/F35/F64/F65/F68/F70/F74. Record19/content11 protects
exact `.v18`; journal11 protects `.v10` and records source URI/flags before
grant acquisition. Add/Remove, history and source accounting retain stable IDs,
full graphs and shared/historical/approval/job references. Job4 is unchanged.

Approval9 binds the complete project, both source roles, actual source PTS/
canonical output schedule, geometry, native profile and existing raster/font/
cue/PCM proofs; metadata recovery does no media/native I/O. Both source roles
can reference the same original without merging their independent clocks.
The minimal shared native decoder/EGL/audio driver supplies real GPU preview
and service output; no synthetic sequence, encoded-file preview or duplicated
export guard path. Base picture/color precedes normal-alpha linear-BT709 PiP;
PNG/caption/title composition follows. Two video decoders/one encoder and serial
audio staging retain existing ownership/uncertainty bounds.

Focused validation found and fixed actual problems: a nested trim API, a
strict accepted-retry test fixture, virtual-handle propagation/readiness and
matching-request/raw-range restoration, exact-source floor-quantized timing,
and history unexpectedly returning to legacy UI. Source sampling now uses
original frame indices/PTS, within the existing1us rational quantization
contract; no synthetic source timestamps or relaxed off-grid admission.
Legacy navigation requires an explicit action instead of being inferred on
Undo/Redo. Real accessible range actions and Activity recreation are covered.

Initial host29/30 plus corrected affected1/1, later source-mapping10/10, initial
device metadata/widget/changed-migration22 and affected real recreation/history
regressions retain separate results. Debug pairs build. The first complete
service/video pass reached a misplaced test audio probe: the old dissolve's
project1.56s sampled intentional silence in the new single-base fixture.
The PiP reference now checks the independently known second source pulse at
project1.27s, retaining every gain, silence, coverage and A/V assertion.

Final actual API36 UI/service1/1 passes190.676s: real picker, accessible source
handles, raw recreation, native Review/Apply, global frame27, exact Undo/Redo,
Remove/Undo, immutable destination review and background service. Independent
decode checks all51 frames with both original barcode clocks, top-right box/
alpha/border, global layers and81,600 stereo PCM frames. Review/timeline
scene2/ink1 and export scene3/ink2 meet8/14. Independent prepared PCM SHA256
`5c7ca64a586b43edd77f3a5e2a9ed01185af67171d70cb05eedaf1e596a01a8a`
matches; gain error<=0.080dB meets0.5dB, source/reference onset232000us agrees
and meets50ms nominal. Overlay carrier is absent; originals/resources pass.

Evidence: [`video-overlay/final/summary.json`](../app/build/reports/video-overlay/final/summary.json),
separate retained failures, APKs, exact472-input source manifest and actual ledger.
Final app SHA256:
`937F028F732C7A129830ACFFE9349B1AAF364BEE9B93B0FEF52813CC7E95915D`;
test:
`849BD9C5ECCDF8EFBF62B4EB28886AE98959CCEF8F507FD39CCE37E67E1DB044`.
No whole-suite pass is manufactured from these generations. Simultaneous
dissolve/PiP, overlay sound/four-audio, general video tracks, locks, physical/
long-media/second-API and full M4/release qualification remain open. No new
dependency, network/account/model permission, commit, release-signing or CI.

### Production fixed cross-dissolve (2026-11-04; bounded F08)

One reviewed0.2s/six-frame transition is now a stable adjacent-clip node.
It borrows three original frames on each side, preserves project duration/
global overlay clocks and retains the hard source-audio cut. Unsupported
handles, source/profile/topology changes reject explicitly; commands do not
silently delete or remap the transition. Add/Remove and history retain the
complete picture/audio/title/caption/PNG/music graph and selected identity.

The three engineers owned model/store, native approval/service and inspector
scopes; the coordinator owned actual workflow/oracles and serial validation.
Skills: F01/F08/F03/F64/F70/F74 with existing F35/visual primitives. Record18
protects exact `.v17`; content10 wraps complete older content. Approval8 binds
the full transition/native mapping/profile and existing image/font/cue/PCM
proofs, with metadata-only offline decoding. Older approvals retain their
non-transition behavior. Editor journal10/job4 are unchanged.

All paused-frame consumers dispatch through genuine native GPU capture before
acquiring any Media3 lease; mixed frames describe both original timestamps.
Legacy Media3 paths fail closed for transition graphs. Export remains RENDER
in the durable foreground service, with workspace/all-source pins, a verified
private encoded stage and the existing shared fresh-destination/alias/fsync/
readback/cancel/owned-cleanup guards. No Activity-owned exporter was added.

Initial host14/14 and debug pair pass; initial API36 data/widget14 pass but
actual UI fails: the new transition callback was accidentally nested in Merge.
The sibling callback fix adds an affected entry regression, which passes.
That run then hits a test-only assertion against command status rather than
the actual timeline identity. The corrected fixture checks the visible
two-source timeline description and its GPU pixels, not a weaker substitute.
Only affected selectors were rerun; these are not one invented final15 pass.

Final actual UI/service1/1 passes in208.154s: real Review/Apply, exact graph
and node identity across recreation/Undo/Redo, global frame18 preview, explicit
Remove/Undo, immutable destination review and background service export.
Independent decode verifies51 video frames/five mixtures and81,600 stereo PCM
frames. Review/timeline scene2 and ink0; export scene3 and ink2 meet unchanged
8/14 gates. The independent PCM hash matches; all source/music gain errors
are<=0.080dB against0.5dB, and source/reference onset232000us agrees within
the unchanged50ms nominal gate. All original hashes and native ownership pass.

Evidence: [`transition-production/final/summary.json`](../app/build/reports/transition-production/final/summary.json),
separate initial/callback generations, exact source manifests and device ledgers.
Final app SHA256:
`F19D65B261F507268D02D90BB988856CC50129CE93AE2B8D9AF4E5EC2DC43BF1`;
test:
`F1F07DCBA96C91EB510B080DEC52F729C5BBDB40C2A1251E1797F5A93439245C`.
Source profile remains upright1280x720CFR30, two distinct originals, NORMAL/
monotone requests and one fixed transition. Arbitrary duration, retimed
transitions, live PiP/four-audio, full M4, broad/physical/second-API and release
qualification remain open. No commit, release-signing, publishing or CI.

### Native dissolve existing editing graph (2026-11-04; verified prerequisite)

The approved native adapter now preserves the existing supported clip geometry/
basic color, landscape solid canvas, three ordered PNG layers, manual captions/
project title, source mute/gain and one music track/fades. Source transforms
precede linear-light dissolve; project-clock PNG, caption and title composition
follows it. The original silent and hard-cut-only factories keep their guards.
This frozen generation remains an unexposed capability, not a persistent
transition command or foreground-service/UI acceptance claim.

The codec and GPU engineers integrated their owned scopes; the coordinator
provided an independent complete-graph oracle. Skills: F08/F02/F22/F04/F19/
F25/F27/F28/F35/F64/F70/F74. The supported source profile remains upright
1280x720 CFR30, two distinct originals, NORMAL speed and monotone source
requests; unsupported data is rejected, not omitted.

Initial native attempts failed shader overload resolution for opaque external
sampler parameters, then an invalid external-texture cost query. Specialized
A/B helpers preserve the same sampling/math. Removing the redundant unsupported
query does not suppress errors: minimum sampler/uniform budgets, fully-bound
program validation and draw/error checks remain. No oracle or tolerance changed.

The initial combined host run passed35 tests; after the GL fix the affected
host9/9 and debug/test builds pass. Persisted XML contains those9, not a
claimed final combined36. Final API36 complete-graph native1/1 passes
in66.903s; one affected existing Media3 six-frame caption/layer check1/1 passes
in74.622s. All51 frames and81,600 stereo PCM frames are independently decoded.
Preview/export source errors2/3 meet8; ink errors0/2 meet14. Prepared PCM matches
independent SHA256
`b86d2a29faef85c87547cd4a43c74088185e9665cb965f9ff106f8d90ca33948`.
All measured source/music gains meet0.5dB; reference/output onset232000us
matches and meets the unchanged50ms nominal A/V gate. Originals and native
resource/pin ownership remain protected.

Evidence: [`platform-dissolve-editing/final/summary.json`](../app/build/reports/platform-dissolve-editing/final/summary.json),
including distinct failed runs, source manifest, APKs and actual ledgers.
App SHA256:
`0024FBEB98CE99760B2F3D64932D7D71DFFF20B37C9407884A5CAEB7973BBEAB`;
test:
`6DB6A336865E0F3E7695EA843F9ADA30A7C05FE95223083D1A839BD3590B8491`.
Production fixed-transition data, approvals, service and inspector integration
is now active; its results must be recorded separately. No full M4, broad
regression, second-API, physical/performance or release qualification follows.

### Native dissolve source-audio hard cuts (2026-11-04; unexposed capability)

Automatic continuation integrates the approved unchanged source-audio hard cuts
into the native prototype. The explicit `withHardCutAudio` factory accepts
qualified same-layout48kHz AAC-LC mono/stereo; the original silent constructor
still rejects AAC. Neutral NORMAL clips use exact baseline trim PCM, not the
extra visual handle frames, with immutable PCM/source/format/clock proof.
No audio crossfade, music, gain/retime, overlays or user transition UI is
qualified by this stage.

The retained codec engineer reused existing PCM/AAC/mux clocks, with the
coordinator's independent mono/stereo fixture. Skills: F35/F08/F64/F70/F74.
Source audio is decoded one source at a time before video decoders open;
AAC encoding/muxing follows video/GL release. Separate audio hooks enforce
ownership, while peak total decoders<=2 and encoders<=1 remain unchanged.

Initial native0/2 exposed missing production clock normalization in the new
driver: pinned Media3 subtracts declared encoder priming(2048 frames=42666us)
before muxing. The adapter now performs that same measured normalization;
native codec PTS/PCM and existing64ms end-padding,50ms A/V and complete-coverage
gates are unchanged. This retains82 AAC packets, with81,920 frames after priming
covering81,600 real frames plus320 framing padding. A later fixture incorrectly
expected the marker-only oracle to return its separate coverage-mode field.
The fixture now explicitly runs both existing independent checks; no coverage
assertion was removed.

Final host28/28, debug/test builds and API36 mono/stereo2/2 pass. Each output
independently decodes all51 video frames/five mixtures with RGB error2/8, all
81,600 PCM frames, and every original A/B/A marker within the unchanged50ms gate
(approximately42.7ms in these source fixtures). Exact independently concatenated
source PCM SHA256 matches the prepared proof. Two owned total decoders/one total
encoder peak; audio decoder/encoder each peak1 in disjoint stages. All codec/
GL/thread/extractor/source pins close, and originals stay unchanged.

Evidence: [`platform-dissolve-audio/final`](../app/build/reports/platform-dissolve-audio/final/),
including source manifest, distinct failed/corrected runs and native ledgers.
App SHA256:
`7B455ABFBE817EADE99B0B3C0F6928CF4487DCA90AA72A1F790F318381FB0514`;
test:
`636D32F77995ED7E2D1F979AD2A76984F8A043377E02E4A531C1D0C4A53BF3B2`.
No new dependency/schema or production Media3/UI/service behavior change.
No broad/dual-API/physical or full M4 qualification. Next automatic prerequisite
integrates the existing visual/PNG/title/caption/music primitives through this
adapter before any production transition is exposed.

### Approved native dissolve prototype: silent-video proof (2026-11-04)

After the public Media3 blockers below, the user explicitly approved a bounded
Android MediaCodec/OpenGL compositor spike, without external dependencies and
without changing the existing production renderer. Two engineers implemented
codec/ownership control and EGL/shader composition; the coordinator owned an
independent native fixture. Skills: F08/F02/F22/F70/F74.

The unexposed `PlatformDissolvePlan` binds the baseline proof, handle mapping and
versioned profile. This first profile is silent, neutral/upright landscape
1280x720CFR30, two distinct originals and monotone source requests, with no
caption/title/PNG/music or picture effects. Unsupported graphs reject; they
are not partially rendered as success. No project schema, production approval,
service mode or transition UI was added.

Exactly two owned MediaCodec video decoders are initialized once and reused,
including the third A clip. Target buffer PTS and actual SurfaceTexture timestamp
must match; only then does the shared EGL compositor decode BT.709 RGB to linear
light, blend normal-alpha weights and encode the result. Standalone paused-frame
capture reads actual GPU output, not a rendered-file shortcut. Export uses the
same shader/mapping/textures with canonical encoder timestamps and one encoder.
Private fresh-cache output, sync/hash verification, native release acknowledgement,
source pins and retained uncertainty keep protected originals/ownership intact.

Actual checks: host22/22 (mapping8, GL math6, plan/profile8), debug/test APK
builds, and one focused API36 native proof1/1 pass. Its first attempt passed
preview but the fixture used Android's noncanonical cache alias; the fixture now
provides a canonical test-owned output path without relaxing destination guards.
The corrected proof finishes in21.362s. No native timeout, oracle or tolerance
was extended/weakened.

Independent native proof verifies frame18's two original PTS(A700000/B200000us),
all51 decoded output frames/1.7s, all five non-endpoint mixtures, and encoded
packet PTS within1us. Measured maximum RGB error is2 codes for both preview and
export against the predeclared8-code gate. Exactly two owned video decoders and
one encoder peak; every decoder initializes once. Decoders/encoder, GL inputs/
textures/surfaces/contexts/callback thread and source pins are zero/closed after
acknowledgement. Nonempty destination reuse rejects unchanged, precancellation
allocates no live decoder, and original hashes remain exact.

Evidence: [`platform-dissolve/final`](../app/build/reports/platform-dissolve/final/),
including source hashes, host XML, actual GPU capture and native ledger.
App SHA256:
`126BED703B3F7051005C59269FDA669497E93C63BE36B87EA863B4CAA5E601D6`;
test:
`873C4EA1244967CFDD40CDD1290417478A0B21D9AB2226871FB257B7AA82E626`.
Output SHA256:
`2c89e8eb26d2095306f48961378ff8d503d5840a7de10b668e159c2a00440a7d`.

This closes only the silent-video capability spike. Existing Media3 limitations
remain factual; production source audio, overlays, durable transition models/
approvals, service execution and an editable transition inspector are not
qualified by this result. No second-API/physical/performance or full M4 pass.
Automatic continuation next integrates the already approved unchanged source
audio hard cuts using existing PCM/AAC clocks, before exposing a transition UI.

### Cross-dissolve prerequisite: blocked native capability (2026-11-04)

The user approved one visual0.2s/six-frame dissolve centered on adjacent1x
clips, using reviewed extra source handles, unchanged project duration/global
clocks and existing hard-cut source audio. Two engineers owned existing-engine
capability and pure mapping/independent oracle; the coordinator ran focused
mapping/build validation. Skills: F08/F02/F22/F01/F70/F74.

Delivered `CrossDissolveMapping` and eight host tests preserve the A/B/A
51-frame/1.7s sequence, exact source handle indices and six-frame window
[500000,700000)us. Five frames are genuine non-endpoint mixtures after the
zero-weight first transition frame. Unsupported adjacency/rates/short handles
reject explicitly. The streaming independent oracle retains linear-light
BT.709 normal-alpha expectations and an8-code RGB gate; it is compiled but
**not natively executed**. No production transition node, approval, UI or
service output interpretation was added.

The engine engineer stopped at concrete public-API blockers in pinned
Media3 1.11.1 rather than substituting approximate preview or changing the
oracle to manufacture a pass:

1. `MultipleInputVideoGraph` requires `DefaultVideoFrameProcessor.Factory`;
   it rejects the existing wrapped factory. Initialization/input registration/
   composed-texture registration use the same output color info. The default
   compositor shader samples unchanged RGB and uses source-alpha blending,
   yielding transfer-encoded SDR blending rather than the frozen linear-light
   oracle. `VideoCompositorSettings` exposes size/overlay settings, not a
   compositing-space hook.
2. `CompositionPlayer.Builder` enables video prewarming; its disable setter
   is package-private. `SequenceRenderersFactory.createSecondaryRenderer`
   creates secondary video renderers per lane. The strict two-simultaneous-
   decoder bound cannot be guaranteed through this public multisegment path.
   This is an API/control finding, not a measured physical resource failure.

Inspected bytecode anchors: graph constructor offset0 factory type check,
graph initialize@53/registerInput@64 color propagation, compositor
`glBlendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ONE_MINUS_SRC_ALPHA)`,
player builder constructor@85 prewarming and renderer factory@24 secondary
creation. Coordinator-verified AAR SHA256:
transformer `86CEF51C2B7602A1BACD0C172E24FDD562B4601B616B56F3A39BB85AE1B46218`;
effect `AACAF7D4CC410EE0E4FE731A1D1B156D22CE263A45BC6BF17A6DBD6F2182F0AB`.

Actual checks: host8/8, debug and Android-test APK assembly passed.
Shared native preview/export blend parity, real two-decoder bounds and output
oracle remain **blocked/unverified**, not passed or failed device checks.
Evidence: [`cross-dissolve/blocked-feasibility`](../app/build/reports/cross-dissolve/blocked-feasibility/).
App SHA256:
`47AE7413629FE738FB6D75CC9B7AE82F2423364D7F701935627E61864185FB38`;
test:
`0DB7CDA84F508F0CFA280733F23CDCE8EB1C9EC6599E5A75BE53B515A7B5494F`.
The APK contains unexposed mapping support, not an implemented dissolve.
No native/release pass is transferred from earlier editing APK generations.

Continuation required an explicit shared-compositor/resource-control architecture
decision; that approval and the subsequent silent native proof are recorded above.
Existing editing/export paths stay intact. Signing, release and CI are not this
blocker. Full F08/two-video M4/M5 remain incomplete.

### Manual cue Split and touching Merge (2026-11-04; bounded F31)

Automatic continuation adds **Split at cursor and project time** and **Merge
with next using a line break**. Split uses an explicit project-microsecond time
and collapsed user caret at an Android ICU grapheme boundary; it never infers
word timing. Left ID survives, right ID is allocated once, and both intervals
must remain visible/nonblank/within cue/text caps. Merge requires chronologically
adjacent touching intervals, keeps the left ID and inserts one explicit newline;
gaps are rejected rather than filled with newly visible text.

An implementation engineer and coordinator actual-control/native-history proof
used F31/F28/F25/F64. Commands stage through the existing whole-ledger review,
native candidate frame and atomic CaptionChange. Invalid actions retain raw
input and accepted graph. Shared style, unrelated cues/clip graph, current
subtitle import/SIDECAR guards, IME/caret/identity recovery and exact receipt
reconciliation remain intact. No schema, renderer or dependency change.

Focused checks: initial host10/11 exposed a fixture helper that invoked global
style propagation while intending only to move the caret. A caret-only fixture
copy preserves the deliberate mismatch; host11/11 then passes. Initial native
widget/actual-UI4/5 retained a widget fixture with two independently generated
project IDs. Its affected-only corrected rerun1/1 passes on unchanged app bytes.
No production behavior was weakened to satisfy either fixture.

Android ICU checks cover combining sequences, surrogate/emoji/ZWJ boundaries,
invalid selection, raw/IME recovery and staged-not-auto-applied behavior.
Actual controls split `e`+U+0301+`B` at caret2/project200000us, preserve the
stable right cue through recreation/Undo/Redo, then merge touching cues into
`e`+U+0301+newline+`B`. Both changes require complete native review; exact
graph/text/interval/selection history and original source hash hold.
This metadata/UI slice does not repeat the already separate burn-in campaign.

Evidence: [`caption-cue-operations/final`](../app/build/reports/caption-cue-operations/final/).
App SHA256:
`FDDCE7A1676107EF9E6149DDE2A29B8BD54E3DDC545D7F6EC632E0B34F20B0B7`;
primary actual-UI test:
`C105DBF36FA7F6CFA0E04F244C51C3DB05B5B933D0F08503C2CFF7105FFE7CD3`;
widget supplement:
`FCF0CF90830D90DC3939F64E5B40973E991432D03594196B75008E886B63FB00`.
No clean original full run, broad/second-API/physical or release qualification
is claimed. F31/M4 remain partial; arbitrary overlap/gap merge, mixed per-cue
styles, batch selection and automatic punctuation/timing are not delivered.

### Plain-text SRT/WebVTT exchange and durable sidecars (2026-11-04; bounded M4)

The user explicitly approved UTF-8/optional-BOM files<=256KiB, the existing
caption limits, blocking line/cue diagnostics for unsupported markup/VTT
settings/styles/regions/duplicate identifiers, and reviewed whole-ledger
replacement. Plain supported multiline/Unicode text is retained; empty or failed
parsing never clears accepted captions. Existing shared style is preserved.

Separate sidecar export contains text/times only and explicitly reports lost
style/geometry. Nearest-millisecond timestamps use ties-up rounding; collapsed
cues reject. Neither rounding nor export changes project microseconds.
Sidecars and burned-in MP4 remain distinct output choices.

Three engineers owned pure formats, durable service jobs and UI/journal
integration; the coordinator owned integration and actual file workflow proof.
Skills: F33/F28/F64/F68/F70. Record17/content9/render-approval7 remain; editor
journal10 protects exact `.v9`, while job journal4 protects exact `.v3`.
Request-bound import journals URI/flags/previous access before reading, keeps
stable imported cue IDs over recreation, and retains pending ownership.
Source accounting includes pending subtitle URIs and immutable sidecar graphs.

SIDECAR is a durable foreground-service job, not an Activity write. Immutable
approval binds complete content9, revision, format, exact UTF-8 text/hash and
rounding/loss receipt. It needs no video/audio/font decoding or render workspace.
Fresh empty seekable destinations, all-source/document aliases, used destinations,
owned grants, cancellation, fsync, exact byte/hash readback and checked cleanup
retain existing job safety. Cold unfinished jobs become INTERRUPTED, not resumed.
Missing media does not prevent valid metadata-only sidecar output.

Focused validation: host24/24 (formats15, payload6, import-state3). Initial device
work exposed an Android ICU regex incompatibility not seen on JVM: a literal
closing brace is now escaped. That run crashed and retained its pending fixture.
Only the identified test-owned session/project were recovered on the isolated
AVD, preserving byte-exact private/local copies; originals were untouched.
Subsequent native fixtures needed actual OS output-grant offers/owner-admin
bridges, a top-level JUnit widget method, and valid DocumentsProvider tree
ancestry so alias assertions reached production rather than OS rejection.

Results remain explicit split evidence: initial ICU-corrected18-case run9/18;
affected job/widget/UI run12/13; the remaining tree-alias fixture then passed1/1
on unchanged app bytes with a retained test-only supplement. All five journal,
eleven service, one new widget and one actual UI cases have focused passing
evidence; no clean single final18-case run is claimed.

Actual UI proof imports a BOM SRT through a real request-bound picker, requires
replacement review/native Apply, recreates pending state, retains style/Unicode/
cue IDs and verifies exact Undo/Redo. It then authors100500/200500us boundaries,
reviews the separate-file rounding/loss notice and backgrounds during service
export. Output bytes/hash exactly match immutable approval; independently checked
SRT times are101/201ms, while accepted project times remain100500/200500us.
Original video and subtitle hashes remain unchanged. VTT serialization/approval/
service boundaries share focused codec/core tests; no new video render campaign.

Evidence: [`subtitle-exchange/final`](../app/build/reports/subtitle-exchange/final/).
App SHA256:
`9A63D99174E80AA104798B28913BC4FD0D36D42E293A9FD1ECD23611E96AD5CB`;
primary actual-UI test:
`393885A3A9A871B3A6190ABA23243D10FB97182F381FCFC4E88EC8E5FD31EDDF`;
alias-fixture supplement:
`82AB80248A3649BAC7F5165E2FC26EACC186D32E3C2CDC72065E7D62CB59BAE0`.
No broad/dual-API/physical or release qualification; no commits/signing/publish.
F33/M4 remain partial for richer formats/whole-feature gates. Next automatic
slice: explicit caret+project-time cue Split and touching-cue newline Merge.

### Manual caption cue ledger and burn-in (2026-11-04; first bounded M4 slice)

The user explicitly approved32 manual non-overlapping project-clock cues,
256 UTF-16 units each/4096 total, one shared F25 basic style, and the stack
video → PNG → captions → existing title. Each end-exclusive interval must contain
at least one admitted output frame. The first slice delivers manual add/edit/
delete, style/timing, atomic history and burned-in video, not speech, inferred
timing, imported subtitle formats, word alignment or full M4.

Three engineers owned data/storage, shared native rendering, and Views/IME
integration; the coordinator owned integration and focused actual UI/output
proof. Skills: F28/F25/F01/F03/F64/F70/F74/F71 as applicable.
Record17 protects exact `.v16` bytes; content9 retains the immutable cue ledger
across every existing graph command/history path. Shortening operations reject
out-of-project cues. Journal9 stays unchanged; raw text/IME/times and original
operation/revision/cue IDs are separate Bundle state. Frozen old content codecs
and COPY cannot silently omit captions.

Approval7 binds every cue's text/style/font/layout/raster proof and complete
content9. Preflight lays out/rasterizes cues sequentially; runtime owns at most
one active caption bitmap/texture plus the existing title. Replacement, cleanup
and uncertain-release accounting stay checked. The same native GL path evaluates
end-exclusive global rounded-CFR30 frame-start time in preview/export. Legacy
title sampling and approvals1–6 remain unchanged without caption nodes.

Focused validation found and fixed two production integration gaps: the
replacement-kind rejection switch omitted CAPTIONS, and cue validation had been
incorrectly nested under an existing-title check. Initial host11/12 became
12/12 after independent caption validation. Initial native recovery5/widget3
passed, while the two renderer/UI cases failed: exact cue ends exposed NORMAL
source-PTS phase differences of1us, and one UI native seek stalled after capture.
Caption admission/frame choice/rendering now consistently use the canonical
global CFR frame-start clock, not source-phase-derived time. Affected-only
renderer/UI rerun2/2 passes; the earlier native10-case run remains8/10.
The seek-stall cause remains open; a passing rerun is not root-cause closure.

The six-frame native renderer proof checks unequal cue spans, gaps/off states,
PNG/caption/title order, actual preview/export glyphs, approval tampering,
source/font failures and zero owned text/graphic resources after close.
The separate actual-control workflow authors combining text, preserves invalid
raw timing over recreation, verifies exact graph/cue IDs/Undo/Redo, then
backgrounds during service export. Independent decode checks all12 frames:
cue1 only frames3–5, cue2 only9–11, with uncaptained gaps. Existing title/PNG/
timing/speed and original hashes remain exact.

Evidence: [`manual-captions/final`](../app/build/reports/manual-captions/final/).
Final app SHA256:
`DAA6588454ADC1F1C997E35C8C5A39DA57F8D1C64F067F34E1159E6908468FD2`;
test:
`CFEE8668AA7E265AB4C9306F7915E3ABD3E85F7E4C5ABD0FEA90CFC95D315462`.
Host12/12 and final renderer/UI2/2 belong to this generation; earlier recovery/
widget passes are not relabelled as a full current run. No broad/second-API,
physical/font matrix, release signing, publishing or CI campaign. F28/F31/M4
remain partial. Next candidate: bounded plain-text SRT/WebVTT exchange, with an
explicit encoding/markup/timestamp/style-loss contract before implementation.

### Bounded graphical timeline (2026-11-04; focused debug delivery)

Automatic continuation delivers a Views project ruler, source-labelled clip
blocks, direct global scrubbing, explicit anchored zoom/pan, accessible ruler/
clip nodes and secondary numeric Go. The existing clip list/frame-step
alternatives remain. Viewport/proposed seek are ephemeral Bundle state, never
pixel-derived project timing or content edits. No schema/dependency change.

An implementation engineer and coordinator native interaction proof used
F03/F01/F64. Seeks coalesce rather than rendering per pixel. Cross-clip seeks
durably navigate stable selection without history insertion, redo pruning or
content timestamp changes. Candidate position and exact shown-frame receipt
are distinct; generation/current-plan/revision checks reject stale completion.
Pending edits/append and immutable export approvals retain existing guards.
Only a current native receipt drives exact presented time. Zoom anchors the
playhead and never creates another model/navigation revision.

Host projection7/7 passes. Build validation corrected nullable accessibility
test-node access. Initial widget/native run was1/7: actual HALF-speed timeline
touch/zoom/recreation proof passed, but all six widgets shared a synthetic
retimed plan missing mandatory audio proof. The widget fixture now preserves
the same12-frame/project intervals with NORMAL structural ranges; the actual
native fixture still exercises HALF. Widget-only rerun6/6 passes on unchanged
application bytes and a retained test-only supplement. No assertions were
removed and no clean initial seven-case run is claimed.

The actual gesture seeks project frame9/time300000us in the third clip and
verifies source time500000us. An independent bitmap barcode reads original
source1/frame15, not merely the presentation receipt. Exact content/history/
cursor0/retained redo and original source hash remain unchanged. Zoom in/out
and recreation retain that current frame without another revision.

Evidence: [`sequence-timeline/final`](../app/build/reports/sequence-timeline/final/).
App SHA256:
`567EE2DDD6416AB110778227288791A2E0B4F64D603D8CFBE4C538B71B60B037`;
primary test:
`92B192AD7F7C4954DE2142147A64B01558AD25EDBA3C9C006F434EB62712989B`;
widget supplement:
`B84D5B526BAA165C363E84E4FEED8DFBB9E53E25E07B6D73D4111C7762B2D3C0`.
No new output interpretation was added, so this slice uses one direct native
navigation proof, not another export campaign. Thumbnails, waveforms, caches/
proxies, moving-preview parity and physical scrub-performance qualification
remain undelivered/unverified. F03/M2/M3 and later phases remain partial.

### Compatible Merge with next (2026-11-04; focused debug delivery)

Automatic continuation adds reviewed Merge with next only when clips share
one source, source-contiguous ranges, NORMAL speed and identical picture/sound.
It retains the left clip ID/start, extends its end to the right end, removes
the right and selects the left. Total duration, following placement, catalog/
grants, global title/music/PNG and all unrelated values stay exact.
Retimed merge is explicitly rejected: trim-edge interpolation/filtering makes
same-rate retimed clips not necessarily PCM-equivalent. No compressed joining,
new media engine, gap or format expansion is implied.

One implementation engineer plus coordinator actual-control/output work used
F01/F03/F64/F65/F70. Typed `MergeNextClip`/`MERGE`, record16 and exact `.v15`
protection reuse content8/approval6/journal9. Review binds original revision/
selection/both clip IDs/operation; accepted receipts reconcile before removed
right/source checks. Full native candidate, pins/reproof and exact Undo/Redo
selection preserve atomicity. Bundle recreation cannot propose a second merge
after success, and append/export guards retain native/source ownership.

One frozen debug APK pair passes host8/8 and API36 core6/widget5/actual UI1 =
12/12 without reruns. The real workflow reviews, recreates, Applies, checks exact
Undo/Redo and backgrounds during service export. Independent decode verifies
nine frames/300ms with source ordinals0,1,2,3,4,5,15,16,17 and14,400 mono
sample frames. Fixed legal title/PNG values and original hashes remain exact.

Evidence: [`segment-merge/final`](../app/build/reports/segment-merge/final/).
App SHA256:
`A7C7B3A3077288BDE9A4E911E7D5C94240EB5AEAE8E7D53B396BD50923FF342E`;
test:
`595188E025BF85F4EBCD6AB7ACC06A0F1D741CFC834E359ED87CB7DB6764B079`.
No broad/dual-API/physical or release qualification; no commits/signing/publish.
Next automatic F03 slice is a bounded graphical project ruler, clip blocks,
native-verified scrubbing and anchored zoom, not thumbnail/waveform caches.

### Second-video append (2026-11-04; focused debug delivery)

Automatic continuation adds request-bound SAF append of a **second qualified
local video**, not a wider renderer profile. The entire admitted source is
appended at the project end as a new selected NORMAL/neutral/unmuted clip.
Existing clips/settings, title/music/PNG/canvas and selection history remain.
Two-source/ten-clip/ten-second, audio-layout/SDR/codec/resource limits still
reject unsupported candidates; there is no silent source trim or quality fallback.

An implementation engineer and the coordinator's independent SAF/UI/native
proof used F01/F64/F65/F68/F70/F74/F71. Record15 preserves exact `.v14` bytes;
journal9 preserves exact `.v8` bytes and request/revision/source/clip identities,
pending URI/flags and previous grant ownership before access acquisition/probe.
Content8/approval6 remain compatible. Cancel/stale/failed work retains used or
uncertain sources; Undo history keeps appended-source access for exact Redo.
Full graph/source proof, native appended-frame review, receipt-first retry and
pinned reproof gate atomic Apply. Original media are never rewritten.

Focused checks: host8/8; initial core4/journal6/widget3 passed. The first UI
fixture hashed provider B before receiving a read offer; it now hashes its own
authored bytes before the actual OS offer. The next workflow reached completed
service output but the test's all-pixel36-bitmap decoder exceeded its existing
30s deadline. The oracle now streams all36 decoded frames, checking the same
source patches/metadata/PTS/bar geometry without converting every irrelevant
pixel or retaining full-resolution bitmaps. Deadline/tolerances are unchanged.

Corrected actual picker/recreation/Apply/Undo/Redo/background-service proof1/1
passes on unchanged application bytes. Independent output checks36 CFR frames/
1.2s: source A's six existing frames, then all30 appended B frames with90-degree
source orientation and expected Fit bars. Graph/IDs and both original hashes
stay exact; Undo retains B's durable grant. This fixture has no audio and is not
a new two-source AAC/long-media/provider/physical matrix. Initial14-case result
remains13/14; focused supplements are not relabelled as a clean full run.

Evidence: [`sequence-append/final`](../app/build/reports/sequence-append/final/).
App SHA256:
`23FBFA70676C13979514ADE178665C3B7F7DCF6DF95F73D90AC772788CE72D16`;
final test:
`4241DD326A9C4ABB3BA705AA0C44210D1686845D08D645998E8E1357BB6B6005`.
No broad/dual-API/physical or release qualification; no commits/signing/publish.
Next automatic F01 slice: Merge with next only for source-contiguous identical
NORMAL clips, avoiding retime PCM trim-edge equivalence assumptions.

### Selected source drag trim (2026-11-04; focused debug delivery)

The user explicitly approved selected-source trim with primary start/end
handles, unchanged selected ID/speed/picture/sound, gap-free downstream movement
and fixed global title/music/PNG times. Shortened edits reject if those intervals
no longer fit. One implementation engineer and the coordinator's independent
actual-control/native proof used F01/F03/F09/F64/F70.

Gestures reuse the accepted source proof's real frame timestamps and existing
retime video/audio admission to snap to supported boundaries. Numeric inputs
remain secondary milliseconds; invalid/off-grid raw values are retained, never
silently repaired into accepted content. Summaries use one decimal. Full graph
review and a native candidate frame inside the selected trim gate Apply.
No new frame/pitch/renderer policy was introduced.

Typed `TrimClip`/`TRIM_CLIP`, record14 and exact `.v13` preservation keep
content8/journal8/approval6. Receipt-first retry, source pins/reproof and exact
history retain project IDs, source catalog/grants and original bytes. Bundle
recovery keeps original revision/operation/ranges/raw fields/submitted state.

Focused checks: host8/8 and initial core4/widget3 passed. Build validation caught
a misplaced step-callback variable in the shared rail; the callback is now in
the step path, not drag. The actual workflow exposed Trim routing accidentally
nested inside Duplicate's click handler; it is now wired independently. A later
test-only recovery fixture tried editing disabled controls during geometry
loading; it now waits for the actual input's enabled state. Only affected
selectors were rerun, not a broad suite.

Final actual drag/raw-recreation/Apply/Undo/Redo/background-service proof1/1
passes. A real rail drag changes only the draft; exact valid source[300000,400000)
at HALF trims the initial2.2s project to400ms without touching overlay clocks.
Independent decoding verifies12 CFR frames with source ordinals
0,1,2,9,9,10,10,11,11,15,16,17 and19,200 mono frames. Full accepted graph,
selection, original video/PNG hashes and fixed legal title/PNG stay intact.

Evidence: [`segment-trim/final`](../app/build/reports/segment-trim/final/).
Final app SHA256:
`42DB04683DF2B321EAB81CF0C48BDA87B39ADBFEFC0D009748CD7D46FD2EFFA8`;
test:
`E0754AA59CC6A61277A5E01B49EBFE2DA78B26658C6999174D399DC97B8399B4`.
Earlier core/widget passes remain tied to their own application generation.
No clean final full run, second API, physical/performance or release
qualification is claimed. Next automatic M2 slice: request-bound append of one
second qualified local video within the existing two-source profile.

### Reviewed segment duplication (2026-11-04; focused debug delivery)

Automatic continuation adds Duplicate immediately after the selected segment.
The new clip gets one stable ID allocated at proposal creation and becomes
selected; source ID/range, speed, sound and picture copy exactly. Following
clips move gap-free. Global project-clock title/music/PNG are neither copied nor
moved, and the original source catalog/grants are shared, not reimported.
Existing10-clip/10-second limits and native admission still apply.

One implementation engineer plus independent coordinator UI/output work used
F01/F03/F64/F65/F70. Typed `DuplicateClip`/`DUPLICATE`, record13 and exact `.v12`
protection retain content8/journal8/approval6. Full graph/native candidate proof,
source pins/reproof and exact receipt-first retry protect atomic acknowledgement.
Bundle recovery retains original revision/operation/old/new IDs/submitted state;
recreation after success never stages a second copy.

One frozen debug APK pair passes host11/11 and API36 core8/widget5/actual UI1 =
14/14, with no failed reruns. Actual controls retain the proposal over recreation,
Apply, restore exact original selection/graph on Undo and the same new ID on
Redo, then background during service export. Independent decoding verifies all
18 CFR frames/600ms and28,800 mono frames. Original source-frame order is
0,1,2,6,6,7,7,8,8,6,6,7,7,8,8,15,16,17: the HALF-speed source interval is
duplicated, not the global overlays. Accepted graph and original hashes hold.

Evidence: [`segment-duplicate/final`](../app/build/reports/segment-duplicate/final/).
App SHA256:
`B05D843F2282B5C396CD076C498C42640AC3A8EB97BEFD1B1619CABE94970911`;
test:
`33D43EB65A6E432CFF0EA0F1B3C178E0B93844B06C1D81FEDA0839053DA992DA`.
No broad/dual-API/physical or release qualification; no commits/signing/publish.
Next unfinished sequence slice is selected-source trim; its ripple/overlay
policy must be explicit rather than inferred from the single-clip editor.

### Reviewed segment reordering (2026-11-04; focused debug delivery)

Automatic continuation adds explicit Move earlier/later with a reviewed
gap-free resulting order. One implementation engineer and the coordinator's
independent UI/output work used F01/F03/F64/F70. Total duration, selected stable
ID, source catalog/ranges, speed, sound and picture remain exact; only clip order
and integer project starts change. Global title/music/PNG times/order stay fixed.
Boundary/no-op, stale selection and malformed history/receipt moves reject.

Typed `MoveClip`/`MOVE`, record12 and exact `.v11` migration protection reuse
content8/journal8/approval6. Full-candidate source/native proof and reproof,
receipt-first retry and submitted Bundle recovery retain atomic history and
selection. Apply requires a native still of the moved selected clip in the
complete reviewed graph. Success recreation cannot stage another move.

Focused validation: host11/11 after replacing one Android-JSON-bound host plan
fixture with a pure frame-schedule check. The original host run was10/11; moved
plan/review assertions remain in Android coverage. Initial API36 checks were
13/14: core8, widget4 and actual UI1 passed; the added review fixture incorrectly
constructed a retimed plan without its required audio proof. The narrow wrapper
fixture now uses NORMAL structural ranges, while host/native UI still verify
HALF scheduling. Its affected-only rerun passed1/1 on unchanged application
bytes and a retained test-only supplement. No assertions/tolerances were removed.

Actual UI review/Apply/recreation/Undo/Redo/background-service output verifies
all12 CFR frames/400ms and19,200 mono sample frames. The expected original source
frame order is0,1,2,15,16,17,6,6,7,7,8,8, proving the moved HALF segment rather
than duration alone. Exact graph, fixed legal overlays and original hashes hold.

Evidence: [`segment-move/final`](../app/build/reports/segment-move/final/).
App SHA256:
`FF771F730FCE4D0A0871D2A9B8C0A2C533ACE29D263006960BE99BE9B23BDF6E`;
primary test:
`5C6B47D2A95034BD0046FA53ADA2542FFD2B5104C655383CE9D64A5F0BA3087B`;
review-fixture supplement:
`EED446A61443D3BD1B781AE347D846D333214771D76A9253388DB89AE1662BCF`.
The original native run is not called clean. No broad/second-API/physical or
release qualification. Next automatic F01 slice: selected Duplicate with one
stable new clip identity and the same original source.

### Reviewed Close gap deletion (2026-11-04; focused debug delivery)

The user explicitly approved selected deletion: close the gap, retain global
title/music/PNG times, reject if those intervals would exceed the shortened
project, select the next-right survivor(or previous at the end), and prevent
deleting the final segment. Two engineers implemented backend/persistence and
Views/routing; the coordinator owned focused actual-control/output validation.
Skills: F01/F03/F64/F65/F70.

`DeleteClip`/`DELETE` retains every survivor's stable ID, source range, speed,
sound and picture, recomputing only gap-free integer project starts. Source
catalog/grants stay referenced; history restores the exact original selection
and graph. Record11 preserves the exact prior `.v10` bytes; content8, journal8
and approval6 remain unchanged. Review/commit bind original revision, selection,
operation and survivor selection, with receipt-first retry, full-candidate
source/native proof, pins and reproof before atomic acknowledgement.

Grouped Delete opens an explicit Close gap review with durations/selection and
fixed-overlay warning. Apply needs a current full-graph native survivor still.
Bundle recovery keeps the original proposal/submitted state; recreating after
success cannot propose another deletion. Export remains in the segment panel.

On one frozen debug APK pair: host16/16, API36 core10/widget5/actual UI1 =
16/16 passed. Core coverage includes record11/.v10 migration, retained older
records, failed saves, exact retry, selection, illegal last deletion and invalid
fixed overlays. The actual workflow deletes a HALF-speed middle segment,
recreates, verifies exact Undo/Redo/selection and backgrounds during service
export. Independent decoding verifies six CFR frames/200ms with source ordinals
0,1,2,15,16,17 and9,600 mono sample frames. Fixed legal PNG/title values and
original video/PNG hashes stay unchanged. No failure/rerun was needed.

Evidence: [`segment-delete/final`](../app/build/reports/segment-delete/final/).
App SHA256:
`2D7864FDEC5643B322196732DE57B5A0D56336C8246BDC3ED487CB2222BAFDA7`;
test:
`72AFD0EAB1FA48653FF64C330F5EF97D057D6EAA474402C31D018C0133102341`.
Keep-gap rendering, final-empty projects, generalized trim/ripple, full F01/
M2/M3/N5, second-API and physical/release qualification are not delivered.
Automatic continuation next exposes reviewed Move earlier/later without
changing duration or global overlay times.

### Project music on sequences (2026-11-04; focused debug delivery)

Automatic continuation exposed the existing **one project-clock music track**
on sequential/retimed projects. An implementation engineer used F35/F64/F65/
F68/F70; the coordinator owned actual SAF/UI/output validation. The existing
Audio editor is reused in music-only mode: source-clip controls are absent,
and the narrow music review rejects clip-audio changes. Add/replace/relink/
remove, trim, placement, gain/fades, clipping diagnostics and real full-mix
audio-over-still Listen keep their existing bounded profile.

Request-bound music picker/context/URI grants and pending selection reuse the
durable journal. Full-graph review, native-still Apply, source accounting,
immutable operation/revision receipts, exact retry, Undo/Redo and raw Bundle
recovery retain every clip's timing/speed/sound/picture, PNG/title/canvas and
selection. There is no new schema, dependency, track count or rendering policy.

Focused checks: host5/5, initial core4/widget3 passed. The first UI fixture
edited controls before automatic pending-selection review finished; it was
corrected to wait for the real gain control's enabled state. The same application
then passed the actual request-bound picker/raw-invalid-recreation/Apply/
Undo/Redo/background-service workflow1/1. This test-only readiness correction
does not relabel the initial8-case run clean.

Independent source qualification, complete prepared-PCM hash and all12 video/
19,200 stereo frames verify the400ms NORMAL/HALF/NORMAL graph. Source gain error
is<=0.038127dB and music error0.058568dB against the0.5dB gate; the muted suffix
remains muted and global music is not retimed with the selected clip. Exact
graph plus source/music/PNG hashes stay intact. This is not a new long-A/V,
physical/provider, full audio/Unicode/visual or second-API qualification.

Evidence: [`sequence-music`](../app/build/reports/sequence-music/).
Final app SHA256:
`A4F07A8133ADDD781AD2360754AA3534D212C4C6BDA672D91DF72BC3DDB7FBC1`;
test:
`143B9FF2A9AA965F9E856C1318D0011BAAA6266A75B849AC603EB81508A7E465`.
No commits, release signing, publishing or CI work.

The next selected-deletion policy was subsequently explicitly approved and
implemented above; no Keep-gap renderer was assumed. Full M2/M3/M4/M5 remain
incomplete.

### Project title on sequences (2026-11-04; focused debug delivery)

After selected sound passed, automatic continuation delivered access to the
existing **one project-clock static title** on sequential/retimed projects.
An implementation engineer used F25/F03/F64/F70; the coordinator owned the
actual-control/native output proof. Existing title text/IME, interval, basic
style, geometry, font/fallback and overflow rules are reused. The title is
explicitly global, not linked to the selected clip. Add/edit/delete and exact
Undo/Redo retain all clips, selection, speed, source sound, PNGs, music and canvas
(with existing explicit default-canvas consent when needed).

New narrow sequence-title review/commit entry points preserve legacy one-clip
guards. Complete candidate font/layout/native-still proof gates Apply; immutable
revision/operation receipts and source reproof protect commit and exact retry.
Raw text, selections/composition, invalid times, original operation and consent
remain separate Bundle recovery state. No schema, renderer or dependency change.

Focused checks: host6/6; initial core4/widget3 passed. The first UI fixture used
the wrong creation flow and control type; it was corrected. The subsequent
actual workflow exposed a real export handoff race: restored segment panels
could start native preview while immutable export approval was pending.
Segment `externalBusy` now includes COPY/RENDER approvals, preventing this
competing session. The affected UI-only proof then passed1/1; core/widget passes
are not transferred to the changed final APK.

Final proof preserves exact combining text `H` + U+0301 + `H` and incomplete end
time over recreation, verifies the full accepted graph/selection and Undo/Redo,
then exports with the Activity backgrounded. Independent decoding checks12 CFR
frames/400ms, with title glyphs only in project interval[100000,300000)us
(frames3–8) and unchanged source/PNG hashes. This is a focused title interval/
graph proof, not another Unicode/device/physical matrix or multiple text layers.

Evidence: [`sequence-title`](../app/build/reports/sequence-title/).
Final app SHA256:
`00A259370B0CCD82D46D7504C59866ED0F94FAE0940F79698B53DB4014B960C0`;
test:
`49BCCB8F82982513688AC125713BCE02E63C093F83E94C647A49AF1F74D8FFAB`.
No broad regression, dual-API, N5, release-signing or CI check ran.
Next automatic package: existing one-music editor access on complete sequences.

### Selected-segment source sound (2026-11-04; focused debug delivery)

A backend engineer and a Views/integration engineer used F35/F03/F64/F70;
the coordinator owned the independent UI/output oracle and serial validation.
Selected source On/Muted and gain(-60..+12dB) now work on complete sequential/
retimed graphs. Music, other clips, picture, PNG/title, canvas and timing stay
unchanged. Grouped radio/slider controls expose exact gain only as a secondary
option. The existing clipping policy is unchanged: warned metadata may save,
but clipping blocks Listen/export. Listen is real full-sequence audio over a
native still, explicitly not moving-video parity.

The new selected-only store boundary reuses `AudioChange`, `AudioReview`, full
mix analysis, revision/selection checks, receipt-first acknowledgement recovery,
source pins and complete-candidate reproof. Legacy single-clip APIs and current
record/content/journal/approval schemas are unchanged. Raw invalid gain and
original operation/revision/selection survive Activity Bundle recreation;
no new cold-process journal claim is made.

Focused evidence under [`selected-sound`](../app/build/reports/selected-sound/):
host12/12 passed; initial core5/widget5 passed on their own APK pair. The initial
UI case failed before entering the inspector when the existing segment preview
produced no image. A same-application retry passed that point; cause is open,
not silently fixed by a rerun. Two later UI attempts exposed test-only defects:
a second native planner competed with the live preview, and an independent
oracle multiplied microseconds using32-bit arithmetic. Those test fixtures were
corrected; no timeouts or assertions were weakened.

Final UI/audition/Undo/Redo/recreation/background-service test1/1 passed.
Independent source-qualified stereo input, complete prepared-PCM hash and all
12 video/19,200 stereo output frames verify the400ms NORMAL/HALF/NORMAL graph.
The selected middle uses-6dB; neighbours remain untouched/muted as seeded.
Measured gain errors were at most0.038127dB(source) and0.058568dB(music), within
the existing0.5dB gate. The muted suffix's source carriers stay below the
100-code detector threshold; project-clock music remains audible. Video/music/
PNG hashes and accepted full graph remain unchanged except selected audio.

Final APK SHA256:
`9C2961A15E88A2B95A5A4F393821D5FF3351C7EEB1B373615D3A13C081002397`;
test:
`62973D0D55A973C64B2C3675C1D7C381F579D8832FFD24862D41F677BF146D3A`.
Core/widget passes are not relabelled as a clean final-generation11-case run.
Broad/second-API/physical/release/CI checks were not run. F35/M3 remain partial.
The user authorized automatic dependency-ready continuation; next is exposing
the existing single project-clock title on multi-segment projects, not multiple
titles, captions or a new rendering engine.

### Selected-segment picture controls (2026-11-04; focused debug delivery)

A backend/recovery engineer and a Views engineer implemented the selected-picture
slice; the coordinator owned routing, integration, the focused UI/export proof
and evidence. Skills used: F04/F19/F03/F64, with F70 for backend render review.

- The selected stable clip ID owns crop, quarter-turn rotation, independent
  mirrors, Fit/Fill, position/scale and exposure/contrast/saturation. The complete
  candidate retains other clips, source/project ranges, speed/audio, PNG assets
  and ordering, title and music. Existing explicit canvas values never change.
- For a project without an explicit canvas, the user approved reusing the
  existing Landscape (16:9), black-canvas confirmation. Consent is separate from
  Apply; only the reviewed, explicitly consented command adopts the canvas.
  One Undo restores both the picture and the original null canvas. No silent
  adoption, arbitrary canvas editor or global picture application was added.
- `SelectedPictureReview` retains revision, selection, operation and consent.
  Review proves the complete graph and a frame in the selected project interval;
  Apply requires its current native candidate frame. Commit rechecks sources,
  pins and the exact proposal. Accepted receipts reconcile before media access,
  including a save whose journal acknowledgement failed.
- Existing record10/content8/journal8/approval6 contracts are reused without a
  migration or schema bump. Legacy single-clip review guards remain intact.
  COPY still cannot omit accepted rendered content.
- A grouped Picture/Graphics entry opens the existing Picture/Adjust controls.
  Canvas and Compare are not exposed in this selected-only inspector. Sliders,
  presets, radio choices and secondary exact inputs are retained; summaries use
  one decimal, and the screen shares existing system-bar/cutout/IME insets.
  Incomplete text, original revision/selection/operation and consent survive
  Activity Bundle recreation and failed-Apply retry, without becoming accepted
  project data. No new cold-journal/process-kill guarantee is claimed.
- The focused UI test exposed a real recovery defect: restored invalid input
  had no source dimensions, preventing subsequent valid numeric input from
  becoming a reviewable candidate. Geometry is now reloaded from the complete
  accepted plan without rebasing or discarding the retained draft.

Verification is deliberately small and generation-specific:

| Generation/check | Actual result |
|---|---|
| Initial API36 selector: core4, widgets5, UI1 | 8/10 passed; one accessibility-root fixture failure and the geometry-recovery defect above. Raw failures retained. |
| Affected two-case rerun | Canvas-decline case passed. UI reached all graph/pixel/hash assertions but failed its ledger's obsolete audio-only serializer; changed that test to the full graphic-content codec. |
| Corrected UI-only rerun, before copy/inset polish | 1/1 passed; application `04ECE6F4…`, test `679A7F75…`. Archived separately. |
| Final debug generation | 15/15 targeted host tests, debug/test APK build and the actual UI/service-export test1/1 passed. Earlier core/widget passes are not relabelled as a final-generation full run. |

The final UI proof seeds a short qualified three-segment graph, authors the
selected picture through actual controls, retains invalid text over recreation,
checks exact Undo/Redo and the complete accepted graph, then backgrounds the
Activity during durable service export. Independent decoding verifies all12 CFR
frames/400ms: unchanged neighbours and selected middle frames3–8, including
half-speed timing, 90-degree rotation, mirror, scale and exposure. Native preview
and output color patches match the independent reference within8 RGB codes.
PNG/title remain in the graph; original video/PNG hashes remain unchanged.
Non-null music/audio preservation is covered by targeted model tests, not a new
native audio campaign.

Final evidence: [`selected-picture/final`](../app/build/reports/selected-picture/final/),
including raw output, unit XML, APKs, a314-file app-source hash manifest and the
generation-linked native ledger. Application SHA256:
`24C7EBBCFC7A1F0852E301AF59A2735BA505A5EA1C11D5071DA2BB2795FF779B`;
test SHA256:
`15C5CDDBCF014E16DB37ADE130342550ABAFBADCAFA46A576E131098671ECDC4`.
The final window capture shows safe-area layout and one-decimal summaries but
preceded the native image's window draw; it is not presented-window parity
evidence. The separate native bitmap/output pixel assertions passed.

No full regression, second API, stress/recovery matrix, physical qualification,
release signing, CI or publishing was performed. F04/F19/M3 remain partial.
Next suggested package: selected-segment source mute/gain using the existing
audio model, preserving project-clock music and overlays.

### Local PNG graphic overlays (2026-11-03; focused debug delivery)

The user-approved first graphic slice supports **three static local PNG
layers**, each <=1024px per side and4MiB encoded. The stack is video, ordered
PNG layers, then the existing title. Project-clock intervals initially copy
the selected segment; Split/Speed keep those times and reject invalid shortened
projects. This is not a full track graph, sticker catalogue or animation tool.

- Bounded PNG preflight precedes raster allocation. Normal alpha, aspect-
  preserving size, normalized position, quarter-turn rotation and opacity
  share the same geometry/render proof in preview/export. Unsupported animated/
  color variants and changed/unreadable sources fail explicitly.
- Record10/content8 and journal8 preserve prior `.v9`/`.v7` bytes. Graphic
  commands/reorder/visibility/delete are reversible. Hidden/zero-opacity
  sources remain in current/history/pending/job reference accounting.
  Approval6 binds the complete graph plus encoded/decoded image fingerprints;
  COPY cannot silently omit graphics. Service ownership and AV limits remain.
- Views provide a labelled layer list, grouped show/hide/order/delete actions,
  position presets, sliders, one-decimal timing and explicit import-rights
  confirmation. Dedicated request-bound SAF results journal the URI before
  grant acquisition/probing. Review requires a real candidate frame; Apply
  acknowledges durable state, with exact retry after journal-ack failure.
  A recovered raw draft retains its original expected revision.
- Targeted host coverage:22 initial cases passed, three JSON-boundary cases
  were corrected to pure host checks and passed on focused rerun (25 distinct
  cases). Native renderer1, storage4 and journal3 passed on the first feature
  build. The actual picker/consent/two-layer/order/hide/undo/reopen/service
  workflow then passed1/1 after fixing test-only OS-grant/focus fixtures; its
  output was independently decoded as30 CFR frames.
- The renderer fixture covers6 frames/200ms, three RGBA PNGs, opacity0/.5/1,
  order/visibility/timing and title-on-top. Preview/output RGB tolerances are
  8/14 codes; parity16. Changed zero-opacity originals block preview/export,
  leave the destination empty and retain grants; image resources settle to0.

Evidence and the debug APK are under `app/build/reports/graphics-overlays/`.
The final debug build includes the subsequent small stale-draft revision guard.
Its attempted UI repeat was interrupted by emulator/ADB termination and is
**unverified**, not a passing final-generation device check. Earlier passes
remain tied to their own builds. No broad regression, dual-API sweep, stress
matrix, lint campaign, physical qualification or release work was performed.
Full F02/F22/F27 remain partial; no image/video PiP, locks, multiple text tracks,
advanced blending, arbitrary image formats or bundled branding stickers.

Follow-up delivered above: selected-segment picture controls using the existing
transform/color model, rather than another hardening campaign.

### Selected-segment constant speed (2026-11-03; bounded debug subset)

Implemented by a data/recovery engineer, media engineer and integration/Views/
QA coordinator using F09/F01/F03/F35/F64/F65/F69/F70/F71/F74.
The user explicitly approved **0.5x / 1x / 2x**, gap-free movement of following
clips, natural source-audio pitch change and unchanged project-clock title/
music times. Invalid shortened title/music ranges, fractional structural
boundaries and existing profile/resource-cap violations reject before saving.
There is no silent timing rounding, trimming, pitch preservation, optical flow,
curve editor, source modification or new dependency.

- `ClipSpeed` stores canonical rational source/project rates. Output durations
  use checked exact integer arithmetic; arbitrary sampling uses documented
  floor mapping, while structural Split requires an exact source boundary.
  Split inherits speed into both children and retains duration/downstream
  positions. SetSpeed preserves IDs/selection and creates one reversible entry.
- Record9/content7 and journal7 preserve exact `.v8` project and `.v6` journal
  copies. Legacy codecs reject non-normal speed rather than omit it. Native
  reproof, revision/selection binding, failed saves and accepted-retry-before-
  media-access follow the existing review/commit contract. Metadata-only
  undo/redo and pending-rate recovery do not require readable source media.
- Retimed graphs require rendered export and cannot enter legacy one-clip
  inspectors/copy. Approval5 binds content7, cadence and prepared-audio proof;
  NORMAL retains legacy approval/fingerprint meanings. Execution remains
  owned by the durable foreground service with protected source leases.
- Existing Media3 1.11.1 native speed and a bounded shared GL cadence stage
  produce source-frame hold/drop, not motion interpolation. Source ordinal is
  `start + floor(outputOrdinal * numerator / denominator)`. Both native paused
  images and independently decoded output must match the admitted schedule.
- Source sound uses the shared global 48-kHz sample clock before gain/mixing:
  NORMAL preserves existing samples, HALF uses linear interpolation, DOUBLE
  uses a normalized symmetric 17-tap Hann-windowed sinc filter (cutoff0.225
  cycles/input sample), zero-phase lookup and bounded trim-interior edge
  extension. No extra whole retimed PCM array is retained. Music is not sped.
- Views provide grouped Split/Speed actions, three radio choices, before/after
  one-decimal durations and an explicit pitch/timing notice. Exact details are
  secondary. Reviewed Apply requires an actual candidate frame; accepted cold
  retry can acknowledge without native access. Pending edits require discard
  before navigation/history/export. Speed is visible on each segment row.

**Important native fixes:** repeated-frame seeks distinguish the source decode
anchor from the exact output target; callback epochs are stamped at submission
and stale post-flush notifications cannot enter the presentation FIFO.
Teardown closes admission, acknowledges graph flush, queues native stop and
awaits a real shared-playback-thread FIFO barrier off both loopers before
release. This avoids doing slow decoder surface rebinding inside Media3's
500-ms release window. The 120-second operating limit and 5-second frame/
cleanup acknowledgement bounds were not raised. Cleanup has its own existing
5-second budget even when operating time is exhausted; the original timeout
remains a failure. Unacknowledged cleanup still preserves pins/workspace.
Host expired-budget and native actual-frame cancellation/later-admission
regressions pass; exact native120-second fault injection is not qualified.

**Evidence:** `app/build/reports/segment-speed/final/summary.json` records exact
source/APK/test-supplement identities. Application SHA-256:
`F86B24629984E689789C17A64A8D497A5AAE8F61567820B4F8768FBA22080141`.
Host **203/203**, debug builds and current lint **0 errors / 90 warnings** pass.
The initial283-input manifest and explicit test-only audio/capture supplements
are retained; no historical APK passes are transferred.

| Bounded functional proof | API29 | API36 |
|---|---:|---:|
| Plain and picture-adjusted selected-middle speed fixtures, paused/export frames at HALF/NORMAL/DOUBLE | 48/30/21 each | 48/30/21 each |
| HALF then Split, actual paused and decoded export frames | 102/102 | 102/102 |
| Stereo PCM coverage at HALF/NORMAL/DOUBLE | 115200/57600/28800 | 115200/57600/28800 |
| Maximum common A/V offset / gain error | 34000us / 0.096225dB | 34000us / 0.096225dB |
| Actual UI radio/review/apply/undo/reopen/service output | 60 video / 96000 mono PCM | 60 video / 96000 mono PCM |
| Actual process-kill accepted/pending speed recovery | 1 cycle | 1 cycle |
| Native light/dark,100/200%,portrait/landscape capture configurations | 8 | 8 |

These are emulator **SwiftShader GLES3** proofs, not physical-device or
real-time performance qualification. Native PNGs verify centered source
images, grouped Speed/Split controls, >=48dp targets, nonoverlap and scroll
reachability. Both force-stops preserve exact record/journal bytes, HALF plus
Split/history/navigation and pending NORMAL identity, with unchanged sources.
Peak tracked PCM in the short audio fixtures is3107840B; blocks remain4096.
This does not refresh the whole maximum-resource/ENOSPC qualification.

Audio fixtures are independently source-qualified **before** retiming:
all four final source A/V offsets are0us on both APIs, below the1ms admission
gate. Source-only native priming is measured to author the aligned input;
rendered output is never used to calibrate it. Original misaligned-source
75ms and660Hz crosstalk failures remain retained. Isolated existing F35
2350/3125Hz carriers preserve placement/trim/gain/fades and the50ms gate;
source-only negative projections are checked before rendering. Production
audio was not shifted. Retiming can amplify an input's pre-existing sync error;
this tool does not repair incorrectly authored sources.

**Broader native stability is still open; do not call either full run clean.**

| Retained check | Result and boundary |
|---|---|
| API29 full selection on final app/audio-supplement pair | **96/97**; one legacy foreground stereo export returned explicit FAILED/Muxer error. Its subsequent predeclared focused diagnostic passes1/1; original cause was not retained in the long-run ring buffer and remains unresolved. |
| API36 full primary regression selection | **93/94**; NORMAL rotation270 export duplicated source frame19 instead of20 at output17. Source frame20 exists independently; no speed sampler is active on this path. |
| Paired rotation controls | Baseline1/1 and current1/1 pass unchanged assertions on the same software backend. Elementary payload, codec/timing/rotation boxes match; regenerated container creation timestamps differ. This is not proof of cause or closure. |
| Earlier API36 host-GPU batch | The120s operating limit was reached during a NORMAL multi-source paused batch. Its cleanup-budget cascade was fixed; physical/host-GPU throughput remains unqualified. |

All scoped speed fixtures pass, but these broader failures remain technical
engineering gates, not N5/signing gates. No speculative normal-renderer
rewrite or weaker assertions were introduced to erase them. **Next package:
normal-path frame fidelity/stereo stability**, retaining muxer cause chains
and per-stage source/video/AAC ledgers under a reproducible backend/load
profile. Local graphics/layers remain next in the user queue after that
technical gate. Curves, arbitrary rates, pitch-preserved sound, stickers,
multiple editable layers and full F09/M3 completion are not delivered.

Physical/provider/thermal/long-source checks are unverified. N5 release,
signing, distribution approval and hosted CI remain separate/non-blocking.
No commit, signing credentials, release signing, publishing or deployment
was performed.

### Selected-segment navigation and Split (2026-11-03)

The user prioritized selected-segment editing before speed and local graphics.
This package exposes only durable segment selection, frame stepping, reviewed
duration-preserving Split, undo/redo and whole-graph rendered export. Speed,
stickers and general simultaneous visual layers are not implemented.

- Record8/content6 separates durable navigation from content history.
  `SelectClip` increments the revision/receipt but does not change content
  timestamps, insert history, move its cursor or prune redo. Undo/redo restore
  the edit entry's selection. Earlier record decoders remain strict and changed
  writes preserve exact `.v7` bytes.
- Journal6 preserves pending Split raw text, expected revision, selected clip,
  operation ID and allocated right ID. Invalid/blank input remains recoverable;
  changed schema5 writes preserve exact `.v5` journal bytes. Saved-model but
  failed-journal acknowledgement is explicit and exact retry reconciles the
  accepted receipt before source/native revalidation.
- Split retains the left ID, selects the new right ID and preserves duration,
  downstream placement, picture/audio values and project-clock title/music.
  Native frame-grid reproof and full candidate admission precede acceptance;
  endpoints, stale revisions, unsupported candidates and clip11 reject.
- The Views panel routes multi-clip projects before legacy one-clip getters.
  A generation/revision/selection-bound actual paused image gates Split.
  Pending drafts require explicit discard before navigation/history/back.
  Unsupported multi-clip inspectors/trim/relink stay hidden, not fake-enabled.
  COPY cannot silently flatten a multi-clip graph.
- Acceptance exposed a real Media3 seek/EOS stall at a first interior
  33,333-us split. The shared composition adapter now coalesces only adjacent,
  source-contiguous spans with identical effective picture settings into one
  native video item. Saved clips, identities, frame schedules, fingerprints
  and independently evaluated audio remain separate and unchanged. Different
  sources, discontinuities and picture settings remain native boundaries.
  This is shared preview/export normalization, not rounded edit timing or an
  encoded-export preview fallback.

Primary summaries use one-decimal seconds, with admitted frame counts keeping
a one-frame / 0.0-second segment distinguishable. Integer microseconds, raw
input and full review details remain secondary, not lost or rounded in storage.
The centered image and grouped actions retain the existing design. A stale
progress label is cleared only when it is still the exact transient label;
errors are not hidden.

**Bounded debug subset verified.** Evidence and machine-readable provenance
are under `app/build/reports/selected-segments/final/`.

| Current check | API29 | API36 |
|---|---:|---:|
| Selected native storage/frame/UI/audio/service cases, same primary pair | 78/78 | 78/78 |
| First-interior-split actual paused frames / decoded export frames | 51 / 51 | 51 / 51 |
| Source identities / maximum native PTS error | A frames 3..53 / 0 us | A frames 3..53 / 0 us |
| Actual UI-authored split/M3 service output frames / stereo PCM frames | 51 / 81,600 | 51 / 81,600 |
| Title-visible frames / A/V markers / gain-fade windows | 45 / 6 / 8 | 45 / 6 / 8 |
| Maximum common A/V offset / codec gain-fade error | 42,000 us / 0.272687 dB | 42,000 us / 0.272687 dB |
| Actual process force-stop navigation/pending-draft cycles | 1 | 1 |
| Distinct final native visual configurations, corrected test-only supplement | 8/8 | 8/8 |

Host tests pass **178/178**, with zero failures/errors/skips; debug application/
test builds and current debug lint pass (**0 errors / 88 warnings**).
`SegmentBackendRecoveryTest` includes a loop over original project versions
1..7 into record8, exact recovery copies and unchanged content6. Native
write-denial, corrupt/newer data, navigation/history/redo and accepted-retry
tests remain explicit. Actual force-stops preserve exact record/journal bytes,
revision2/history1/cursor1, selection, raw `"-"` and operation/right IDs, plus
source hashes. These are one-cycle checks, not ten-cycle N5 requalification.

The analytic split is project33333/source133333 us within source
`[100000,1800000)`: one left frame and fifty right frames, duration1.7 seconds.
The UI proof uses actual import/M3 authoring, Split, navigation/history/reopen,
reviewed destination and foreground-service output. Its independent oracle
checks every frame, seam, geometry/color/title, complete audio clock,
gain/fades, original hashes and checked workspace/output cleanup. Existing
A/B/A, orientations, mono/stereo clocks, source-alias and multi-source service
pin regressions are in the same 78-case selection.

The application SHA-256 is
`3A74B2615EEF48BB5EF89BB92E063286FC218048731661935BF09158934B25A7`;
the primary test APK is
`5476C8555D4A2CCDEE9C72E042393CC0FC965259BC7197855EA810B49B5A812E`.
Both 78-case runs and real cold cycles use that same pair. The final visual
supplement uses unchanged application bytes and test APK
`AC05422D709EC5D44C696A7782281B3D908A3098E5C53E3847E05387F978E168`.
Only two Android-test files differ from the 265-input primary manifest.
Earlier failed native/capture generations remain retained, not relabeled clean.

Visual capture checks real resource bits, window orientation, system font
scales1.0/2.0, centered native images, >=48dp targets, nonoverlap, unclipped
text and scroll reachability. AppCompat night/orientation enforcement is
**test harness setup**, not a product theme switch or physical/system-night
qualification. The harness was corrected for padded viewport scrolling and
stale delegate configuration across the import pause/resume; it no longer
mistakes requested dark for actual light. Native PNGs and before/after
configuration/bounds ledgers are retained.

| Gate track | Status |
|---|---|
| Current debug package engineering | Passed only for the checks above |
| Physical/provider/thermal/sustained performance | Unverified; owner/device qualification remains separate |
| Signing, clean release provenance, external approval, hosted CI | Deferred/non-blocking; no release authorization inferred |
| Next internal engineering | One reviewed selected-segment speed slice, then local graphics/layers |

Speed ratios, downstream timing, audio pitch and overlay/layer ownership still
need explicit contracts. One existing project-clock title is not segment text
anchoring or multiple editable layers. No whole-F01/F03/F25/F35/M3, maximum
resource-envelope refresh or N5 release claim follows. No commit, release
signing, publishing, deployment or CI was performed.

### Staged M3 resource-envelope hardening (2026-11-02)

This package hardens and measures the **existing** accepted profile. It does
not expand source/project duration, codecs, channels, layers or schemas, add
caches/proxies, or claim physical-device performance.

- Planning now participates in native session admission. Validated nested
  ownership supports export/audition/preview reproof without self-deadlock;
  competing work is rejected explicitly. Title/engine work stays inside its
  admitted lifetime.
- `SequenceRenderTrace` supplies immutable current/high-water counters and
  optional callbacks outside locks, without retained event history or user
  text. A single scoped job attachment can observe the real service worker
  after durable submission and before foreground-service start.
- Resource counters describe acknowledged application ownership: session,
  original descriptors, decoder/extractor, engine owner, audition track/input,
  workspace file and destination descriptor. PCM payload is not GC reclamation;
  sampled heap/PSS is not opaque driver memory or a physical-device budget.
  `workspacePinned` means the actual render-session pin. Source-grant leases
  are checked independently through production source-usage accounting.
- Per-source/aggregate admission rejects oversized inputs before PCM/output
  work. Source snapshots, workspace/stage/output and processing-block counters
  record actual allocation/write/stat checkpoints, not only proposed sizes.
- Decoder/owner shutdown and audition Close retain uncertain ownership rather
  than releasing pins/session early. Audition cleanup covers acquisition
  failures and acknowledges owner-thread settlement. Destination-copy loops
  now observe cancellation between partial writes.

The stress graph uses two full ten-second **stereo** video assets, ten
alternating one-second clips (A `[100000,1100000)`, B `[200000,1200000)`),
and 9.984-second stereo music placed at 16000 us. Music is AAC-block-aligned
at 479,232 input frames and uses distinguishable 2350/3125-Hz carriers.
Source gains are -6/-9 dB, music -12 dB with 600-ms fades. Whole video duration
is authoritative; its genuine AAC tail is checked separately, not replaced
with a guessed source duration.

**Current-generation checks:** 158/158 host tests, debug builds and lint pass
(0 errors / 88 warnings). API29's final selection passes **14/14 clean**:
four admission tests, three envelope tests, six existing native audio/audition
regressions and the actual offline UI-to-service workflow. API36 covers those
same 14 distinct cases in retained focused runs; its initial 5/7 and subsequent
oracle failure are not relabeled clean. The final corrected maximum case
passes 1/1 on the same final application/test pair used for API29.

| Measured stress result | API29 | API36 |
|---|---:|---:|
| Independently decoded frames / cuts | 300 / 9 | 300 / 9 |
| Complete stereo project PCM frames | 480,000 | 480,000 |
| Markers / gain-fade windows | 42 / 43 | 42 / 43 |
| Maximum placement / common A/V offset | 0 / 42,001 us | 0 / 42,001 us |
| Maximum codec gain/fade error | <=0.090534 dB | <=0.090534 dB |
| Peak tracked PCM payload | 7,711,744 B | 7,715,840 B |
| Maximum processing block | 4,096 frames | 4,096 frames |
| Peak source snapshots | 953,621 B | 954,338 B |
| Peak workspace / encoded stage | 3,374,255 / 500,393 B | 3,374,972 / 500,393 B |
| Destination bytes written | 429,884 B | 420,228 B |
| Sampled peak app Java heap / PSS | 18,078,976 B / 77,586 KiB | 19,495,504 B / 89,166 KiB |
| Live resources after completion / session pin | 0 / false | 0 / false |

The PCM ceiling **7,811,072 B**, 4096-frame block, 64-MiB workspace and
32-MiB stage/output bounds are asserted. Separate bounded padded-file tests
reject **16 MiB + 1 B** per source and **28 MiB + 1 B** aggregate before PCM
or destination work. The low-entropy fixture does not approach the stage/output
byte ceilings; this is not full-entropy or every-cap-combination qualification.
The numerical gates stay at PTS <=1 us, placement <=33,334 us, common A/V
<=50,000 us and gain/fades <=0.5 dB. Original hashes and verified cleanup pass.

Cancellation is exercised against actual service-owned **PCM and ENCODE**
work. Terminal CANCELLED (never COMPLETE), settled worker, zero tracked
resources, unpinned session, removed owned workspace/output and independently
released source-use leases are checked. Forced native/descriptor release
failure, shutdown refusal/interrupted join, cancellation during partial
OUTPUT_COPY, actual stage/workspace exhaustion/ENOSPC and provider deletion
refusal remain unverified fault paths, not passed gates.

Evidence and exact APK/source/document hashes are under
`app/build/reports/m3-resource-envelope/final/`. Earlier failures are retained:
a test used an incorrect provider authority, and its first A/V oracle added
nearest-video-frame quantization to a subframe event. The corrected oracle
uses actual decoded video PTS plus the fixture's predetermined subframe offset;
it retains raw anchor/old distance, counts the source AAC delay, and changes no
fixture, codec clock or threshold.

Physical audio routes/audibility, thermal/sustained throughput, broader
providers and larger/longer profiles remain unverified. No release/signing,
commit, publication, deployment or CI was performed. Next is bounded resource
failure-path qualification (partial output copy and uncertain release), not an
automatic M4/profile expansion.

### Staged M3 offline UI-to-service workflow (2026-11-02)

The missing next piece was successful **UI-driven integration**, not another
renderer, schema, title or mixer implementation. Earlier editor tests seeded
accepted projects and earlier combined media tests constructed graphs directly.
`EditorOfflineWorkflowTest` now drives the actual controls and activity-result
boundaries; `M3OfflineWorkflowOracle` independently checks the completed output.
No application code, dependency, permission, schema or profile changed.

- A fresh offline debug install/start imports a local video through the actual
  `ACTION_OPEN_DOCUMENT` launch/result, obtains durable access, accepts two trim
  edits, then applies manual picture settings, a static authored title and
  source/music settings through their real review/Apply controls.
- The fixed graph is one clip `[100000,1800000)` us; portrait 720x1280/FIT;
  crop `(.02,.02,.98,.98)`, 90-degree rotation, mirror-X, scale `.8`, position
  `(.05,-.025)`, exposure `.5 EV`, contrast `.75`, neutral saturation `1`.
  Grayscale fixtures prove exposure/contrast, not nonneutral saturation.
  White regular CENTER `"HH"` uses box `(.1,.1,.35,.15)`, size `.06` and
  interval `[100000,1600000)`. Source gain is -6 dB; music `[0,1350000)` is
  placed at 350000 us with -6 dB gain and 600000/300000-us fades.
- Back-to-projects/reopen preserves exact accepted bytes, graph/IDs, revision
  5, five history entries/cursor 5 and a current-revision actual native frame.
  Read-only state inspection does not seed a graph or mutate selection.
- The visible export control opens real RENDER review/confirmation and
  `ACTION_CREATE_DOCUMENT`. A fresh fixture-provider destination is returned
  to that actual launch. The durable foreground service is observed, the
  editor is backgrounded while it owns the job, and terminal COMPLETE,
  immutable graph/approval equality and workspace/grant cleanup are checked.
- Six checkpoints assert actual airplane mode and no default/connected
  network. The test records 18 UI stages, real OS grants and unchanged original
  SHA-256 values. This qualifies the supplied local fixture providers, not
  every Android document picker/provider or physical audio route.
- The independent reference retains only hashes/scalars between preparation
  and production work. It uses closed-form geometry, decoded source facts,
  fixed pixel probes and fresh AAC extractors including negative preroll.
  No post-output alignment search, silence padding or tolerance relaxation
  substitutes for the expected graph.

**Final exact checks:** debug application/test assembly and lint pass
(0 errors / 87 warnings). The same final APK pair passes the one complete
workflow **1/1 on API29 and 1/1 on API36**, zero failures/errors/skips.
The existing 152-unit/190-case music evidence is retained against its own
generation, not relabeled as a newly rerun suite. All 235 prior source inputs
still match; the only application-source-tree additions are the two test files.

| Independent completed-output check | Actual result on each API |
|---|---|
| Video/profile/clock | 51 actual decoded identities/PTS; 720x1280 SDR AVC/AAC; 1,700,000-us output; PTS <=1 us |
| Picture interpretation | Fixed transformed edge brackets <=1 pixel; four adjusted corner probes and background within 8 RGB codes |
| Title interpretation | Visible on 45 frames, absent on six; opaque probe within 14 RGB / 10 Y codes; no new whole-glyph/cross-device-font claim |
| Audio completeness | Every one of 81,600 stereo project PCM frames covered, with no decoder shortfall filled |
| Source/music timing | Six distinguishable markers; maximum placement error 0 us; common A/V offset 42,000 us against one-frame / 50,000-us gates |
| Source/music gain/fades | Eight windows; maximum codec error 0.272687 dB, rounded upward, against 0.5 dB |
| Preservation/ownership | Exact reopen, approved graph, original hashes, actual service ownership/background completion and checked scoped cleanup pass |

Evidence, APK hashes, source/document manifests, XML/per-test logs and full
native JSON ledgers live under `app/build/reports/m3-offline-flow/final/`.
The application remains
`acd62dcf0cc2ba381ed2fa4180fffbb952ad0e5a93f1d93a7bc03274075bd6c2`.
Two failed harness generations remain separate: output fixture administration
initially preceded its real grant, and the oracle initially compared nominal
2,000,000-us music duration rather than its exact native declaration
(API29: 2,005,333 us; API36: 2,000,000 us). Required duration metadata and all
authored ranges/output counts remain strict; no fallback or encoder change
was introduced.

This closes the original manual text/audio **vertical-slice proof within the
bounded M3 profile**. Full feature rows, full-profile/max-source resource
qualification, longer sources, physical providers/routes/performance and
distribution remain separate. The next internal package is measured
resource-envelope hardening at the existing limits, not automatic M4 scope,
source-limit expansion, signing, release or CI.

### Staged M3 source sound and one local music track (2026-11-02)

The bounded F35 implementation adds per-clip source mute/gain and one
user-supplied music track. It does not add recording, a music library,
resampling, envelopes, ducking, normalization or a general multitrack editor.
Release/signing/CI remain separate and non-blocking for local development.

- `ClipAudio` uses integer milli-dB in `[-60000, 12000]`; amplitude is
  `10^(milliDb / 20000)`. `MusicTrack` has stable track/source identities,
  end-exclusive source trim, project placement, gain and linear-amplitude fades.
  Split copies clip audio while music remains on the project clock.
- The source catalogue includes music without treating it as video. Existing
  single-clip controls still require exactly one video source/clip, excluding
  only the known music source. Relink, trim and visual/title changes preserve
  audio or reject incompatible retained ranges; they do not silently clamp,
  drop music or adopt/resize a canvas.
- Record schema 7/content schema 6 preserve audio/history and exact `.v6`
  migration copies. Frozen older codecs reject audio-bearing content rather
  than stripping it. Audio review/commit is atomic, revision-bound and
  idempotent on exact operation retries; music removal can be metadata-only
  even when media is unavailable.
- Music input is seekable ISO M4A with exactly one unencrypted AAC-LC track,
  48 kHz mono/stereo. Other music formats/rates are rejected, not converted.
  Source audio remains subject to the qualified renderer profile.
- Shared bounded PCM analysis/preparation uses a global 48,000-frame/s clock,
  4,096-frame blocks and Double accumulation. Source counts are
  `ceil(sourceOut*48000/1000000) - ceil(sourceIn*48000/1000000)`, placed at
  `ceil(projectStart*48000/1000000)`; authored microseconds do not change.
  No decoder shortfall is padded as successful media. Nonzero fades require
  at least two effective samples and nonoverlapping effective ranges.
- Music-present output is stereo; mono duplicates at unity into L/R.
  Source-only changes preserve the qualified active channel layout.
  Explicit all-muted/no-music output has no audio track. Missing/unreadable
  media is never interpreted as mute or silence.
- Sample-peak analysis precedes PCM16 narrowing, with representable bounds
  `[-1, 32767/32768]`. Warned metadata may save, but clipping blocks Listen,
  render approval and service execution. No limiter, saturation or automatic
  normalization is used. This is sample-peak analysis, not a true-peak or
  loudness guarantee for lossy AAC.
- Audio-edited renders retain the ten-second/ten-clip/two-video-source bound
  plus one music source. **Each whole declared video/music source must also
  be at most ten seconds**, not merely its selected trim. Longer AAC assets
  are rejected even when small and only a short segment is selected.
  Other bounds are 16 MiB/source, 28 MiB aggregate snapshots,
  32 MiB output and 64 MiB workspace. The aggregate reduction applies only
  to the new audio-edited path. Audio-emitting edited sequences require total
  duration divisible by 125 microseconds (`AUDIO_CLOCK_PROFILE`); individual
  music endpoints remain authored microseconds. The owned PCM WAV stage is
  internal, not WAV import/export support.
- Required audible sources decode from source zero through EOS. The
  4,096-frame processing block does not bound total source storage: each
  decoder reserves 488,192 PCM16 frames (480,000 plus 8,192 allowance),
  976,384 bytes mono or 1,952,768 stereo plus array overhead, then copies the
  used PCM. Preparation may retain multiple source arrays. These are explicit
  engineering allocation/rejection limits, not maximum-envelope, long-source
  or physical low-memory performance qualification.
- Render approval 4 binds audio analysis/proof and complete source identity.
  COPY refusal covers audio edits. The foreground service still owns exports,
  all-source alias checks, live source pins, fresh destinations and verified
  owned-output cleanup.
- Editor journal 5 persists request-bound music picker context, known URI,
  offered flags and prior grant ownership **before** permission acquisition
  or probing. Null metadata is an explicit unfinished check. Stale callbacks
  cannot consume newer requests. Pending/live/history/recovery/job references
  protect grants; pre-existing grants are not owned by a failed selection.
- Views provide grouped sound cards, On/Muted radios, gain/placement/fade
  sliders, primary drag trim and optional exact numeric controls. Primary
  timing/peak summaries are presentation-only; exact values remain in details.
  Raw invalid drafts and exact action/revision/opID survive recreation.
- Listen uses the same prepared mix over a still, not moving A/V preview.
  Frame rendering and audition are serialized against the exclusive native
  render session. Focus loss/duck/noisy/background stop or pause without
  auto-resume; owned resources/pins persist until actual Close. After process
  death, the dedicated audition cache is reconciled before the next audition,
  not immediately on every cold start. Export workspaces are not swept.

**Bounded debug verification:** evidence is retained under
`app/build/reports/m3-music/final/`, with failed/intermediate generations kept
separately. This verifies the scheduled subset, not all F35, full M3 or N5.

| Executed check | Actual result |
|---|---|
| Host unit suite and debug assembly | 152/152; application/test APK builds pass |
| Debug lint | 0 errors / 87 warnings |
| API36 current-application regression selection | 189/190 initially; one stale journal-schema expectation corrected, preserving migration/mode/byte checks; corrected case 1/1 passes on a separately retained test harness |
| API29 identical 190-case selection | 188/190 initially; API29-specific write-failure fixture and oversized independent oracle corrected; exact two-case supplement 2/2 passes without changing the app or increasing its heap |
| Final-harness cross-API supplement | Real denied journal write plus strict mixed output pass 2/2 on API36 as well; original full runs are **not** relabeled clean |
| Independent mixed A/B/A/title output, each API | All 51 decoded video identities/PTS/title visibility and all 81,600 project PCM frames verified; duration 1,700,000 us; seven markers have maximum placement offset 0 us and common A/V offset 42,000 us against one-frame / 50,000-us gates |
| Encoded gain/fades, each API | Eight windows; maximum codec error 0.272484 dB (rounded upward) against the unchanged 0.5-dB limit; pre-encoder PCM SHA-256 matches the independent quantized oracle exactly |
| Other media/service checks | Mono/stereo source decode, clipping refusal, actual video-only all-muted output, foreground/background export, all-three-source aliases/live pins, fresh destinations and verified cleanup pass |
| Native Views captures | Two API36 captures plus three explicitly configured API29 captures: actual title/music frame at 133,333 us, light/100%, dark/200% clipping and actual 2340x1080 landscape/200%; night bits, orientation/window aspect, touch targets and actual bitmap are checked |
| Focused real process death | One actual force-stop cycle per API; new PID, exact acknowledged record/history/journal, unknown pending URI/flags/ownership and original hashes retained; owned PCM orphan cleanup preserves the export sentinel. This is not the N5 ten-cycle gate |
| Raw recovery | Native complete recovery Bundle measures 45,400 bytes before/after recreation on API36, below 64 KiB; exact action/revision/opID and other raw editor state are retained |

The current application SHA-256 is
`acd62dcf0cc2ba381ed2fa4180fffbb952ad0e5a93f1d93a7bc03274075bd6c2`
(`0.1.0`, code 1, debug). Test-only harness generations, APK hashes, source
inputs, class selector, XML/per-test logs and numerical ledgers are retained
separately; the 189/190 and 188/190 full-run APKs are not overwritten or silently
combined into a clean-run claim.

Diagnostic corrections are explicit: the first independent AAC oracle sought
past negative preroll and then applied decoder delay again; fresh separate
extractors restore full coverage without encoder changes or silence padding.
An ambiguous 990-Hz fixture and a silent legacy-head precondition were replaced
with independently identifiable carrier/trim fixtures; original failures remain.
The oracle initially retained over 13 MiB of sample arrays on API29's actual
16-MiB growth limit. Lazy PCM16 views, a 326,400-byte quantized reference and
16-KiB streamed hashing remove co-residency with production, without raising
the heap or loosening numerical gates. True write denial now covers both
AtomicFile implementations instead of assuming `.new` exists on API29.

Capture labels are not proof: API29's system night mode is locked and its
settings-based rotation did not change the app window. Those earlier captures
remain light/portrait evidence. Harness-only `captureNight=light|dark` and
`captureOrientation=portrait|landscape` explicitly request and verify actual
app resources/window aspect, restoring test state afterward. No production
theme/orientation setting was added.

Physical audibility, headphone/Bluetooth/noisy-route qualification, low-memory/
thermal performance, the maximum source/profile envelope, long-source support
and ten-minute drift remain unverified. Emulator host audio is disabled.
Signing, release provenance/approvals and CI remain deferred/non-blocking; no
commit, release signing, publication or deployment was performed. Next is a
bounded M3 end-to-end offline user-flow/resource-hardening package, not an
automatic M4 or full-feature completion claim.

### Staged M3 static manual titles (2026-11-02)

The next local-development package adds **one optional static title on the
sequence/project clock**, not a generic layer stack, subtitle engine, animated
title pack or imported-font library. It follows the verified visual/compact-editor
packages below. M1/N5 release requalification, signing and CI are not prerequisites
and were not run as part of this package.

- `StaticTitle`, `TitleBox` and `TitleChange` preserve a stable UUID, exact text,
  end-exclusive Long microsecond interval, system sans-serif NORMAL/BOLD, opaque
  RGB, logical START/CENTER/END alignment, normalized box and font size. Font size
  is 0.02-0.12 of canvas height, independent of UI density/font scaling. One title
  is the explicit bound; rich spans and imported fonts are not represented.
- Title visibility samples `startUs <= scheduledProjectFrameUs < endUs`.
  Off-grid endpoints are preserved; an interval containing no scheduled output
  frame is rejected. Trim/relink cannot silently clamp or discard a title that
  no longer fits the sequence duration.
- Native `StaticLayout`/Canvas provides FIRSTSTRONG_LTR/root-locale shaping and
  one bounded bitmap shared by preview/export. Actual glyph ink, not only advance
  widths, must fit the authored box/canvas. Measured bearing padding fixes a
  mixed Hebrew/Latin END-alignment overhang without clipping, changing text,
  resizing fonts or enlarging the authored box. At most four layouts reuse bounded
  scratch. The 5% safe area is a warning, not automatic reframing.
- The title is composited after clip transforms/adjustments. sRGB coverage is
  explicitly unpremultiplied/linearized and blended in linear BT.709; adjustment
  Compare does not remove the title. No display-only View overlay or additional
  dependency substitutes for exported pixels.
- Native proof profile
  `static-title-v2-srgb-linear709-ink-padding-frame-start` binds title, canvas,
  platform family/style, SDK/build, line layout, bearing padding, ink bounds and
  canonical raster SHA-256. Actual fallback faces are explicitly **UNKNOWN**,
  not inferred from a family name. Known missing glyphs, unsupported required
  cluster verification and overflow block Apply/export while preserving raw text.
  Cross-device font identity is not promised.
- Schema-6 edit records/content schema 5 preserve authored title fields and
  complete history; changed schema-5 records retain exact `.v5` recovery bytes.
  Legacy content/approval codecs and fingerprints remain explicit/readable.
  Render approval 3 binds native proof; old title-proof versions remain readable
  but require fresh execution review. The service rerasterizes/rechecks proof
  before destination access. Editor/export journal envelopes are unchanged.
- `ProjectStore.reviewTitle` constructs an immutable candidate review;
  `commitTitle` revalidates and performs one atomic `SetTitle` history operation.
  Stale edits fail, failed saves retain the exact proposal, and identical operation
  retries reconcile before reproof without duplicate history. Initial title plus
  explicit default-landscape canvas adoption is atomic; deletion retains canvas
  and does not require readable source/font reproof.
- `requiresRenderedExport` extends COPY refusal through planner/inspection,
  approval, exporter and ViewModel review. Title-aware source replacement uses
  the reviewed render proof. Export ownership, source pins, fresh destinations
  and verified cleanup remain in the durable foreground service.
- The Views title card uses compact grids, radio choices, style/color dropdowns
  and secondary precision controls. Review shows an actual candidate frame;
  Apply requires its current revision/generation/operation marker. A concise
  font/layout summary keeps blockers visible; the complete technical receipt is
  secondary/default-collapsed. The existing one-decimal trim display is unchanged.
- Raw text is bounded to 16,384 UTF-16 units with whole-edit rejection, not silent
  truncation; accepted title text is bounded to 4,096 units. Text, UTF-16 selection,
  composing range and raw numeric drafts survive recreation/failure within a
  measured <64 KiB Parcel budget. Typing, blur and keyboard Done do not auto-save
  titles, and Apply remains blocked during active composition.

The existing three SDR canvases and render/workspace caps remain unchanged.
Title raster is at most 921,600 pixels/4 MiB, scratch at most 8 MiB, with owned
release and no per-frame reshaping. These are engineering limits, not physical
performance or realtime-preview promises.

**User-approved lossy-output qualification decision:** an API-29 faint edge
measured analytic RGB 51, native preview/pre-encoder RGB 50 with YUV
`59,128,128`, then decoded RGB 29 with YUV `41,128,128`. A neighbor redistributed
detail while opaque RGB stayed 115/116. This localizes spatial reconstruction
distortion after input, not a native gamma/premultiplication error; the ledger
does not identify encoder versus decoder exclusively. The user explicitly
approved strict analytic native/pre-encoder alpha and decoded opaque-color gates,
plus decoded fixed half-coverage bounds/bidirectional contours within one output
pixel per axis. No image alignment search, sample snapping, bitrate/profile
change or widened faint-edge RGB tolerance is permitted. The original failed
decoded-AA values remain codec-quality evidence, not relabeled passes. This
contract's executable verification passes; it does not promise exact lossy
antialias colors or universal device quality.

**Final debug verification:** 126 host tests and debug builds/lint pass
(0 errors / 77 warnings), with all 209 frozen source/build inputs matching.

| Executed check on the retained title generation | Exact result |
|---|---|
| Host unit suite | 126/126, zero failures/errors/skips; includes negative contour cases for 1 px versus 2 px displacement, missing strokes/holes and oversized bounds |
| API 36 title/regression selection | 123/123, zero failures/errors/skips |
| API 29 identical selection | 122/123; one synthetic video-fixture encoder timeout before app behavior, zero errors/skips |
| API 29 unchanged isolated retry of that exact case | 1/1 passed in 20.176 s on the same APK pair; all 123 distinct behavior cases are covered after retry, but the original full run is **not** relabeled clean |
| Focused API-29 composing/recreation verification | 5/5 identical cycles after the measured focus-boundary fix; original live-span assertions unchanged |
| Native API-36 title captures | 4/4: actual saved-title frame at project time 133,333 us inside `[100001, 4000000)`, portrait/landscape windows, light/100% and dark/200%, RTL/combining text and >=48dp controls |
| Separate title + original-source AAC supplement | 1/1 on each API 29/36; one test loops mono/stereo, independently checks all 51 A/B/A video frames/PTS, title visibility across seams, AAC duration/channels and all marker offsets <=50 ms |

The final selector covers the new layout/recovery/render/service/widget/editor
cases and relevant existing command, migration, sample-copy export, job lifecycle,
paused preview, branding and compact-editor regressions. Real foreground title
export is independently decoded through backgrounding and cancellation, retaining
source hashes and verified workspace/output cleanup. It is not a full N5 suite,
ten-minute rendered-A/V test or physical qualification.

The IME diagnostic traced correct Bundle/live restoration followed by asynchronous
raw VideoView attachment stealing focus and causing framework `finishComposingText`.
The stage now blocks descendant focus and clears constructor focus; native
controller attachment waits for explicit Play. No finish callback is suppressed,
no cached span substitutes for a live assertion, and no wait was extended.

Evidence: `app/build/reports/m3-static-titles/final/` retains APKs, source inputs,
unit/lint XML, exact `selector.txt`, per-API results, unchanged fixture retry,
native PNG/JSON captures, `summary.json` and the explicit `quality-decision.json`.
Rejected runs and diagnostic ledgers remain in `intermediate/`. An API-36 host
emulator process/transport exit interrupted an earlier run; its incomplete
31-case outcome remains infrastructure evidence, not an app pass. Prior visual,
UI and N5 totals are not transferred to changed title APKs.

The original-source audio supplement is **not a music-track feature**. It uses
the unchanged application APK with a separately hashed instrumentation APK that
adds one test to `StaticTitleRenderTest`. Its proof is under
`source-audio-supplement/`; primary/current source manifests and harness hashes
are recorded separately. The primary 123-test totals are not relabeled 124-test
runs. This short landscape reference does not establish ten-minute, all-profile
or physical A/V qualification.

Commands used:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --no-daemon --console=plain
$selector = (Get-Content 'app\build\reports\m3-static-titles\final\selector.txt' -Raw).Trim()
.\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$selector" --no-daemon --console=plain
```

Serial device runs used task-owned API-36 host GLES3 and API-29 SwiftShader GLES3
helpers. The failed fixture case was rerun unchanged with
`EditorTitleIntegrationTest#savedTitleRoutesTheEditorOnlyToTypedRenderedExportReview`.
Native capture used `EditorVisualControlsTest#captureGrantedOneClipEditor`,
`titleTextCase=static|rtl|combining`, `sourceTimeUs=133333` and an explicitly
verified window/theme/font configuration.

Next: one local music-track package.
M3 remains incomplete until its separately scheduled music/end-to-end slice;
physical, long-render, accessibility-operator and release gates remain explicit.

### Staged M3 visual package (2026-11-02)

This section supersedes earlier implementation descriptions where they say there
is no visual graph, schema-4 is the latest project record, or undo has no UI.
Historical test receipts below remain tied to their original APKs.

The approved package is F04/F05/basic F19 plus the necessary F01/F03 editor and
F64/F65 recovery/reference integration. It is not roadmap M4, a multi-track
timeline, or completed M3. Two engineers owned media/storage and Views/UI in
parallel; the coordinator owned frozen interfaces, export/relink integration,
serialized qualification and evidence. Matching project skills were explicitly
invoked. No new rendering dependency was introduced.

- `VisualState.kt`, `VisualGeometry.kt`, `VisualGlEffect.kt` and the shared
  composition retain reversible per-clip crop, independent mirrors, right-angle
  rotation, Fit/Fill, scale and translation. Metadata orientation applies once,
  before oriented-source crop; mirrors precede user rotation. Pixel-center math
  rejects subpixel crops and non-square pixels instead of guessing geometry.
  Scale is 0.1-4 and normalized translations are -1 through 1 canvas dimensions.
- Explicit canvases are 16:9 1280x720, 1:1 720x720 or 9:16 720x1280 with named
  opaque RGB backgrounds. `canvas=null` retains legacy sizing; a neutral Apply is
  a no-op, not an implicit conversion to landscape. Non-neutral visual changes
  require an explicit bounded-render interpretation, disclosed before Apply.
- Exposure (-2 through 2 EV), contrast (0-2 about linear 0.18), then luminance-based
  saturation (0-2) run in linear BT.709, followed by final clamp. Reset and
  ephemeral adjustment-only Compare do not mutate originals or approved exports.
- Visual rendering uses raw YUV images, explicit BT.709 conversion and native
  texture-input timestamps through the same preview/export effects. This avoids
  the measured API-36 goldfish RGB-Surface BT.601 mismatch; it is not universal
  decoder color detection. Source-bound coded geometry survives decoder-normalized
  descriptors. Composition offsets apply once and Java-default processor/graph
  callbacks are explicitly forwarded. Visual encoding also converts actual
  offscreen RGBA frames explicitly to limited-range BT.709 YUV in the codec's
  stride-aware native input planes; it does not rely on an implicit RGB-Surface
  encoder matrix. A bounded exact native configuration/input-image probe handles
  inaccurate advertised portrait capabilities without resizing or transposing
  output. Native rejection remains an explicit failure. Native AAC policy/clock
  remains separate.
- Schema-5 edit records/content schema 4 persist canvas/visuals, graph, history,
  selection and operation receipts atomically. Legacy schemas/approval codecs
  remain readable. A changed schema-4 record preserves exact `.v4` recovery bytes;
  grants account for current/undo/redo/migration sources. Failed/stale saves retain
  the candidate and operation ID, never a saved acknowledgement. Unknown or corrupt
  data is not overwritten or silently flattened.
- `EditorPreviewFrame`, `TrimRangeView`, `VisualInspectorView` and the activity use
  a centered stage, compact heading, primary dual-handle trim rail, secondary
  precision panels, real visual controls and durable undo/redo. Canonical times
  stay Long microseconds; gesture Floats never round-trip untouched endpoints.
  CANCEL/detach does not commit. Invalid raw/IME drafts remain separately
  recoverable. The loading VideoView remains visible so its Surface can be created;
  native first-render readiness is not inferred from preparation alone.
- The composed editor preview is an actual **single-target decoded bitmap**, not
  realtime playback or a display-only filter. Generation/revision/selection checks
  reject stale results; replaced/stale images are recycled. Raw VideoView playback
  remains explicitly approximate. Application stage chrome is not exported.
- Visual relink review uses an immutable candidate proof showing coded/oriented
  dimensions, metadata rotation, canvas and retained Fit/Fill/crop/pose. Confirm
  reprobes and replans that exact candidate before revision-checked commit;
  unsupported or changed geometry fails without fallback. A pre-commit review is
  not reused as a post-commit export approval.
- COPY planning, inspection, approval construction and export reject visual
  content before destination access. Visual RENDER review binds the full graph,
  revision and all source proofs. Execution, cancellation, source pins, fresh
  destinations and verified owned-output cleanup remain foreground-service owned.

The existing bounded envelope remains two sources/ten clips/ten seconds, 16 MiB
per source, 32 MiB stage/output and 64 MiB workspace. Visual decode admits one
frame, uses a two-image reader and bounded reusable RGBA storage with owner-thread
release. These are engineering limits, not measured physical performance budgets.

Frozen media/editor baseline: **102 host tests passed**, zero failures/errors/
skips; debug application/test assembly and lint passed, **0 errors / 66 warnings**.
All **182 source/build inputs**, matching APKs and exact selected device reports
are retained under `app/build/reports/m3-visual-editing/verified-media-editor/`.
Both API 29 and API 36 passed **186/186 selected checks**, with zero failures,
errors or skips, on that identical APK pair. Application/test SHA-256 prefixes
are `B5469203F4DB` / `98F053E1D943`; all 182 frozen inputs matched at closure.
The selection includes seven independently decoded visual cases, five visual
recovery cases, sixteen widget cases, eight real-editor integration cases and
the relevant existing command/recovery/grant/preview/AAC/export/service regressions.
It is a package selection, not the complete N5 release suite. The previous
generation's API-36 186/186 pass and API-29 six-failure result remain archived
together in `intermediate/api29-output-color-generation/`. The corrections add
explicit output YUV and a denied-save fixture that first proves a real
AtomicFile write fails; RGB tolerances, output dimensions and timing gates are
unchanged. Intermediate failures are not merged into passing evidence. No release
qualification is transferred from N5 or the earlier 77/123/123 renderer checkpoint.

The matching baseline's five API-36 native captures verify both themes, 100%/200% text, portrait and
**landscape windows** (1920x1080, configuration orientation 2), visible trim
handles/time labels, and reachable inspector regions with no recorded control
boundary failures. The same 1080x1920, rotation-zero portrait corpus that measured
-300 px left alignment now measures **0 px**, and **-0.5 px at 200% text**. Its
later 1,500,000 us frame has 36/36 non-black source-oracle/native samples; early
near-black fixture frames were not waived as visual proof. These screenshots
prove layout/readiness, not renderer color correctness or full accessibility.

The final landscape-capture investigation found repeated native plane-descriptor
reads in conversion (about 2.76 million per 720p frame). Plane/buffer/stride
caching removes them without changing bytes, rotation or timestamps. Padded,
direct/shared-interleaved planes, four rotations and cancellation have focused
unit coverage. Both formerly failing landscape captures pass the unchanged
deadline. Their native ledger records 360 ms and 240 ms for two 1280x720 frame
conversions on the API-36 emulator. These are individual conversion observations,
not end-to-end scrub p95, realtime playback or physical performance qualification.

Verification commands:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:lintDebug --no-daemon --console=plain
$selector = (Get-Content 'app\build\reports\m3-visual-editing\verified-media-editor\selector.txt' -Raw).Trim()
.\gradlew.bat :app:connectedDebugAndroidTest "-Pandroid.testInstrumentationRunnerArguments.class=$selector" --no-daemon --console=plain
```

The device command ran serially with `ANDROID_SERIAL=emulator-5582` (API 29,
SwiftShader GLES3) and `emulator-5580` (API 36, host GLES3), checking source and APK
hashes before/after each. Native captures used
`EditorVisualControlsTest#captureGrantedOneClipEditor`; actual landscape policy
was verified in configuration rather than inferred from a landscape source.

The user's subsequent UI refinement requests one-decimal trim summaries, compact
action grids and radio/dropdown fixed choices. That presentation-only follow-up
is now verified separately:

- `EditorTimeDisplay.kt` formats trim summaries and spoken endpoints to one
  decimal second. Canonical Long microseconds, untouched endpoint precision,
  gesture/retry payloads and secondary exact millisecond inputs are unchanged.
- `EditorActionGrid.kt` groups related actions with adaptive columns and large-text
  reflow. Fit/Fill and aspect ratios use labeled Material radio choices; background
  and quarter-turn rotation use named dropdowns. Legacy original sizing has no
  falsely selected ratio/background. Binding/restoration emits no edit callbacks.
- **104/104 host tests**, **53/53 focused Android tests on each API 29/36**,
  debug app/test assembly and lint **0 errors / 69 warnings** pass. The selection
  covers widgets, real editor/visual relink, raw input/recreation/recovery,
  command integration, branding and visual storage. `git diff --check` passes.
- Five matching native API-36 capture cases pass, including actual portrait and
  landscape windows, light/100% and dark/200% text, open rotation/background menus,
  one-decimal readouts, radio state and adaptive grids. All recorded control
  reachability failures are empty; targets meet the actual >=48dp contract.
  Popup visible bounds are converted from window to screen coordinates before
  comparison. Rejected construction/measurement results remain separate.
- Evidence: `app/build/reports/m3-friendly-controls/final/`, with **185 frozen
  source/build inputs**, matching APKs, exact `selector.txt`, XML, native PNG/JSON
  and menu geometry. App/test SHA-256 prefixes: `84117487C3C9` / `BD37D6F15844`.
  This generation changes UI/resources/tests only; renderer, project, storage,
  approval and service source hashes remain identical to the media baseline.
  Its focused 53-test results do not relabel the baseline's 186-test totals as
  current-APK runs.

| Gate after this package | Status / exact boundary |
|---|---|
| Current UI engineering | Passed: 104 units, 53 focused tests per API and five native capture cases on the retained UI generation |
| Shared media/sequence engineering | Passed on its separate frozen baseline: 102 units and 186 selected tests per API; media source unchanged by UI follow-up |
| Current full N5 kill/ENOSPC/long/offline requalification | Not rerun by this UI package; prior alpha receipts remain historical, not transferred |
| Physical codecs/providers/performance and spoken accessibility | Unverified; reference devices/operator testing required |
| Signing, clean release provenance and external approvals | Owner-dependent release gates remain open; no key generation, commit or release signing authorized |
| Hosted CI | Explicitly deferred; non-blocking for internal engineering |
| Next internal package | Bounded static manual titles; local music remains a later separate package |

Remaining gates: physical codecs/providers, full-resolution long rendering,
peak-memory/thermal/interactive latency, spoken TalkBack/switch review, signing,
clean release provenance and external approvals. Signing/release/CI do not block
the next technically verified internal package. Static titles and one local music
track remain separate work; no M3-completion, watermark, network/account/model,
commit, release-signing or publishing claim is made.

### M1/N2 decision (2026-10-29)

Retain Views and `AtomicFile`: the current one-source model does not justify a UI/database rewrite. Use AndroidX `ComponentActivity`, Activity Result contracts and a lifecycle ViewModel with coroutine export ownership. Keep project times in integer microseconds. Add explicit schema validation, lossless version-1 reads with a preserved migration copy before the first version-2 save, autosave-before-acknowledgement, and a separate atomic editor/job journal. Unsupported or corrupt originals must never be overwritten by ordinary save. Tests must exercise real Android atomic storage, not mocked default API results.

N2 originally retained foreground-only export. The N4 decision and verification below supersede that ownership model; the N2/N3 sections remain historical evidence, not descriptions of the current service implementation.

- `app/src/main/java/org/libreframe/app/MainActivity.kt`: local project list, Android document-picker import/export, preview, and trim controls.
- `EditProject.kt` / `EditSequence.kt`: immutable project/source/clip/sequence snapshots, integer-microsecond source/project ranges and a guarded one-clip compatibility view.
- `ProjectStore.kt`: version-tagged JSON in app-private storage, written with `AtomicFile`.
- `EditCommands.kt` / `ProjectEditStateJson.kt`: headless split/undo/redo, bounded immutable history and schema-4 revision-checked atomic command records.
- `TrimExporter.kt`: bounded-buffer sample-copy export with output sync and independent sample/timing read-back before completion.
- `app/src/test/java/org/libreframe/app/EditProjectTest.kt`: trim-range and source-preservation tests.
- M1/N1 adds `SampleCopyFlags.kt` and five regression tests for explicit extractor-to-codec flag conversion and unsupported-sample rejection, plus the Android verification CI workflow.
- M1/N2 adds `ProjectJson.kt`, `AtomicTextFile.kt`, `EditorJournal.kt`, `EditorViewModel.kt`, `TrimInput.kt`, three trim-input unit tests, and 17 Android storage/editor recovery tests.

The editor uses Views, `AtomicFile`, AndroidX Activity Result contracts and a lifecycle ViewModel for editor/media operations. N4 moves export execution into `ExportService`, with a process-shared coordinator and status exposed through StateFlow. It does not retain an activity. There is no Compose, Room, or DataStore migration. The explicit `configChanges` bypass was removed so normal activity recreation is exercised.

Projects reference a persisted Storage Access Framework URI; they do not copy source media. Export requires a fresh empty, seekable read/write destination with durable access. Failure/cancellation deletes only an owned output and verifies its absence; refusal or unverifiable deletion identifies the exact URI and is not reported as successful cleanup. An unavailable source is reported while keeping the saved draft; N3 implements confirmed in-project relinking.

Timestamps are integer microseconds. Schema-3 content snapshots store a sequence identity, source records (identity, URI, display name, duration) and ordered clips (identity, source identity, end-exclusive source range, project start). Schema-4 project records add revision, history/cursor, selected clip and the last typed operation receipt in that same AtomicFile. Clip duration determines its end-exclusive project end with checked overflow; mapping is explicitly 1:1, without retiming. Sequences remain nonempty and contiguous from zero; gaps/overlaps are rejected rather than choosing a ripple or gap-background policy. There are no layers, effects or templates.

Schemas 1/2/3 decode without writing the original. Legacy one-source node identities are deterministically derived from the project UUID; schema-3 sequence IDs are preserved unchanged. Migration initializes revision zero, empty history and first-clip selection. Before replacement, the store syncs and verifies byte-exact `.json.v1` / `.json.v2` / `.json.v3` recovery copies; a differing existing copy blocks saving. The content codec stays at schema 3 for immutable approval/history snapshots; an explicit state decoder handles schema 4, avoiding accidental interpretation of schema-3 sequences as legacy one-source files. Unknown fields/versions/actions, malformed UTF-8/JSON, fractional timing, invalid references/ranges/history/cursors/selections, duplicate identities and file/ID mismatches fail explicitly. Normal saves refuse to overwrite unreadable/newer-schema files. Original media is never deleted by recovery actions.

Source/clip/history lists are defensive, unmodifiable snapshots. `ProjectStore.create` is create-if-absent; legacy `save` is create-only with an identical-content no-op, not an unchecked replacement. `commit` reads, compares the expected revision, reduces and verifies the write under one process-wide store lock. Every accepted split, undo, redo or history reset increments revision, so returning to an identical graph cannot revive a stale writer or approval. The last typed receipt makes an identical operation-ID/base-revision/action retry a no-write reconciliation; changed payloads or older stale requests fail explicitly.

The approved headless split retains the original ID on the left, uses the supplied new right ID once, selects the right segment, preserves duration/downstream positions and has an exact inverse. Existing one-clip trim/relink are restricted reversible snapshot transactions; they cannot introduce arbitrary multi-clip trim semantics. Timestamp-only no-ops do not manufacture history. Undo/redo restore graph and selection, not an old revision. A successfully committed edit after undo replaces the redo branch; a failed proposal does not.

The approved bounds are **100 retained history entries** and **8 MiB UTF-8 serialized state**. A proposal exceeding either fails before project/backup mutation, without eviction or silent pruning. `ResetHistory` is an explicit headless action retaining current graph/selection and increasing revision; it is not a new UI control. These are storage/behavior limits, not measured low-memory performance promises. Grant accounting and deletion visit current content, retained undo/redo snapshots and all three migration-copy versions. Relink therefore keeps old read access while undo can still reference it.

Only exactly one source and one clip may enter the existing editor/approximate preview/sample-copy path. Sequence drafts can be listed, persisted and recovered, but opening them reports the missing qualified editor/renderer; preflight, planning, approval construction and both exporter entry points reject them before destination access. No clip is silently selected or exported from a larger sequence. Export execution remains service-owned. New approvals bind content and project revision; embedded legacy approvals decode with revision zero and cannot bypass a newer revision. Already queued immutable job snapshots are never rewritten by undo/redo.

`AtomicFile.openRead` restores interrupted-write backups, including backup-only projects in listings. A process-wide metadata lock serializes wrapper instances so readers cannot discard an active replacement. Saves sync and verify committed bytes before acknowledgement. Valid trim input commits synchronously; invalid/failed/stale input remains visible with an inline error. Failed trim proposals retain their operation ID/action for retry. Bundle recreation preserves the input's expected revision as well as raw text, so restoring stale fields does not overwrite intervening accepted work. Back asks before discarding unaccepted text; unchanged millisecond fields preserve submillisecond precision.

The schema-4 atomic editor journal records open project, pending picker/relink context and separate COPY/RENDER approvals, with protected legacy journal copies. Command history remains in project schema 4, not this lifecycle journal. A separate schema-3 export journal stores typed immutable jobs, destination history, acquired permission bits and deterministic render-workspace ownership. Legacy COPY approvals and unknown/corrupt-file protections remain. Corrupt journals block ordinary changes until explicit recovery; cold unfinished jobs become INTERRUPTED, never resumed or completed by inference. Timeline/undo UI and proxies remain unimplemented.

## Export limits

The exporter retains accepted source codecs and copies compressed samples. The deliberately narrow fast path is progressive SDR Baseline H.264, constant frame rate up to 1080p/30 fps, with optional AAC-LC mono/stereo. Main/High profiles, B-frame/reordered timing, unsupported tracks/containers, VFR and HDR are rejected, not silently transcoded. Planning scans media before opening output and reports the preceding video IDR through the next IDR boundary at/after the requested end, or validated end of source. Bounds are end-exclusive and include complete GOPs, not arbitrary frame-accurate requested cuts. Video/audio use the same timestamp origin; audio is copied, never mixed. The compressed-content fingerprint detects a stale approved source, with copy-time checks before acknowledging completion.

Extractor flags are explicitly converted to codec keyframe flags; encrypted, partial-frame, and unknown sample flags fail with an explanation instead of being mistaken for codec configuration or end-of-stream flags. There are no encoder fallbacks, percentage guesses or silent quality changes. Synthetic outputs, including the recorded ten-minute 64x64 A/V reference, are evidence only for those fixtures, not broad media/device support.

The sample buffer is capped at 32 MiB; samples requiring more memory fail with an actionable error. Long videos are streamed sample by sample; the whole video is not decoded into RAM. These constraints do not establish device performance.

## Build and verification record

### Staged M3 renderer-prerequisite verification (2026-11-01)

The user selected staged M3 delivery, starting with the actual shared renderer failures rather than bypassing them or repeating N5 release work. This package retains Media3 1.11.1, Views, project schema 4/content schema 3, editor/job protections, source grants and foreground-service ownership.

`SequenceVideoGraph.kt` supplies the same one-pending-native-input video processor factory to preview and Transformer export. Actual boundary diagnostics isolated API-29 input overflow/flush blocking; a later full-suite picture duplication showed export needed the same admission guard, not just a decoder count. No pixel/PTS oracle was weakened. Preview diagnostics are quiet by default, with explicit opt-in INFO logging and a 48-entry/1,024-character failure-trace cap.

`SequenceAacCodec.kt` limits compatibility to the measured AAC-LC 48 kHz mono/stereo encoder subset (`OMX.google.aac.encoder` / `c2.android.aac.encoder`). Caller and native impulse/PTS/EOS ledgers establish 2,048-frame priming. Two bounded PCM blocks reframe all real input into native 1,024-frame units with source-frame-derived input time, preserving the real samples; encoded PTS are untouched. Final PCM completion adds at most 1,023 explicit encoder-only zeros, then exactly 2,048 measured drain zeros and native EOS. Unsupported codecs/configurations fail explicitly.

`SequenceAacPresentationClock.kt` bounds MP4 parsing and validates movie/track timescales, raw `mdhd`, presentation `tkhd`/`elst`, media-time edit and unit rate. Native duration determines the verified raw-versus-presentation domain; unknown relationships are rejected. The independent PCM oracle verifies priming consumption before applying the parsed presentation mapping, retains raw codec timestamps and avoids double trimming. This repairs API-29 raw-duration/raw-PTS interpretation and lost EOS tail without changing project microseconds or the 50 ms/end/first-tail checks.

Global unqualified-AAC guards/debug bypass were removed only after both APIs passed the unchanged qualified-subset tests. Normal internal editor approval and service execution now include AAC; unknown codecs still fail. A real stereo foreground export verifies COMPLETE only after backgrounding, exact 51-frame order, six channel/tone markers, original hashes, cleared workspace and released owned destination flags. No M3 tool UI is exposed.

| Final current-generation check | Result |
|---|---|
| `:app:testDebugUnitTest` | 77 passed |
| Debug APK assembly / `:app:lintDebug` | Passed, 0 errors / 60 warnings |
| Selected complete prerequisite/regression suite, API 36 | 123 passed; no failures/errors/skips |
| Same selected suite and APK pair, API 29 | 123 passed; no failures/errors/skips |
| Media contract | 51 actual frame identities/PTS, A/B/A seams, all four orientations, actual paused-preview images on both APIs; native mono/stereo/first-tail/drain/clock cases and normal foreground stereo export |

All commands used `--no-daemon --console=plain` and development mode, not alpha/release qualification. The class selection includes `SequenceAacClockTest`, `SequencePreviewClockTest`, `SequenceRenderCoreTest`, `SequenceRenderServiceTest`, `SequenceRenderContractTest`, `RenderJobLifecycleTest`, `ProjectRecoveryTest`, `MediaRecoveryTest`, `EditorRecoveryTest`, `ExportCoreTest`, `ExportJobsTest`, `ExportDestinationAccessTest`, `ExportServiceTest`, and `CortoBrandingTest`. No `notClass` AAC exclusion is used in the final selection.

Evidence root: `app/build/reports/m3-render-prerequisites/final/`, including actual application/test APKs, source inputs, per-API XML, unit/lint reports and per-test native/canonical clock logs. App SHA-256: `122083998C7D2D3B4ABC6B2D9E5A2CF4C7F8393F17D864C268422D882ED4D1C1`; test: `A851972532492BE6A0E309886E6711251057168B62118DEC57AF545FF8E6CBDF`. Rejected intermediate alignment, EOS/harness, native-clock and rare-picture runs remain separate, not relabelled as passing proof.

The earlier 77/111/110 M2 checkpoint below is historical. This short bounded profile does not establish full M2/M3, realtime preview, a ten-minute rendered A/V gate, physical codec/provider/thermal performance or release approval. Next is one approved M3 visual editing package, then manual titles/music and the complete-edit vertical slice. Signing, release and CI remain non-blocking for those internal stages.

### M2 renderer feasibility (2026-11-01; partial, not full qualification)

The following results belong to the earlier frozen checkpoint; the later staged-M3 prerequisite package above supersedes its current technical failures.

Approved dependencies are `media3-transformer:1.11.1` and `media3-effect:1.11.1`. `SequenceRenderPlan`, `RenderApprovalJson` and `SequenceRenderPlanner` freeze the complete graph/revision, native frame schedule, raw SHA-256 and format proofs. Off-grid bounds, unsupported SDR/AVC timing and heterogeneous audio are rejected without changing saved microseconds. The experimental profile is 1280x720/30 CFR, 8-bit SDR Baseline AVC Level 3.1 at a 4 Mbit/s target; its planned AAC-LC subset is 48 kHz/128 kbit/s mono/stereo, currently execution-gated as unqualified.

`RenderWorkspace` copies approved originals byte-exact into owned private inputs: 16 MiB/source, 32 MiB stage and 64 MiB aggregate including partials/bookkeeping, two sources/ten clips/ten-second source/output limits. Export/preview read only those verified local files. URI/document/canonical/inode checks cover every source before a fresh output is owned. Stage caps, stream/profile/PTS validation, destination sync and digest readback precede success; cleanup errors retain exact ownership.

`Media3SequenceComposition` derives video and, for qualification, audio streams from the same immutable clip graph; these are not a persisted layer model. AAC decoding starts at source zero and `SequenceAudioRangeProcessor` selects the approved end-exclusive PCM range, retaining decoder history. Whole-packet encoder padding beyond project end is not exported; MP4 EOS durations preserve the project clock. No timestamp is substituted to conceal a wrong video frame. Encoder rotation optimization is disabled so source orientation is applied once and output rotation remains zero. Decoder-to-Surface pending work is independently bounded to one frame; an encoder-only bound had not prevented duplicated pictures.

`Media3HeadlessSequencePreview` is a bounded **paused-seek surface capture**, not realtime playback or a scrub-performance claim. It verifies actual ImageReader RGBA pixels/native timestamps, not requested millisecond positions. API-29 frame-1 presentation remains unqualified; a floor/ceil-seek experiment also failed and was removed.

`JobApproval` keeps COPY and RENDER explicit. The service owns execution and immutable approvals; live and durable source/workspace pins survive terminal-but-live interruption until resource acknowledgement. `ProjectStore` scans job references without a callback into the job monitor, preserving lock order. Workspace cleanup failures block replacement jobs. Existing one-clip Views and sample-copy boundaries remain unchanged. No multi-clip UI, generalized effects/layers, fallback encoder, network/account/model, watermark or release action is introduced.

Normal `prepareRenderExport` and renderer execution **reject AAC** before destination access. An explicit debuggable qualification constructor alone can test the failing AAC path. Its 52,041 us result exceeds the unchanged 50 ms oracle; the measured residual is not evidence for hardcoding a universal extra decoder delay. Stereo and rendered long-A/V remain unverified.

| Exact final check | Result |
|---|---|
| `:app:testDebugUnitTest` | 77 passed, zero failures/errors/skips; IDE test discovery found no Gradle tests, so the existing runner was used |
| `:app:assembleDebug :app:lintDebug` | Passed; lint 0 errors / 60 warnings, including advisory KTX suggestions |
| Selected supported/gated M2 + existing regression suite, API 36 | 111 passed, zero failures/errors/skips: 34 M2 and 77 existing recovery/grant/one-clip/export/branding tests |
| Same selection, API 29 | 110 passed / 1 failed: actual paused preview never presented frame 1 at 33,333 us; export/orientation/service and protection checks passed |
| Separate explicit debug AAC qualification, API 36 | 1 failed at 52,041 us A/V displacement; stereo not reached; not included in the 111-test passing selection |
| Independent image oracle | Exactly 51 identified frames in 1.7 s, A/B/A order, non-IDR cuts, upright source 0/90/180/270; all 51 actual preview images/timestamps passed on API 36 |

All Gradle checks used `--no-daemon --console=plain`, development mode, not `-PcortoAlpha=true`. The Android class selection names `SequenceRenderCoreTest`, `SequenceRenderServiceTest`, `SequenceRenderContractTest`, `RenderJobLifecycleTest`, `ProjectRecoveryTest`, `MediaRecoveryTest`, `EditorRecoveryTest`, `ExportCoreTest`, `ExportJobsTest`, `ExportDestinationAccessTest`, `ExportServiceTest` and `CortoBrandingTest`; `notClass` explicitly excludes only the failing `monoAndStereoRetainAudioPulsesAndSourceChannelIdentity` qualification method. Its failure has a separate receipt.

Evidence: `app/build/reports/m2-render-feasibility/final/` retains both actual APKs, source hashes, units/lint, API XML and AAC/media ledgers. App/test SHA-256: `993A605B04B039AC4C4C1EF066378F4A3FD1430D9B08B01479FDE8B94E59DE8A` / `C38484E2597D0722FE47CF028745EBE8B361B526ED22B98942D17BA6A78E74F2`. Earlier failed/partial experiments are not combined as a passing generation. API 36 used host GLES3; API 29's initial host GLES2 failed EGL configuration, then a task-owned SwiftShader GLES3 helper enabled export checks but did not fix paused preview. No physical-device, realtime, full-profile/long-render or public-release qualification is claimed.

The next engineering package is the raw native AAC/PTS/priming ledger and API-29 preview fix. M1 signing/distribution/CI gates are non-blocking for it. Existing N5 evidence remains a separate frozen pre-Media3 snapshot; no repeated N5 host kill/ENOSPC/long run or candidate refresh was performed.

### N1 baseline

- Gradle Kotlin DSL project; minimum API 29, provisional compile/target API 36.
- The original M0 environment could not resolve AGP 9.0.1. That historical failure is superseded by the local M1/N1 verification below; dependency versions were not changed to work around it.
- Tested on Windows 11 with Eclipse Adoptium JDK 17.0.20.1+1, Gradle 9.8.1, AGP 9.0.1 (built-in Kotlin), SDK Platform 36, and Build Tools 36.0.0. Build Tools 36.0.0 was installed by AGP using an existing accepted SDK license and is now explicit in the build.
- Verified the committed wrapper JAR against Gradle's published SHA-256: `3b8a25775a69158b5ad2b1d17a80a88dc7b40a352a73eb27d06c612a7ce68e98`. Added the published distribution SHA-256 to wrapper properties: `dce76f55f8e251a3a1f130eb120f30b3d271de2b76c9b0729d316b5a1b6dc01f`. Sources: [wrapper checksum](https://services.gradle.org/distributions/gradle-9.8.1-wrapper.jar.sha256), [distribution checksum](https://services.gradle.org/distributions/gradle-9.8.1-bin.zip.sha256).
- Local verification on 2026-10-29: `gradlew.bat clean --no-daemon --console=plain`, followed by `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --no-daemon --console=plain`. All 48 verification tasks executed after cleaning; build succeeded. Seven tests passed (two project-model, five sample-flag tests), with no failures or skipped tests. Removed the test option that silently returned default values for unimplemented Android APIs.
- Lint: zero errors, four existing warnings (backup extraction rules, missing application icon, and two localization/number-format findings). No baseline or suppression was introduced. Gradle also reports deprecations before Gradle 10, and the installed SDK tooling reports an XML-version warning. These remain visible; this does not establish M1 release readiness.
- Reports: `app/build/reports/tests/testDebugUnitTest/index.html`, `app/build/test-results/testDebugUnitTest/`, and `app/build/reports/lint-results-debug.html`. Debug artifact: `app/build/outputs/apk/debug/app-debug.apk`; local SHA-256 `bebbd8ab73072ead82c2cd2369fd71153e341c5b0cb6e3712897df08a4b239dc`. This checksum identifies this local debug build, not a reproducible release signature.
- Install/launch smoke test: Android emulator 37.2.12.0, AVD `TrainingPlus_API36`, Android API 36 Google APIs x86_64 image, read-only cold boot. `adb install -r` succeeded; explicit launch of `org.libreframe.app/.MainActivity` returned `Status: ok`. The activity remained resumed and its UI hierarchy contained LibreFrame, Create video project, and No saved projects yet. The temporary emulator was stopped afterward. This is only an install/project-list smoke test, not an editing/export test.
- Evidence applies to the working tree based on `48d953d7e450ddee0ac55468230acf90d42857fc` plus the N1 changes, not to that unmodified commit. The new `.github/workflows/android.yml` repeats verification from a clean GitHub checkout and uploads commit-linked logs/reports/APK/checksum even when verification fails. It has not yet run on GitHub; its first green run remains an N1 completion gate.
- No physical-device, codec, color, accessibility, RTL, interruption, thermal, import, trim, recovery, or export workflow qualification was run. No signed alpha or public release is claimed.

### N2 draft-protection verification (2026-10-29)

- Implementer: Copilot-assisted workspace changes; independent human review remains pending. CI work was left aside as requested.
- Same JDK/Gradle/AGP/SDK toolchain as N1. Added Activity KTX 1.10.1, Lifecycle ViewModel KTX 2.9.0, Coroutines Android 1.10.2, and test-only AndroidX Runner 1.6.2/Core 1.6.1/JUnit extension 1.2.1. See the [dependency inventory](privacy-and-licenses.md).
- Command: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:connectedDebugAndroidTest --no-daemon --console=plain`. Final result: **BUILD SUCCESSFUL**, **10 unit tests**, **17 instrumented tests**, zero failed/skipped. Instrumented tests ran on the read-only API 36 AVD from the N1 record; the temporary emulator was stopped afterward.
- Unit tests cover model invariants, sample flags, integer input/overflow/ranges, and unchanged submillisecond boundaries. Android tests cover schema-1 migration/recovery copies, future/corrupt schemas, invalid UTF-8 and byte-exact originals, identity validation, atomic backup recovery, storage-write failure, session/picker round trips, interrupted-job recovery, terminal-state preservation, explicit journal reset, autosave-before-acknowledgement, invalid/failed-save field retention, and recreation.
- A real system export-document picker was opened, the underlying editor activity recreated while the picker was open, and the picker cancelled. The test verifies a different activity instance, cleared pending state, and an unchanged saved project. Recovery tests use metadata-only/missing-source fixtures; they are not evidence of media decode/export quality.
- The first picker test used `ActivityScenario.recreate()` while an external picker held the foreground, which waits for RESUMED and timed out. The final test requests recreation on the activity's main thread, returns from the picker, and asserts the replacement instance; all 17 tests then passed.
- Lint: **zero errors, 10 warnings** (six dependency update notices, two KTX suggestions, existing backup/icon warnings). No lint suppression or baseline added. SDK XML-version and Gradle deprecation notices remain. Reports are in `app/build/reports/`, including `androidTests/connected/debug/index.html`; machine-readable device results are in `app/build/outputs/androidTest-results/connected/debug/`.
- Current debug APK: `app/build/outputs/apk/debug/app-debug.apk`; SHA-256 `3d56e22ee278442303e44b710164b3d62f3f381f9d8450511b7d3a9b1eaf0040`. Evidence covers the current N1+N2 working tree, not an unmodified committed revision.
- **Still unqualified:** ten real forced-process-death cycles, true disk-full conditions, API 29, physical devices, background-service rules, relinking, cleanup refusal, and complete media/export workflows. An external force-stop script was blocked by the host's script execution policy and not run; new-owner/journal tests verify interrupted-state recovery, not an actual process-kill loop. M1/N5 release gates remain open.

### N3 media recovery implementation and verification (2026-10-29)

- Added `MediaAccess.kt` and `ProjectMedia.kt`. Import requires a durable content-URI read grant, provider metadata, and a readable video track with positive duration. Preview/export preflight checks persisted access plus saved URI/name/duration. Provider, permission, and metadata failures are explicit; the draft stays editable and export is disabled until a valid source is available.
- Media probing, import, relink confirmation, grant cleanup and deletion run on IO coroutines owned by the ViewModel, not on the activity's UI thread. A retained operation state prevents overlapping media actions and restores progress/results across recreation. Foreground-only export startup is synchronized with activity visibility, so an asynchronous preflight cannot start export after backgrounding.
- Relinking always requires confirmation, including the same URI after re-granting access. The dialog shows old/new URI, name, duration, available size, and exact old/proposed microsecond trims. Preserve the trim if it still fits; clamp only the end for a shorter source; reset to the full new range if the old start is at/beyond the new duration. Keep project ID, name and creation time. Recheck source metadata and project state at confirmation; stale reviews cannot overwrite newer edits.
- Identity means provider URI plus observed name/duration, with available byte size checked between relink review and commit. No full-source fingerprint is stored or promised: same-URI content changes with identical metadata are not detected automatically. Legacy millisecond-derived source duration may differ from extractor duration; require confirmation instead of silently adjusting those drafts.
- Editor journal schema 2 persists the pending replacement and reads schema-1 editor journals without modifying them on load. Project schema remains 2. A pending replacement can be reviewed/retried/cancelled after recreation or fresh owner recovery.
- Deletion is explicitly confirmed and removes only the selected project's private metadata and migration copies. It is rejected during export, a pending document picker, or unresolved replacement. Read-grant cleanup checks all readable projects and migration originals; unknown/corrupt files conservatively retain potentially shared access. Deletion failures and post-delete grant-cleanup failures are reported distinctly. Removing a project's migration copies also considers their old-source grants.
- Final command: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:connectedDebugAndroidTest --no-daemon --console=plain`. **BUILD SUCCESSFUL: 14 unit tests and 34 API 36 instrumented tests passed; zero failed/skipped.** Lint: **zero errors / 17 warnings** (six dependency update notices, nine KTX suggestions, two existing manifest warnings); no suppression/baseline added. Toolchain and test AVD are unchanged from N2.
- New device tests exercise real OS persistable grants through a separate test-only read-only provider, synthetic MP4 metadata, revoked/same-URI re-grants, invalid/unavailable inputs, cancelled/stale relinks, shorter replacement, fresh-owner pending recovery, shared/corrupt/migration reference retention, failed deletion, and source SHA-256 preservation. UI tests verify missing-source editing/export gating, a confirmation dialog surviving two recreations without changing the saved source, explicit confirmation before replacement/deletion, and the real export-picker cancellation regression.
- Fixture provenance: original test code generates 64x64, 30 fps H.264 flat-color clips (60 and 15 frames), with no audio, downloaded footage or AI processing. Provider writes/deletes of original fixtures are rejected. Standalone provider/activity components use only Java/platform APIs because the test APK does not contain the target APK's Kotlin runtime; the first Kotlin fixture attempt was stopped after a provider class-loading crash. The final Java fixture run passes. Document-picker cancellation handles either a visible filename keyboard or the picker itself, without assuming one Back press is sufficient.
- `aapt2 dump permissions` and the merged production manifest show no Internet permission and no fixture components; the fixture activity/provider exist only in the test APK. No new runtime/test dependency was required by N3.
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`; SHA-256 `9ca3edf254d56a9e3f56fd5978a331462776ffab63af5704b1e10052e4cc7ba8`. Results are in the same local unit/device/lint report locations as N2. Evidence applies to the N1-N3 working tree, not an unmodified committed revision.
- **Still open:** API 29/physical-device/provider corpus qualification, actual process-kill and true disk-full loops, independent review, N4 effective sample bounds/foreground-service jobs/verified partial-output cleanup, and N5 signed-alpha qualification. These tests are not export decoding, A/V sync or broad codec support evidence. CI was left aside.

### N4 implementation and local verification (2026-10-29)

- Implementation split: the media-export engineer owned planning/sample-copy safety and focused media tests; the primary integration engineer owned durable jobs, foreground-service/UI integration and service/recovery tests. Independent release review is still required.
- `ExportPlan`/`ExportPlanner` separate requested/effective bounds and encoded-content fingerprints. Planning rejects unsupported profiles/timing before touching output. Baseline-only is intentional: avoiding Main/High/B-frame/open-GOP cuts is preferable to silently producing undecodable tails. The approved project snapshot and fingerprint are rechecked when the service starts; source/destination aliases and nonempty output are rejected without deleting pre-existing media.
- `ExportJobStore` syncs/read-verifies atomic state using the existing helper. It persists job ID, immutable project/approval, destination, QUEUED/RUNNING/CANCELLING/COMPLETE/FAILED/CANCELLED/INTERRUPTED state and destination identities. Shared coordinator ownership rejects overlapping jobs across ViewModels and retains used document/canonical identities. Every retry requires a fresh document. A cold owner converts unfinished records to INTERRUPTED; opening another activity/ViewModel does not interrupt a live job. Corrupt/future journals require explicit recovery/reset with byte-exact copies.
- `ExportService` owns the worker and indeterminate foreground notification. It uses `mediaProcessing` on API 35+ and `dataSync` on API 29-34, with manifest permissions for both. Start is gated by a foreground user action; backgrounding no longer cancels approved work. Cancellation is available through the service notification action and app, with terminal status persisted after cleanup. Timeouts/service loss record interruption, not success; `START_NOT_STICKY` avoids automatically resuming partial output. Job-ID/start-ID checks prevent an old worker's service shutdown from dropping a new job.
- Notification permission on API 33+ is optional and requested through an explicit button. Denied permission does not prevent an Android foreground task; the app explains system-task-manager visibility and reopening for status/cancellation. The production manifest still has no Internet permission and no fixture components.
- The UI saves valid input, computes a plan off the UI thread, displays exact requested/effective microseconds and explicitly confirms before the destination picker. Approval/picker state survives recreation. Changed/invalid trim fields cannot bypass confirmation. The effective-range `VideoView` preview disables unrestricted seeking and stops at the range end; its label explicitly says Android playback is approximate, not frame-accurate output qualification.
- Cleanup acknowledges success only after deletion and an absence check. Permission revocation, provider IO errors, null/unverifiable metadata and explicit deletion refusal remain honest errors naming the exact partial URI. This may conservatively report unverifiable cleanup even when a provider actually deleted the file. Source, alias, pre-validation and read-only-destination failures never delete the original/pre-existing destination.
- Final command: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:connectedDebugAndroidTest --no-daemon --console=plain`. **BUILD SUCCESSFUL: 20 unit tests and 62 API 36 instrumentation tests passed, zero failures/skips.** Lint: **zero errors / 20 warnings** (six dependency update notices, twelve KTX suggestions, existing backup/icon warnings), without suppression/baseline. SDK XML-version and Gradle-10 deprecation notices remain visible. Same JDK/Gradle/AGP/API 36 AVD as N2/N3.
- Media evidence: six pure boundary tests and eleven export-core device tests cover real Baseline full-GOP and validated-EOS output; independent platform extraction/decoding of generated video and AAC-LC mono/stereo; common timestamp origin; stale compressed content; source/file aliases; untouched pre-existing/read-only destinations; cancellation; and independently checked owned MediaStore-row deletion. Original synthetic media only; no downloaded footage or AI/model processing. Small clips do not establish ten-minute A/V sync or broad encoding-profile support.
- Job/service evidence: eleven atomic journal/coordinator tests cover every state, backup recovery, corruption/future schemas, invalid UTF-8 recovery, failed writes, fresh-owner interruption, overlap rejection and background/recreated-owner sharing. Four real-service tests cover foreground notification/service ownership, completion after backgrounding, cancellation via service action, checked SAF cleanup/refusal, unchanged source hash, inspected service output timing, and five consecutive fresh-destination exports.
- The test-only Java `ServiceExportProvider` supplies delayed empty output opens and explicit cleanup refusal. Its owner grants scoped write access plus test-output-prefix read access so deletion can be independently queried after per-document revocation. This is evidence for a verifiable provider, not a claim that every SAF provider permits post-delete inspection. An initial fixture-control call before grant was correctly denied; setup now acquires the OS grant first. The first combined run exposed picker-test synchronization: the test now waits for completed planning/new-window idle and recreates the current activity, rather than a destroyed instance. The final full run passes.
- UI regressions include pending approval/review across recreation, effective-range preview stop (within the recorded approximate playback tolerance), real picker cancellation across recreation, the explicit durable read/write destination-access gate, plus all N2/N3 storage/autosave/relink/delete tests.
- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`; SHA-256 `50fea4337a7fb28288846d4900ee16ad481c5c3d6f2e30d9bce43f65ca981c21`. Reports remain under `app/build/reports/tests/testDebugUnitTest/`, `app/build/reports/androidTests/connected/debug/` and `app/build/reports/lint-results-debug.html`. Evidence applies to the uncommitted N1-N4 working tree, not an unmodified committed revision. Temporary emulator stopped after validation.
- **Next: N5 qualification/alpha packaging.** Still open: API 29 and physical devices; full supported-media/provider corpus; ten-minute A/V offset measurement at start/middle/end; ten actual forced-process-kill recovery loops; real disk-full and long-running resource/thermal/service-timeout checks; independent review; signing, privacy/license/name/distribution clearance and signed alpha artifacts. CI remains deferred. M1 and `0.2.0` are not complete/released.

### Corto design implementation and verification (2026-10-29)

- Followed the supplied [asset-kit instructions](../assets/README.md) and [design plan](corto-design-plan.md), using Material 3 Views rather than migrating to Compose. Added the specified Material Components 1.12.0 and AndroidX splash-screen 1.0.1 dependencies. The visible name is Corto; `org.libreframe.app`, schemas, storage, URI grants and service actions remain unchanged.
- Imported all 61 supplied Android resource files. Hash comparison confirms only the theme XML was adapted with integration overrides; supplied font binaries, palette, typography, logos, mascot/icon geometry and other resources remain identical. Both packaged OFL files also match the supplied originals byte-for-byte.
- Applied semantic day/night colors, correct heading/body/control font roles, Material cards/buttons/dialogs and outlined trim fields while retaining existing field IDs and edit/recovery/export behavior. The root handles system bars, cutouts and IME insets. Day/night aliases select the light/reverse logotype and unbordered/sticker mascot. About Corto exposes complete offline font notices.
- Export uses the supplied monochrome notification symbol, coral tint and Corto title through the same notification factory tested by instrumentation. Real foreground-service behavior remains independently exercised by the existing service tests; notification drawer visibility is not assumed when permission is denied.
- Final command: `.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:connectedDebugAndroidTest --no-daemon --console=plain`. **Passed: 20 unit tests, 66 API 36 device tests (0 failures/errors/skips), debug assembly and lint (0 errors / 52 warnings).** Four new branding tests cover identity/icons/splash/notification, light/dark contrast and exact font roles, offline notices/recreation, and Material editor fields/autosave. The real output-picker cancellation test now waits for the actual external picker window and sends Back only while that window owns focus.
- Additionally ran all four branding tests through the Android instrumentation runner in dark mode with system font scale 2.0: **4 passed**. Manually inspected installed light/dark project screens and 200% dark-text scrolling: supplied logos/mascot choices, ink on coral, wrapped controls/text and system-bar spacing remain visible and usable. Restored night mode off and font scale 1.0 afterward. These checks are not a full accessibility, TalkBack, landscape or physical-device audit.
- Lint warnings: 29 unused supplied resources retained for the kit, 12 KTX suggestions, 8 dependency-update notices, 1 supplied splash-vector raster-size recommendation, 1 backup-rules notice and 1 SDK-level suggestion. No baseline/suppression was added; the warnings are not presented as a clean lint result.
- APK inspected for all seven bundled fonts and both OFL notices. The merged production manifest has no Internet permission or test fixture components. Debug APK SHA-256: `612807de778b0b683192dd406cd9188cc983de3f517b0027b4948e2d48de8b72`. Reports remain under the paths recorded for N4 above; evidence applies to the uncommitted working tree, not a published release.
- **B1-B4 delivered; N5 next.** No CI work, rendered-sticker/text/audio capability, package migration, signed alpha or trademark clearance is implied. All previously recorded broader qualification gates remain open.

### N5 local qualification and candidate packaging (2026-10-30)

- **Earlier baseline, before destination-grant hardening and expanded corpus:** 20 unit tests; 70 Android tests on each of API 29 and API 36 (0 failures/errors/skips); ten actual Android force-stop/cold-process recovery cycles per API. Full debug/release lint both report **0 errors / 52 warnings**. Ten-minute decoded references measured <= 42.729 ms A/V offset, and isolated 4 MiB real-ENOSPC checks passed on both APIs. The latest accepted revised results below supersede both API baselines. This baseline is not final proof of the grant fix. Exact fingerprints, APK hashes, gate limitations and commands are in [alpha qualification](alpha-qualification.md).
- API 29 exposed a real source-EOF preview issue: a completed player can report a stale position, leaving the position-only stop poll alive. Actual player completion now ends a source-tail preview, clears polling and announces a persistent accessible status. An EOF regression supplements the existing recreation/mid-boundary test; approximate playback is not presented as frame-accurate export evidence. Decoder errors also stop range polling and expose failure.
- Made test grants wait for the fixture activity's token-matched completion rather than a stale read-permission bit. Storage-failure tests now deny actual write access on both old/new `AtomicFile` implementations, preserving last-draft/no-service-start assertions; Android's selection of either supplied launcher icon is accepted.
- The dedicated test runner normally delegates to AndroidJUnitRunner. Its explicit qualification phases prepare an acknowledged edit and a real foreground-service job held by a test-owned provider. A JDK 17 host checks the live PID, force-stops the app, confirms termination and verifies a fresh process. Interrupted jobs retain exact destination/history, never become complete and do not auto-resume. Source hashes are unchanged; owned fixtures are cleaned and prior journals restored. Per-cycle logs and exact debug/test APK hashes are in `app/build/reports/qualification/api29/` and `api36/`. This does not claim coverage of every mid-write interruption or true disk exhaustion.
- Generated offline notices cover all 64 resolved runtime components, validate published/inherited POM licenses and preserve 18 archive notice/license entries, plus the supplied fonts. About Corto exposes the complete texts; both API suites verify the installed notice UI. Unknown/unresolved licenses fail rather than receiving a silent default.
- Opt-in `-PcortoAlpha=true` builds version `0.2.0-alpha01` / code 2; default development stays `0.1.0` / code 1. `:app:packageAlpha` bundles a release APK, checksum, source-file manifest, base commit/dirty flag, toolchain/API metadata, [release notes](alpha-release-notes.md), gate inventory and notices under `app/build/outputs/alpha/`. Candidate metadata explicitly says qualification is blocked. Exact artifact checksum is written beside its APK.
- Signing requires all four external environment variables and a keystore outside the repository; partial configuration and an in-repository path were tested and rejected. No key was generated, no credentials committed and no debug-key fallback added. Current candidate is **unsigned, not installable**. Debug-signing is only for the separate development/test APK; an external release certificate and update compatibility remain unverified.
- **N5 remains in progress:** full physical/media/provider qualification, whole-device/provider storage failures, peak memory/thermal metrics, approved signing/certificate/update checks, clean commit-linked release evidence and external distribution/legal/policy clearance remain open. Separate-context engineering review is complete, not independent external release approval. Hosted CI is still deferred. The deliverable is a local engineering package, not a signed alpha or public release; see [roadmap completion](roadmap-progress.md).

### N5 decoded reference and real ENOSPC hardening

- Real picker/recreation qualification also exposed concurrent `AtomicFile.openRead` deleting another wrapper instance's active `.new` file, preventing a cancellation from committing. App-private metadata reads/writes now share a process-wide lock. A multi-instance writer/reader stress regression checks complete records and the final acknowledged bytes; existing picker, denied-write and cold-process recovery checks retain their original assertions.
- Added a generated ten-minute, 64x64 H.264/AAC reference with visual/PCM markers at 2, 300 and 598 seconds. The independent decoder inspects actual image planes and PCM samples through EOS, asserts every marker within 50 ms, checks frame count/duration and original-source hashes, and emits machine-readable measurements with exact installed APK hashes.
- Added a JDK-only bounded-storage harness: an emulator-only 4 MiB tmpfs, app ownership/SELinux label, actual `ENOSPC`, byte-exact acknowledged drafts, rejected job submission/no service launch, failed export cleanup and successful saving after space reclamation. It checks filesystem identity/capacity before filling, refuses an existing mount directory, and requires cleanup/adb-root restoration. No shared or user disk is filled; this is not physical/global-userdata exhaustion.
- This found an API 29 muxer silently accepting failed writes and returning success with empty output. `TrimExporter` now releases/syncs and independently reads back the result before completion. It verifies codec configuration, dimensions/channels, orientation, all compressed bytes/counts and bounded timestamps/duration with a single bounded verification buffer. Verification failures use existing checked output cleanup and explicit errors.
- A controlled second-GOP/AAC regression covers a nonzero common origin. MP4 can place its first AAC packet at zero while preserving later shared timestamps; only that first packet gets a one-packet/50 ms cap. Other timestamps allow <= 1 ms container rounding. Duration checks distinguish video duration from the longest-track/movie duration. The ten-minute decoded A/V threshold remains unchanged at 50 ms.
- Commands, measured results, evidence paths and remaining limits are in [alpha qualification](alpha-qualification.md). After-decode PSS is not peak memory or physical/thermal performance. Broader media/provider/device qualification, signing and independent public-release clearance remain open.

### N5 destination-access ownership and offline corpus

- **Final revised qualification passed on both APIs.** The corpus uses a portable two-frame 25 fps / 80 ms fixture and a seventh platform-specific single-frame subcase (suite count stays 77). API 29's muxer generated its original one-frame fixture with zero-duration samples and no video `KEY_DURATION`; the passing subcase asserts the exact missing-duration error, unchanged source/drafts/output and a recorded rejection. It does not establish rejection of all valid external one-frame MP4s. API 36 exported all seven cases, including the original 40 ms frame. Production duration checks/container handling are unchanged; general API 29 single-frame support remains unqualified.
- Separate-context engineering review found retained destination grants could accumulate until Android prunes older source access. Schema-2 export jobs now record newly acquired permission bits before taking them, and keep ownership durable until checked release. Schema-1 records remain readable without guessing ownership.
- Worker cleanup releases grants only after output verification/descriptors/partial-file cleanup; no-worker start failures and cold-process recovery have corresponding release paths. Cleanup failure preserves ownership, exposes a logged/status error and blocks new starts until retry. Source/migration/pending-read requirements and pre-existing grants are preserved; completed output and destination history remain intact.
- Final revised qualification passed **77/77 tests per API**, zero failures/errors/skips, with `requireOffline=true`, plus targeted corpus 1/1 per API. Six positive-export cases decode 60 / 60 / 60 / 60 / 60 / 2 video frames (last duration 80 ms); the seventh exported one 40 ms frame on API 36 and records `rejected-missing-duration` on API 29. Both APIs used the same frozen application/test APKs and passed ten real force-stop/recovery cycles (`tenCycleGatePassed=true`), the ten-minute decoded reference (18,000 video frames / 28,125 AAC buffers; 42,728 / 42,729 / 42,728 microsecond offsets) and guarded 4 MiB real ENOSPC with volume removal/root-state restoration.
- Latest unit/lint results: **20 tests passed; debug/release lint each 0 errors / 53 warnings**. The additional unsuppressed `UseKtx` warning suggests `String.toUri` for an existing-style `Uri.parse` call. The fix also passed 31 targeted job/editor/grant tests. Historical 52-warning phase results above remain unchanged.
- Evidence paths under `app/build/reports/qualification/api29/` and `api36/` are `current-regressions/`, `av-sync.json`, `corpus.json`, `process-recovery/` and `storage-exhaustion/`. Final root XML/JSON shapes, statuses, A/V metrics, host flags and exact matching application/test APK provenance passed direct verification on both APIs; stale/missing API 29 root JSONs were repaired from the final persisted logs first. Fixture administration uses a test-only owner-process bridge; no production/main-manifest permission expansion masks grant release. Both helpers stopped cleanly, `adb devices` was empty, the dedicated API 29 AVD was deleted and the original API 35/36 AVDs were retained.
- The local engineering package passed `:app:packageAlpha` and verification of Corto `0.2.0-alpha01` / code 2 / minimum API 29 / target API 36 / no Internet permission. APK sidecar/properties checksums agree; all 125 source-manifest inputs, its metadata hash, three bundled documents and the dependency/two OFL notice entries match their source bytes. Expected `apksigner` exit 1 / `DOES NOT VERIFY` confirms the release APK is genuinely unsigned, not installable or publicly released. Exact hashes stay in generated sidecars, not this document; external signing/update, clean commit-linked evidence and public N5/M1 gates remain open.
- Added real-grant regressions and assertions across five actual foreground exports. The corpus additionally covers 1920x1080 landscape, 1080x1920 native portrait, 90/270-degree 720p AAC mono/stereo, 180-degree VGA, a two-frame 25 fps short clip and the platform-specific single-frame outcome. Explicit offline runs require airplane mode and no connected/default networks at case boundaries, with unchanged source/compressed-sample hashes and exported tracks decoded through EOS.
- The corpus uses original low-complexity synthetic documents and the production provider/store/export pipeline, not six complete on-screen preview/service workflows or a physical-camera/provider performance corpus. An initial API 36 run blocked by a System UI ANR was rejected; active-window failure diagnostics were added without weakening assertions or extending timeouts. Clean-boot UI health is checked before accepting a rerun.

### Sequence foundation verification (2026-10-30)

This is the authorized M2 **data-foundation subset**, not a timeline alpha or renewed N5 release qualification. Skills used: `corto-f01`, `corto-f64`, `corto-f65`, plus `corto-f70`/`corto-f74` for the one-clip export eligibility boundary. No rendering dependency was selected.

Checks on the final matching application/test APKs:

| Check | Actual result |
|---|---|
| `:app:testDebugUnitTest` | **27/27 passed**, zero failures/errors/skips; includes seven new sequence-model tests |
| `:app:assembleDebugAndroidTest`, debug compilation/packaging through connected tests | Passed |
| `:app:lintDebug` | **0 errors / 53 warnings**, no new warning count |
| Focused `:app:connectedDebugAndroidTest`, API 29 | **85/85 passed**, zero failures/errors/skips |
| Same focused selection and APKs, API 36 | **85/85 passed**, zero failures/errors/skips |
| Persisted evidence/APK/source checks and `git diff --check` | Passed; both API XML counts verified, APK hashes unchanged between runs, all 115 app-source input hashes matched |

The eight-class selection is `SequenceRecoveryTest` (12), `ProjectRecoveryTest` (14), `MediaRecoveryTest` (15), `EditorRecoveryTest` (11), `ExportCoreTest` (12), `ExportJobsTest` (11), `ExportDestinationAccessTest` (6) and `ExportServiceTest` (4). It covers exact v1/v2 migration/identity/timestamps, legacy empty display names, preserved originals/recovery copies, denied migration/save writes, conflicting recovery files, ten-clip round-trips, invalid/unknown graph data, backup/interrupted-write recovery, every-source/shared/uncertain grant accounting, unchanged media hashes, embedded old approvals, UI refusal of sequence tools, and existing one-clip trim/recreation/approximate-preview/decoded-export/service regressions. Sequence rejection asserts the specific missing-editor/renderer error and an untouched destination, not just any exception.

Final command selection (run with `ANDROID_SERIAL=emulator-5582` for the task-owned API 29 helper, then `emulator-5580` for the read-only API 36 helper):

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:connectedDebugAndroidTest '-Pandroid.testInstrumentationRunnerArguments.class=org.libreframe.app.SequenceRecoveryTest,org.libreframe.app.ProjectRecoveryTest,org.libreframe.app.MediaRecoveryTest,org.libreframe.app.EditorRecoveryTest,org.libreframe.app.ExportCoreTest,org.libreframe.app.ExportJobsTest,org.libreframe.app.ExportDestinationAccessTest,org.libreframe.app.ExportServiceTest' --no-daemon --console=plain
```

The API 36 final repeat used only `:app:connectedDebugAndroidTest` with the identical selector; all APK build tasks were up-to-date. API 29 fingerprint: `google/sdk_gphone_x86_64/generic_x86_64:10/QSR1.211112.011/13135432:userdebug/dev-keys`. API 36 fingerprint: `google/sdk_gphone64_x86_64/emu64xa:16/BE2A.250530.026.F3/13894323:userdebug/dev-keys`. Both helpers were stopped; only this task's newly created API 29 AVD was deleted. Existing AVDs and the earlier N5 archives were preserved.

Evidence: `app/build/reports/sequence-foundation/` contains final per-API JUnit XML/protobuf/exit codes, unit XML, debug lint XML, `results.json` with APK hashes/base commit and an explicit uncommitted-worktree label, and `source-inputs.json`. One intermediate logcat-copy attempt exceeded Windows path limits; final archives deliberately preserve XML/protobuf rather than claim complete logcat capture. VS Code's test tool did not discover Kotlin tests, so the existing Gradle runner was used. Existing SDK XML/deprecation warnings remain.

**Boundary at this earlier checkpoint:** no unresolved M1 code issue blocked the storage-only package, but broader physical/provider/global-storage/performance qualification, signing/certificate/update checks, clean commit-linked release evidence and external clearance remained open. The old N5 full-suite, ten-kill-cycle, long-A/V, ENOSPC, strict-offline and candidate results belong only to their archived pre-schema-3 APKs. The subsequent command subset below supersedes this checkpoint's next-work recommendation, not its frozen APK evidence.

### Command transaction verification (2026-10-30)

Delivered by two parallel implementation agents plus parent-owned application integration/QA. The command agent invoked F01/F03; the persistence agent invoked F64/F65/F01; parent integration additionally used F70. The user approved split identity/selection, single-record atomicity, monotonic revisions, explicit 100-entry/8 MiB admission bounds/reset, and reversible replacement of unchecked legacy mutation behavior.

| Final check | Actual result |
|---|---|
| `:app:testDebugUnitTest` after reducer/codec optimization | **64/64 passed**, zero failures/errors/skips; 37 new command tests plus the previous 27 |
| Debug application/test compilation and packaging | Passed, including `:app:assembleDebugAndroidTest` and final connected-test builds |
| `:app:lintDebug` | **0 errors / 53 warnings** |
| Focused command/storage/editor/grant/export suite, API 36 | **100/100 passed**, zero failures/errors/skips |
| Identical selection and matching APKs, API 29 | **100/100 passed**, zero failures/errors/skips |
| Persisted XML/protobuf, APK/source hashes and `git diff --check` | Passed; both APIs used unchanged application/test APK hashes; all **120 app-source input hashes** matched |

The final selection adds `CommandRecoveryTest` (10) and `CommandIntegrationTest` (5) to the previous eight-class 85-test selection. It verifies 100 accepted splits followed by 100 undo and 100 redo operations with exact reopen/restoration, race rejection between store instances, typed retry reconciliation, failed execute/undo/redo/reset atomicity, v1/v2/v3 original/migration preservation, unknown/incoherent state rejection, the exact 100-entry cap and exact 8 MiB UTF-8/first-byte-over boundary. Integration checks include real relink/undo/redo grants and unchanged source hashes, stale relink review, approval ABA rejection before destination access, failed-trim retry without duplicate history, and stale raw-input revision retention across activity recreation.

Existing one-clip trim/reopen, real grants, approximate bounded preview, picker cancellation, independently decoded sample-copy exports, foreground-service completion/backgrounding/cancellation/cleanup refusal and successive jobs also passed in the final selection. The tested split is **headless**, not a frame-accurate multi-clip export.

Commands used:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebugAndroidTest :app:lintDebug --no-daemon --console=plain
.\gradlew.bat :app:testDebugUnitTest --no-daemon --console=plain
```

Final API 36 used `ANDROID_SERIAL=emulator-5580` with `:app:lintDebug :app:connectedDebugAndroidTest`; API 29 used `ANDROID_SERIAL=emulator-5582` with `:app:connectedDebugAndroidTest`. Both passed this exact selector:

```powershell
'-Pandroid.testInstrumentationRunnerArguments.class=org.libreframe.app.CommandRecoveryTest,org.libreframe.app.CommandIntegrationTest,org.libreframe.app.SequenceRecoveryTest,org.libreframe.app.ProjectRecoveryTest,org.libreframe.app.MediaRecoveryTest,org.libreframe.app.EditorRecoveryTest,org.libreframe.app.ExportCoreTest,org.libreframe.app.ExportJobsTest,org.libreframe.app.ExportDestinationAccessTest,org.libreframe.app.ExportServiceTest'
```

All commands used `--no-daemon --console=plain`. Fingerprints remain the API-29/API-36 Google emulator builds recorded in the earlier checkpoint. Evidence is separate under `app/build/reports/command-transactions/`: final `api29/`, `api36/`, unit/lint XML, `results.json` with APK hashes/base commit and an explicit uncommitted-worktree label, and `source-inputs.json`. The old N5 and schema-3 archives were preserved.

The rejected initial API-36 run is retained in `api36-initial/` (**100 tests, seven failures**, not passing evidence). Three editor fixtures had injected new content/revision then restored old input; they now explicitly reopen fresh fixture content before intentional recreation checks. Four service setups had attempted unchecked post-import overwrite; they now commit a reviewed trim and approve its revision. No stale-input check, assertion or timeout was weakened.

The initial stress run also exposed redundant historical graph construction and JSON round-trips. These were removed while retaining all assertions and exact byte verification. The final 100-split/undo/redo/reopen case took **161.748 s on API 36** and **110.765 s on API 29**. Those are synthetic correctness-stress durations, not interactive latency, peak-memory, thermal or physical-device qualification. No low-memory responsiveness claim follows from the storage cap.

**Remaining boundary:** no timeline/undo UI, generalized multi-clip trim/ripple/gap policy, renderer dependency or multi-clip preview/export is enabled. Reset remains a headless API, and new history-limit failures remain explicit unaccepted edits. Full current-APK N5 qualification, physical/provider/global-storage/performance tests, ten kill cycles, long-A/V/offline/ENOSPC reruns, signing/certificate/update checks and external release clearance are not passed by this package. Next recommended package: a bounded shared preview/export renderer feasibility and compatibility spike with a reviewed dependency/license decision and independently decoded fixtures before exposing multi-clip tools.

### Current N5 schema-4 alpha requalification (2026-10-30)

The default next-phase prompt was executed as an engineering team, not as M2
feature expansion. The coordinator used F64/F68/F70/F74 for full media/UI
qualification; a recovery engineer used the matching skills for real process
death/storage checks; a separate release engineer owned unsigned provenance.
No application/test/harness source change was needed.

The generation is **`n5-schema4-alpha01-20261030`, `0.2.0-alpha01` / code 2**.
It uses application/test SHA-256 prefixes `9599E1122D62` / `E6D187E9B53D`,
not the development APK pair from the command checkpoint. All builds and host
helpers used `-PcortoAlpha=true`. Full hashes, retained APKs and **131 frozen
application/build/harness/license inputs** live under
`app/build/reports/n5-schema4-alpha01/`; checks before/after each host gate
confirmed that pair and every frozen input unchanged.

| Executed gate | Actual current-generation result |
|---|---|
| Unit tests; debug/application/test/release assembly | **64/64**, zero failures/errors/skips; all builds passed |
| Debug and release lint | Each **0 errors / 53 warnings** |
| Full strict-offline device suites | **106/106 per API 29/36**, zero failures/errors/skips; no instrumentation class filter |
| Additional verified dark mode / 200% text | **4/4 per API**, with actual night/font state captured |
| Supported-media corpus | Seven exports on API 36; six exports plus exact single-frame fixture missing-duration rejection on API 29; unchanged sources and strict-offline checks passed |
| Ten-minute decoded reference | Each API: **18,000 video frames, 28,125 AAC buffers**; offsets **42,728 / 42,729 / 42,728 us**, maximum **42.729 ms** |
| Real force-stop recovery | **10/10 cycles per API**, twenty kills total; exact acknowledged drafts/source and interrupted jobs retained |
| Guarded ENOSPC | Actual **4,194,304-byte** volume exhaustion per API, zero available blocks; drafts/source preserved, service start rejected, partial output removed, saving recovered |
| Host cleanup | Both APIs record `volumeRemoved=true`, `adbRootStateRestored=true`; no owned mount/directory/recovery sidecars; scratch removed |

Build command:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease :app:lintDebug :app:lintRelease -PcortoAlpha=true --no-daemon --console=plain
```

Full suites used `ANDROID_SERIAL=emulator-5580` / `emulator-5582` and:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest -PcortoAlpha=true '-Pandroid.testInstrumentationRunnerArguments.requireOffline=true' --no-daemon --console=plain
```

The additional branding selection was `org.libreframe.app.CortoBrandingTest`.
The recovery engineer ran the existing `TestProcessRecovery.java <serial> 10`
and `TestStorageExhaustion.java <serial>` helpers under JDK 17 with an owned
repository scratch directory, one gate at a time. Signing environment variables
were absent in build processes; no release signing was attempted.

Evidence includes full-suite XML/protobuf/exit codes, per-API decoded/corpus JSON
and raw qualification log, dark-mode settings/results, unit/both lint XML,
`host-summary.json`, and each host gate's properties, before/after hash receipts,
`freeze.json` and input manifest. Actual debug/test APKs are retained in `apks/`.
Previous flat host reports and all older N5/sequence/command evidence remain
separate historical archives. Candidate packaging and its release hash/source/
document/notice verification are distinct from the installed debug APK pair.

An initial API-36 helper's System UI ANR was rejected before tests; new clean
task-owned read-only API-29/API-36 profiles were used. API 29's locked night
setting initially did not activate; that first four-test run is not dark-mode
proof. The verified repeat ran after checking true night/200% state with normal
adb UID. Temporary root used only to set the owned helper's locked mode was
restored before tests. Both helpers were restored, stopped and their task-owned
profiles deleted; original AVDs remained intact.

The 64x64 long reference, short synthetic corpus and emulator UI checks are
correctness evidence, not peak memory, thermal, physical-provider or sustained
full-resolution performance. **Public N5/M1 remains open** for physical
reference workflows/provider quotas/performance, release signing/certificate/
update proof, a clean authorized commit and external distribution clearance.
CI remains deferred. No renderer, timeline UI or new feature was added.

## Reference-device plan

The validation plan names these actual device families; each must be acquired, checked for its exact model/OS/RAM/codec capabilities, and tested before any support claim:

| Purpose | Proposed device | Status |
|---|---|---|
| API-29-era low-memory baseline | Samsung Galaxy A01, 2 GB variant | Proposed only; exact variant and API-29 test image/device availability unverified |
| Approximately 8 GB midrange | Google Pixel 7a | Proposed only; physical device and sustained-preview results unavailable |
| High-end 4K/60/HDR path | Google Pixel 8 Pro | Proposed only; codec/profile support and output path not verified |

This list is a test plan, not evidence that these devices meet any acceptance target. Record exact device model, Android build/API, region, account context (none for local workflows), inspection date, source, temperature/thermal state, preview resolution, frame drops, and test media in any future benchmark.

## Milestones

M0 is incomplete: only import, metadata persistence/reopen, trim-range editing, preview, and best-effort sample-copy export exist. The text-overlay and audio-mix steps of the requested M0 vertical slice are not implemented.

The [release roadmap](release-roadmap.md) defines M1–M5 deliverables and release gates. M1 prioritizes build verification, recoverable drafts, media access, and reliable single-clip export for a proposed `0.2.0` alpha. M2 introduces the timeline and shared render graph; M3 completes the manual text/audio vertical slice; M4 adds layers and manual subtitles; M5 qualifies a public-beta candidate. This ordering supersedes expanding the M0 slice immediately. Every phase excludes AI features and requires separate implementation and verification against the feature matrix; do not infer completion from this scaffold or plan.
