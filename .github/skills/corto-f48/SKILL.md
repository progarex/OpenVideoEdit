---
name: corto-f48
description: "Guard Corto F48 restoration, generative enhancement, colorization and relighting exclusion. Use to reject invented-detail pipelines and misleading restoration labels while permitting only separately approved manual exposure/color adjustments."
---

# F48 Restoration scope guard

## Trigger and prerequisites
- Use for restore-photo, recover detail, colorize, generative enhancement or relight requests.
- Read [F48 boundary](../../../docs/feature-plans/f39-f75-platform.md), [shared rules](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- F48 is excluded; do not design a later restoration pipeline.
- No restoration tools, models or evidence exist.

## Boundary review
1. Reject restoration nodes, quality-inference models, generated detail and relighting jobs.
2. Explain that brightness/resize cannot recover unavailable factual image information.
3. Route only to separately approved F19 manual adjustments or the unscheduled F45 still proposal.
4. Design adjust-do-not-invent copy without HD-restored or true-color badges.
5. Preserve unsupported imported restoration records and block misleading full export.
6. Keep ordinary deterministic parameters distinct from model/generative fields.
7. Recover accepted manual edits only; cancel creates no restoration task or model retry state.

## Exclusion tests
- Inspect commands/dependencies/assets/jobs for restoration or inference execution.
- Verify no model/download prompt appears offline or after a poor-source import.
- Independently inspect permitted outputs for declared deterministic transforms only.
- Test unsupported-node preservation, cancellation and unchanged source hashes.

## Stop conditions
- No restoration algorithms/models, automatic reconstruction recipe or later scheduling.
- External restored media is an ordinary source, not a Corto authenticity or rights certification.
