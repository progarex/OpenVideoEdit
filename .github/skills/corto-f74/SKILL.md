---
name: corto-f74
description: "Plan/review Corto F74 qualified output containers/codecs, MP4 H.264/AAC, timestamp alignment and independent decode checks. Use for format compatibility, sample flags, future render/sidecar capability tables and explicit unsupported-format errors."
---

# F74 Verified output formats

## Trigger and prerequisites
- Use for codecs/containers, profile choices, muxed timestamps, sample flags or extra-format requests.
- Read [F74 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning/review only; M1 narrow copy, M2 rendered H.264/AAC and M4 subtitle subsets have separate gates.
- Ground in ExportPlanner/SampleCopyFlags/TrimExporter; require F70 jobs and F68 sources.

## Feature procedure
1. Design format-specimen-card Views naming actual container/codecs/dimensions/timing and limits.
2. Preserve accepted progressive SDR Baseline H.264 CFR <=1080p30 with optional AAC-LC mono/stereo copy bounds.
3. Reject encrypted/partial/unknown samples, reordered/VFR timing and unsupported profiles before output.
4. Specify future versioned capability table including MIME/container/profile/bit depth/rate/channels/graph support.
5. Require shared-graph encoder output validation; never fake conversion by changing an extension.
6. Separate sidecar subtitles from burn-in and treat WAV/M4A/images/GIF/projects as unscheduled paths.
7. On death/cancel preserve exact destination status and require fresh retry with verified cleanup.

## Tests and gates
- Independently inspect streams/profile/PTS and decode every fixture within effective frame/packet tolerance.
- Test no-audio, AAC mono/stereo, tiny/tail clips, malformed tracks and provider failure.
- Measure ten-minute <=50 ms A/V at start/middle/end; small fixtures do not satisfy that gate.
- Qualify physical codec/provider behavior and licensing before adding format controls.

## Boundaries
- No silent fallback/transcode, DRM bypass, encoder download or broad format-support claim.
- F33/F35/F45 outputs are optional approved consumers, not current renderer capabilities.
