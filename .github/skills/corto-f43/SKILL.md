---
name: corto-f43
description: "Guard Corto F43 text-to-speech exclusion, TTS voices, pronunciation engines and voice packs. Use to reject synthesis including Android system TTS as an export path, and retain only manual text or authorized audio import."
---

# F43 Text-to-speech scope guard

## Trigger and prerequisites
- Use for read-text-aloud export, synthesized narration, TTS engines or voice catalogs.
- Read [F43 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F43 is excluded throughout; planning is boundary review only.
- Accessibility screen-reader speech is not project narration or an export capability.

## Boundary review
1. Reject synthesis nodes, voice packs, platform TTS export bindings and voice downloads.
2. Keep user text silent unless a real supplied audio source exists.
3. Offer F25/F28 manual text or F35/F68 ordinary authorized recording import.
4. Design your-words-your-recording limitation with distinct Add text and Import recording actions.
5. Preserve manual text on cancelled imports and restore only ordinary picker state after death.
6. Preserve unsupported voice metadata without engine lookup or automatic replacement.
7. Keep F36 recording permission review separate and unscheduled; do not add it here.

## Exclusion tests
- Check manifest/dependencies for TTS service bindings, synthesis SDKs and download hooks.
- Verify typing text never creates audio, playback or a synthesis job on API 29/36.
- Test cancelled/revoked-grant imports while accepted text remains intact.
- Inspect permitted output audio for supplied sources only.

## Stop conditions
- No synthesis recipe, pronunciation pipeline, voice selection implementation or later scheduling.
- Do not treat installed Android voices as permission to bypass the exclusion.
