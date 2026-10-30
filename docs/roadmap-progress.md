# Roadmap completion

Updated: 2026-10-30. Development version: `0.1.0`; internal candidate: `0.2.0-alpha01`.

## Completion boundary and next phase

The **local engineering package is verified**, not a signed alpha or public-release approval. N1-N4 implementation, Corto B1-B4 and N5 local qualification/packaging are delivered. Both API evidence archives and the unsigned candidate passed identity, checksum, documentation/notice and all **125 source-input** checks. Public N5/M1 release gates remain open.

**Next: finish N5 release qualification** — physical low-memory/midrange full workflows, broader media/provider/storage checks, performance baselines, external signing/certificate/update checks, clean commit-linked evidence and legal/policy approval. CI is explicitly deferred. M2's sequential timeline/renderer follows M1's release gates; it has not started.

## Already present

- Single-video import and playback preview.
- Non-destructive numeric trim ranges.
- Explicit project save/list/reopen.
- MP4 sample-copy export with source audio.

## Added in M1 / N1

- Verified the existing toolchain; pinned Build Tools 36.0.0.
- Verified the Gradle wrapper JAR and added distribution checksum validation.
- Added CI for unit tests, debug APK assembly, and lint, with commit-linked logs, reports, APK, and checksum.
- Fixed exporter sample-flag conversion; reject encrypted, partial-frame, and unknown samples explicitly.
- Added five regression tests; removed silent default Android API values in unit tests.
- Updated build instructions and verification evidence.

## Added in M1 / N2

- Autosave valid trim edits before showing "saved"; retain invalid/failed-save input.
- Validate project schemas and preserve version-1 originals during migration.
- Show unreadable/newer projects, with retry and byte-exact original-file copy.
- Restore the editor and pending document picker across recreation.
- Keep export ownership across rotation; record interrupted jobs after owner/process loss.
- Keep an explicit recovery copy when resetting a corrupt editor journal.
- Give trim fields distinct accessible labels and preserve microsecond timing.

## Added in M1 / N3

- Check saved read grants and real video metadata without blocking the UI.
- Keep missing/revoked-source drafts editable; block export until source access is valid.
- Relink within the same project, with explicit source/trim confirmation.
- Preserve fitting trims; confirm end-clamping or full-range reset for shorter replacements.
- Restore pending replacement confirmation across recreation/reopen.
- Delete project metadata/migration copies, never original media.
- Release only unused read grants; retain shared or uncertain references.

## Latest verification

Both APIs passed the revised full suite and host gates on the same frozen application/test APKs. Six positive-export cases include a two-frame 80 ms clip; a seventh exports a 40 ms frame on API 36 and explicitly rejects API 29's muxer-generated missing-duration fixture. General API 29 single-frame support remains unqualified.

- **20 unit tests and all 77 device tests on each of API 29 and API 36 passed**, with zero failures/errors/skips.
- Each API passed **ten real forced-process-death recovery cycles** on the same frozen APKs as its full suite.
- Both APIs decoded all ten-minute A/V markers: maximum offset **42.729 ms**, below 50 ms.
- Both APIs passed guarded 4 MiB real ENOSPC; drafts/sources survived, failed output was removed and the volume/root state was restored.
- Six positive-export cases passed strict offline checks on both APIs; the seventh exported on API 36 and was safely rejected for fixture-specific missing duration on API 29. Media coverage is partially closed, not physical/provider or full UI/service qualification.
- Debug/release **lint: 0 errors / 53 warnings each**; unsigned candidate identity, checksums and all 125 source inputs verified.
- Four Corto tests also passed in dark mode at 200% text; light/dark project screens and large-text scrolling visually checked.
- Real foreground-service exports continue after backgrounding; cancellation, cleanup refusal and five successive jobs tested.
- Small generated H.264/AAC mono/stereo outputs independently extracted/decoded; effective-range preview and unchanged source hashes checked.
- Existing storage, autosave, relinking, recreation and real export-picker cancellation tests still pass.
- The grant fix also passed 31 targeted job/editor/grant tests. Separate-context engineering review is complete, not external public-release approval.
- Whole-device/provider storage failures, broader corpus and physical-device qualification remain open.
- CI is deferred; no additional CI work in N2-N5 or Corto branding.

## Added in M1 / N4

- Review and confirm requested/effective sync-sample bounds before selecting output.
- Preview the effective range, explicitly labelled approximate Android playback.
- Validate a narrow Baseline H.264 SDR/CFR + optional AAC-LC envelope; reject unsupported inputs.
- Copy complete GOPs with common audio/video timestamps and bounded memory.
- Detect stale approved content and protect original/aliased source destinations.
- Persist approved jobs, state and destination history; reject overlaps and destination reuse.
- Run exports in a foreground service across rotation/backgrounding, with cancellation and optional notifications.
- Recover unfinished jobs as interrupted; restart only into fresh output documents.
- Verify output cleanup or report its exact URI when deletion is refused/unverifiable.

## Added: Corto identity and design (B1-B4)

- Applied the supplied asset-kit instructions and recorded the [design plan](corto-design-plan.md).
- Renamed the visible app Corto; kept the package/data identity so drafts and permissions stay intact.
- Added supplied launcher icons, splash, logos, contextual mascots and export-notification branding.
- Applied Material 3 light/dark colors, Nunito headings and Nunito Sans controls/body text.
- Styled project cards, outlined trim fields and dialogs; added system/keyboard insets and large-text scrolling.
- Bundled both complete offline font licenses and exposed them in About Corto.
- Preserved storage, recovery, preview and foreground export behavior; no new editing tools or network access.

## Added in M1 / N5 (local qualification and packaging)

- Added a reusable host-driven cold-process test; confirmed acknowledged edits, unchanged sources and interrupted service jobs after actual Android force-stop.
- Qualified the existing suite on API 29 and API 36; fixed grant synchronization and platform-dependent storage-failure test fixtures.
- Fixed preview completion at source EOF when Android reports a stale playback position; added accessible preview status and a regression test.
- Added ten-minute decoded flash/tone A/V checks and a bounded 4 MiB real-ENOSPC harness.
- Fixed silent muxer write failures with output sync and compressed-sample/timing read-back before completion.
- Serialized atomic metadata readers/writers across instances; added concurrency and nonzero-GOP/AAC-origin regressions.
- Added six full-resolution/rotation/short-clip provider cases with saved-trim/reopen, unchanged compressed samples and explicit airplane-mode checks.
- Fixed destination-grant accumulation found by a separate-context review: durable permission ownership, worker/recovery cleanup, preserved source access and explicit cleanup retry.
- Added offline notices for all 64 resolved runtime modules, including upstream notice texts and both font licenses.
- Added `0.2.0-alpha01` candidate packaging, APK/source checksums, Git provenance, release notes and a [qualification report](alpha-qualification.md).
- External signing is optional and fail-closed; no key was generated or credentials committed. The current release candidate is **unsigned and not installable**.

## Still open

- **N2 qualification:** broader interruption/storage checks.
- **N3 qualification:** broader provider/device corpus.
- **N4 qualification:** broad media/provider/device corpus.
- **N5 in progress:** approved signing key, physical-device workflows, broader media/provider/global-storage checks, performance baselines and release clearance.
- **N6:** optional project-list polish.
- **M2-M5:** not started.

**M1 is in progress, not complete.** No signed `0.2.0` alpha or public release yet.

Details: [roadmap](release-roadmap.md) and [verification record](architecture.md).
