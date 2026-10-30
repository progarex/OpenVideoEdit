---
name: corto-f55
description: "Guard Corto F55 AI script/idea writing, brainstorming, rewrite and completion exclusion. Use to reject writing models/services and preserve only blank manual user-authored text fields or authorized pasted scripts."
---

# F55 Writing-assistant scope guard

## Trigger and prerequisites
- Use for write-my-script, idea generation, rewrite, summarization or autocomplete.
- Read [F55 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F55 is excluded, not a later assistant milestone.
- Boundary review only; manual text tools remain separately scoped.

## Boundary review
1. Reject prompt/response/conversation/model schemas and writing jobs.
2. Reject inference libraries, completion endpoints, downloads and remote text submission.
3. Offer F25/F28 blank manual fields or authorized paste without generated suggestions.
4. Design start-with-your-own-words copy; placeholders cannot masquerade as project content.
5. Preserve exact accepted characters and distinguish static instructions from user text.
6. Treat pasted markup/URLs as inert data; no command execution.
7. Restore accepted manual text after cancellation/death and preserve unsupported assistant metadata inertly.

## Exclusion tests
- Inspect dependencies, commands and assets for writing/completion paths.
- Verify typing/paste offline never queues generation or sends private text.
- Test cancel/reopen with exact character preservation and no inserted suggestions.
- Future rendered text must match accepted user text, not a generated replacement.

## Stop conditions
- No writer architecture, prompt engineering workflow or later scheduling.
- Static educational examples require rights review and clear labeling, not model assistance.
