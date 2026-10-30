---
name: corto-f37
description: "Use for Corto F37 future local searchable music/SFX library, redistribution/export rights, creator attribution, asset hashes, audition focus and offline catalogue tests."
---

# F37 - Searchable redistributable music/SFX with export rights

## Context and prerequisites
- Read [F37 plan](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Post-M5 unscheduled; M3 only supports user-supplied music.
- Require F35 insertion and F75 rights/free-access review.

## Engineering recipe
1. Admit only individually reviewed redistribution/export-use licenses and complete notices.
2. Version local catalogue records with hash, creator, source, attribution and tags.
3. Build sound-passport cards, local text/tag filters and accessible audition controls.
4. Empty catalogue honestly reports no bundled sounds.
5. Validate content hash/rights before insertion; unclear rights block inclusion.
6. Snapshot accepted asset/rights version so catalogue updates cannot replace old project sounds.
7. Keep search index disposable and audition bounded with audio-focus restoration.
8. Persist inserted references through F64/F65 and export original approved audio via F35.

## Test gates
- Every distributed file has reviewed app redistribution and exported-use rights.
- Exact search fixtures and hash mismatch errors behave deterministically offline.
- Test audition cancel/focus, reopen, TalkBack license access and 200% text.

## Boundaries
- No marketplace, download service, account, payment or semantic recommendation model.
- Do not describe audio as universally rights-free or assume supplied assets include music.
