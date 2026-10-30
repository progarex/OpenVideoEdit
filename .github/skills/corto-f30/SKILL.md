---
name: corto-f30
description: "Scope-guard only for Corto F30 caption translation, language detection, bilingual layouts, local translation models or remote translation services. Preserve user-written multilingual text without implementing translation."
---

# F30 - Caption translation and bilingual layouts using licensed local models or funded backend

## Scope guard only
- Read [F30 boundary](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Matrix status is Excluded; licensed/local models and funding do not change the boundary.
- Manual bilingual layout is unscheduled; no implementation or schedule is proposed.

## Review procedure
1. Identify generated translation, semantic language detection or synchronized bilingual workflow.
2. Reject translation SDK/model/download/service/account additions.
3. Preserve F25/F28 user-written/imported multilingual text and normal Unicode/RTL support.
4. State that Corto neither generates translations nor certifies language accuracy.
5. Limit locale metadata to explicit rendering/direction, never inferred source language.
6. Reject unsupported translation nodes while preserving original recovery copies.
7. Report unsupported bilingual import layout rather than silently flattening it.
8. Do not frame a future service or offline model as a deferred solution.

## Enforceable gates
- Assert no Translate/automatic-language/bilingual-auto-layout actions in all UI entry paths.
- Audit manifests/dependencies/assets for models, services and network additions.
- Round-trip multilingual user text without generated/replaced words.

## Allowed boundary
- A field accepting multiple scripts is typography, not a bilingual editor.
- Ordinary RTL/fallback improvements cannot authorize translation tooling.
