---
name: corto-f42
description: "Guard Corto F42 exclusion for vocal remover, stem generation, instrumental isolation and source separation. Use to review scope, reject separator dependencies and route only to ordinary authorized stem import; no implementation recipe."
---

# F42 Source-separation scope guard

## Trigger and prerequisites
- Use for vocal removal, source separation, isolation or generated stems.
- Read [F42 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F42 is excluded, not scheduled later; this skill authorizes boundary review only.
- Current exporter copies source audio and has no separator.

## Boundary review
1. Identify separation requests, model/SDK additions and misleading vocal-remover labels.
2. Reject separation jobs, separator graph nodes, downloads and remote processing proposals.
3. Explain that ordinary gain/EQ/channel subtraction cannot be marketed as isolated stems.
4. Route only to F35 ordinary mixing/F68 authorized import of already separate user files.
5. Design a plain keep-the-tracks-honest limitation with an accessible Import separate track alternative.
6. Preserve unsupported historical nodes inertly; never synthesize replacements during migration.
7. Keep cancelled alternative imports side-effect-free and recover only accepted ordinary sources.

## Exclusion tests
- Inspect dependencies, installed assets, graph kinds, jobs and commands for separator execution paths.
- Verify no progress/download UI or isolated-vocal success claim is reachable.
- Test ordinary stem grants, cancellation, missing files and unchanged originals offline.
- Independently inspect permitted exports for supplied tracks and declared mixing only.

## Stop conditions
- Do not implement classical or learned separation, create separator architecture or propose later scheduling.
- Imported-stem rights are user-supplied provenance, not proof Corto created or licensed the stem.
