---
name: corto-f68
description: "Plan/review Corto F68 SAF/scoped-storage import, durable URI grants, provider preflight, confirmed relink and photo-copy decisions. Use for revoked grants, picker recovery, readable media probing and protected source access."
---

# F68 Recoverable media access

## Trigger and prerequisites
- Use for import grants, provider errors, picker results, missing sources or photo-picker durability.
- Read [F68 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning/review only; M1 durable video subset exists, photo/copy strategy remains separately unscheduled.
- Ground in MediaAccess/SourceMedia/ProjectMedia and F64 pending-picker journal.

## Feature procedure
1. Require offered content-URI read/persistable flags and verify retained grants before accepting a source.
2. Probe readable track/duration/metadata off the UI thread; never infer a filesystem path.
3. Design access-ticket Views naming provider requirements and actionable Retry/Relink failures.
4. Revalidate before preview/export; distinguish grant/name-duration checks from export fingerprint identity.
5. Review replacement bounds/identity before atomic relink and reject stale activity-result context.
6. Restore pending picker only; death/cancel cannot create an acknowledged broken source or leak grants.
7. For future temporary photo grants, decide bounded private-copy/hash/ownership policy before claiming durability.

## Tests and gates
- Exercise actual OS grants, read-only provider, revocation, same-URI regrant and unavailable remote provider.
- Test cancelled/stale picker, process death and grant release with shared/uncertain references.
- Keep current fixture evidence distinct from unpassed broad physical/provider/photo qualification.
- Verify every error retains the draft and no metadata action deletes provider originals.

## Boundaries
- No broad storage permission fallback, DRM bypass, automatic remote fetch or assumed offline provider.
- Storage recovery remains usable when media access fails; avoid consumer-feature dependency cycles.
