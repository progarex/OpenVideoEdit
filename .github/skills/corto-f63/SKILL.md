---
name: corto-f63
description: "Plan Corto F63 deterministic frame-difference/histogram scene boundaries, manual organization and reviewed rough-cut commands. Use for technical shot seams, candidate markers and pinned manual edits; non-AI subset unscheduled beyond M5."
---

# F63 Deterministic scene boundaries

## Trigger and prerequisites
- Use for technical scene cuts, frame-difference analysis, contact sheets or manual grouping.
- Read [F63 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; deterministic subset is explicitly unscheduled beyond M5.
- Require F03 timing, F64 revisions and F68 sources; F01 application/F69 caches are optional.

## Feature procedure
1. Define SceneBoundarySet fingerprint/rangeUs/algorithmVersion/threshold/candidate deltas.
2. Specify bounded low-resolution deterministic difference/histogram sampling, not semantic analysis.
3. Design contact-sheet-seam Views plus timestamp accept/reject/move actions for TalkBack.
4. Explain flashes/fades/black frames and keep candidates tentative.
5. Preserve pinned manual edits/user labels independently from analyzer reruns.
6. Apply any rough sequence only through explicit revision-checked atomic command.
7. On death interrupt analysis, restore accepted groups and invalidate stale source-derived candidates.

## Tests and gates
- Test hard-cut timing within one declared analysis interval and repeat determinism.
- Test flash rejection, fades, invalid sources, cancel and ten kill cycles.
- Independently decode future accepted rough-cut output within one frame of confirmed commands.
- Measure memory/thermal limits and decide fade support before approval.

## Boundaries
- No learned scenes, semantic highlights, speech meaning, face recognition or overwrite of manual work.
- F59 remains excluded; technical boundaries cannot be marketed as best-moment selection.
