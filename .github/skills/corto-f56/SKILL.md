---
name: corto-f56
description: "Guard Corto F56 script-to-video and automatic semantic media assembly exclusion. Use to block text-to-shot generation, automatic stock/narration/caption assembly and route only to explicit manual sequence/text/audio editing."
---

# F56 Script-to-video scope guard

## Trigger and prerequisites
- Use for script assembly, automatic storyboard, text-to-shot or generated edit requests.
- Read [F56 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F56 is excluded; no postponed generator pipeline.
- Ordinary manual timeline tools do not authorize semantic assembly.

## Boundary review
1. Reject script-to-shot mapping, generated-scene contracts and automatic media retrieval.
2. Reject synthesized narration, speech captions and hidden stock/service dependencies.
3. Route to F01 explicit clip selection/order and separately approved F25/F35 manual content.
4. Design build-your-sequence guidance, not a generate-story wizard.
5. Require source IDs and explicit user commands for every permitted sequence segment.
6. Preserve unsupported generated nodes and block incomplete full-fidelity export.
7. Restore manual accepted commands after death; no delayed generated assembly can arrive.

## Exclusion tests
- Verify pasted scripts never launch media search, generation jobs or downloads.
- Trace every output segment to supplied media and an accepted manual command.
- Test offline import/cancel/recovery and unchanged originals.
- Ensure missing generated content fails instead of flattening to a fake completed draft.

## Stop conditions
- No automatic assembly architecture, semantic selector or later scheduling.
- F52 slot replacement remains explicit if separately approved, never a covert script reader.
