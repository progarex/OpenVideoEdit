---
name: corto-f36
description: "Use for Corto F36 future local voiceover recording, just-in-time microphone permissions, route latency/monitoring, take review, interruption salvage and owned recording cleanup."
---

# F36 - Voiceover with permissions, latency/monitoring, interruption recovery

## Context and prerequisites
- Read [F36 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; do not add/request microphone permission in current M1-M5.
- Require F35 insertion, F01 timing and durable take ownership F64/F65.

## Engineering recipe
1. Design explicit permission rationale, denial and permanent-denial recovery.
2. Record only after affirmative action into app-owned files with atomic take journal.
3. Build take ribbon with stable Record/Stop labels, countdown and Listen/Retake/Keep.
4. Store intended anchor, format and measured supported-route latency policy.
5. Stop safely on calls/focus/route/background/storage interruption with exact reason.
6. Offer partial salvage only after container validation; never auto-insert incomplete takes.
7. Commit Keep plus track insertion in one durable transaction.
8. Preview/export identical accepted audio/offset; clean only owned rejected takes.

## Test gates
- Denial never traps editing; no microphone access before affirmative action.
- Publish loopback latency per route; claim <=one-frame alignment only for qualified routes.
- Test process loss, route disconnect, storage-full, feedback warnings and validated salvage.

## Boundaries
- No cloning, synthesis, transcription or voice identity data.
- F34 prompter/F40 DSP are separate optional proposals; recorder never owns export jobs.
