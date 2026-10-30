---
name: corto-f69
description: "Plan Corto F69 bounded preview thumbnails/waveforms, adaptive quality, cache budgets and preview-only proxies with original-source export. Use for LRU ownership, stale-cache keys, memory/thermal profiling or scrub responsiveness gates."
---

# F69 Preview and derived-data budgets

## Trigger and prerequisites
- Use for thumbnail/waveform caches, proxies, preview adaptation, eviction or performance qualification.
- Read [F69 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; M2 thumbnails/M5 cache qualification do not imply current proxy support.
- Require F68 originals and F64 identity/jobs; F03/F70 are optional consumers.

## Feature procedure
1. Define cache keys from fingerprint/range/dimensions/color/algorithmVersion and bounded byte ownership.
2. Specify atomic rebuildable entries, LRU eviction and no deletion of drafts/originals.
3. Design quality-compass Views distinguishing preview resolution from export quality and source availability.
4. Require proxy approval with size/capability disclosure; manifest exact source/timebase mapping.
5. Use durable service-owned proxy jobs only where appropriate; cancellable small requests stay lifecycle-bound.
6. On death discard incomplete derivatives and validate completed keys; missing originals block full export.
7. Allow cache invalidation during migration without changing accepted graph/source data.

## Tests and gates
- Measure proposed M5 warm p95 scrub <=250 ms and >=95% frames over 60 s 1080p30 on declared midrange.
- Complete ten-minute export without OOM on qualified physical classes and publish memory/thermal metrics.
- Test low storage/memory, stale fingerprints, corruption, kill/cancel and shared cache removal.
- Independently verify exports use originals, never silently proxy resolution.

## Boundaries
- Current 32 MiB sample cap is not proxy/adaptive-preview evidence.
- No source upload, external cache URL, silent export degradation or unmeasured performance claim.
