---
name: corto-f03
description: "Use for Corto F03 timeline ruler, frame-accurate scrubbing, snapping, thumbnails, waveforms, zoom anchoring, selection, command undo/redo and bounded cache performance."
---

# F03 - Zoomable, accurate timeline with scrubbing, snapping, thumbnails, waveforms, selection, undo/redo

## Context and prerequisites
- Read [F03 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Legacy VideoView playback remains approximate. A bounded shared Media3 paused-frame renderer and durable F01 commands exist; exact UI claims require a current graph/generation-bound native presentation receipt.
- Selection and command history are distinct: durable navigation must not add an undo entry, prune redo, or change project content. General timeline/caches and physical M5 performance remain separate work.

## Engineering recipe
1. Project microsecond graph intervals onto pixels; never persist pixel-derived timing.
2. Anchor zoom at playhead time and provide numeric Go to time/frame-step controls.
3. Build virtual accessibility nodes for ruler clips/handles plus labelled snap bypass.
4. Generation-tag seek requests so stale decoded frames cannot win.
5. Key bounded thumbnail/waveform caches by source fingerprint, range and preview profile.
6. Consume F01 inverse commands; persist command cursor and selection before acknowledgement.
7. Display exact timestamps only for confirmed presented frames; retain approximate labels otherwise.
8. Keep proxy/cache files disposable and export from originals.

## Test gates
- Random qualified CFR seeks resolve within one frame; stale seek completion never changes display.
- Verify 100 undo/redo commands, restored selection and strict cache byte caps.
- M5 physical-profile target: warm-cache p95 scrub <=250 ms, reported as measured evidence only.

## Boundaries
- Waveform summaries do not authorize speech recognition or silence removal.
- No Compose migration, unbounded bitmap retention or preview proxies used as export sources.
