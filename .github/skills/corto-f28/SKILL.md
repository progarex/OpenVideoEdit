---
name: corto-f28
description: "Use for Corto F28 manual subtitles, user-authored/imported cue text, explicit caption timing, cue ledger, IME recovery and burn-in parity. Never automatic speech captions or recognition."
---

# F28 - Manual subtitles; historical on-device speech-caption target excluded

## Context and prerequisites
- Read [F28 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- M4 manual cues only; speech recognition/automatic captions are permanently excluded.
- Require F25 text and F01 timing; F31/F33 are downstream operations/adapters.

## Engineering recipe
1. Define stable cue IDs, exact text, integer-microsecond intervals and style references.
2. Build manual cue ledger with numbered rows and labelled start/end fields.
3. User-triggered playhead-to-boundary buttons show the chosen exact time.
4. Validate end > start and declared overlap/out-of-sequence policy with cue-specific errors.
5. Preserve raw IME/text/timing drafts while acknowledging only durable accepted cues.
6. Keep captions editable when media is missing; block dependent preview/output honestly.
7. Render shared shaping/wrapping and identical end-exclusive cue spans in preview/export.
8. Restore IDs/selection after recreation and preserve originals on failed saves.

## Test gates
- Cues appear/disappear within one frame and exact Unicode text survives reopen.
- Cover invalid/overlap intervals, ten-cue edits, failed saves and IME recreation.
- Audit UI/dependencies/manifests for any speech/alignment/translation/model path.

## Boundaries
- No transcription, automatic timestamps, generated text or inference SDK.
- Label entry Manual captions; never infer recognition from local/offline operation.
