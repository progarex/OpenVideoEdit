---
name: corto-f14
description: "Scope-guard only for Corto F14 subject segmentation, automatic cutout, background replacement and temporal matting requests. Use to reject excluded AI/model workflows and preserve manual mask/chroma-key boundaries."
---

# F14 - Temporally consistent subject segmentation, cutout, replacement, correction

## Scope guard only
- Read [F14 boundary](../../../docs/feature-plans/f01-f38-editing.md), [guide](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Matrix status is Excluded; no implementation or schedule is authorized.
- Offline inference, licensed weights and future phases are not exceptions.

## Review procedure
1. Identify whether the request infers subjects, semantic masks or temporally recognized foreground.
2. Reject implementing that capability, including hidden SDK/model acquisition.
3. Keep app UI free of Auto cutout/Subject isolate actions and deep links.
4. Reject unsupported segmentation nodes explicitly without changing recoverable original files.
5. Offer only separately eligible F12 manual geometry or F13 deterministic color key.
6. Describe those tools as planned/unscheduled unless actual shipping evidence exists.
7. Preserve draft/source data and exact diagnostics when an unsupported operation is rejected.
8. Record boundary evidence without proposing models, services or implementation work packages.

## Enforceable gates
- Audit manifests/dependencies/assets for inference, models, downloads and network additions.
- Assert absence of excluded menu, accessibility and deep-link actions.
- Exercise unknown-node recovery and unchanged original/project-copy protection.

## Allowed boundary
- User-selected geometry/color is not subject understanding.
- No semantic-region, person-ID, matting or background-recognition pipeline may be added.
