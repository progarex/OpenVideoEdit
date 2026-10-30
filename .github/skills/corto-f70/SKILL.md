---
name: corto-f70
description: "Plan/review Corto F70 export profiles, requested/effective bounds, immutable approvals, service-owned durable jobs, cancellation and output cleanup. Use for sample-copy limits, foreground execution, stale source checks and honest export status."
---

# F70 Trustworthy export

## Trigger and prerequisites
- Use for export review, profile decisions, duplicate jobs, cancellation, timeout or partial-output cleanup.
- Read [F70 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning/review only; M1 safety exists, M2 renderer/M5 profiles remain gated.
- Ground in ExportPlanner/ExportApproval/ExportJobs/ExportJobStore/ExportService/TrimExporter.

## Feature procedure
1. Show requested/effective complete-GOP bounds on an export-boarding-pass View before destination selection.
2. Require confirmed immutable source fingerprint/range and fresh empty seekable read/write destination.
3. Persist job/destination identities before service start; reject overlap/stale approvals and attach UI to live owner.
4. Replan/check fingerprint before execution; never treat approximate preview as export proof.
5. Distinguish CANCELLING from CANCELLED and verify owned cleanup or show exact surviving URI.
6. Cold unfinished jobs become INTERRUPTED; retry reapproves and selects new output, never partial resume.
7. Qualify future shared-graph SDR renderer before exposing profile controls; preserve job history in migrations.
- Specify width/height, rational FPS, bitrate policy, codec/profile and measured capability-probe contract; 4K/60 is unscheduled beyond M5.

## Tests and gates
- Test duplicate start/cancel races, notification denial, service timeout, source changes and cleanup refusal.
- Independently decode effective bounds within one frame/audio packet.
- Measure ten-minute <=50 ms A/V at start/middle/end; retain open physical/signing/N5 gates.
- Exercise real background/kill behavior and ensure no failed/interrupted job becomes COMPLETE.

## Boundaries
- Current path is progressive SDR Baseline H.264 CFR <=1080p30, optional AAC-LC; no renderer exists.
- No guessed percentages, compressed-concatenation substitute, silent quality fallback or source overwrite.
