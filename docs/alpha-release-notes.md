# Corto 0.2.0-alpha01 candidate

Internal local engineering package, **not a released or fully qualified alpha**. Default development builds remain 0.1.0. Build with `-PcortoAlpha=true` only when producing a candidate. Separate-context engineering review is complete, not external public-release approval; CI is deferred.

## Included

- Single-video import/preview and non-destructive numeric trimming.
- Durable draft autosave, schema recovery, confirmed source relinking and metadata-only project deletion.
- Schema-4 atomic sequence/revision/history/selection records, protected v1/v2/v3 migrations, headless split/undo/redo and revision-safe one-clip trim/relink. Multi-clip controls and rendering are not exposed.
- Reviewed full-GOP export bounds, original-source protection, durable foreground export jobs and checked output cleanup.
- Corto Material 3 light/dark design, bundled fonts and complete offline font/runtime dependency notices.
- Accessible effective-preview state and reliable source-EOF completion, verified on API 29 and API 36.
- Output sync/read-back before reporting completion, including compressed-sample integrity, timing and checked cleanup when a platform muxer silently loses writes.
- Durable ownership and cleanup of newly acquired export permissions, preserving saved-source access and surfacing retryable cleanup errors instead of accumulating destination grants.
- Six positive-export provider/store/planner/exporter cases passed on both APIs: full-resolution landscape/native portrait, rotation, AAC mono/stereo and a two-frame 25 fps / 80 ms short clip; compressed samples, decoded EOS and unchanged sources are checked. A seventh subcase exported the original 40 ms frame on API 36 and passed explicit missing-duration rejection of API 29's muxer-generated zero-duration fixture. This does not reject all valid externally generated one-frame MP4s on API 29; general support there remains unqualified. Strict offline checks require airplane mode and no default/connected networks at every case boundary. These are not complete UI/service workflows or physical/camera/provider qualification.

## Known limits

- Current alpha qualification uses one frozen `0.2.0-alpha01` application/test pair across both APIs and the host gates. The release candidate has a separate unsigned APK hash and source/document/notice verification; this is not signed/public alpha approval.
- Progressive SDR Baseline H.264 CFR, at most 1080p30; optional AAC-LC mono/stereo. The entire envelope is not yet device-qualified.
- Sample copying includes complete GOPs, not arbitrary frame-accurate cuts. Preview is approximate.
- No timeline, multi-clip preview/export, visible undo/history-reset controls, text/effects/sticker rendering, audio mixing or AI. Internal sequence/command data is not a consumer multitrack editor.
- Retained history is bounded to 100 entries and serialized project state to 8 MiB. Over-limit proposals remain explicitly unaccepted without pruning; reset is currently a headless API.
- No automatic resume of interrupted exports; inspect any identified partial output and choose a fresh document.
- Current qualification passed **64 unit tests and all 106 device tests per API**, zero failures/errors/skips, plus **four verified dark/200% tests per API**, ten real process-death cycles per API, ten-minute decoded A/V checks (maximum **42.729 ms**) and guarded **4 MiB real ENOSPC** on the matching alpha application/test APKs. Debug/release lint each reported **0 errors / 53 warnings**. Physical-device workflows, broader media/provider/global-storage coverage, peak-memory/thermal baselines, signing/certificate/update checks, clean commit-linked evidence and external public-distribution reviews remain blockers.
- An unsigned APK is **not installable**. A debug APK is a separate development build, not a signed alpha.

See [qualification and packaging](alpha-qualification.md) for evidence, signing instructions and remaining gates. No account, payment, watermark or application network access is introduced.
