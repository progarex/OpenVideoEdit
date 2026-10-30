---
name: corto-f53
description: "Plan Corto F53 safe local template import/export and recipe file inspection only. Use for exchange archives, license manifests, hostile-file review and Android file handoff; moderated feed/publishing/service remain outside the roadmap."
---

# F53 Local recipe exchange boundary

## Trigger and prerequisites
- Use for template files, exchange packages, sharing recipes or requested feed/publishing.
- Read [F53 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; safe local subset is unscheduled beyond M5, moderated feed outside current roadmap.
- Require F52 manifest, F64 atomic import and F68 access; F73 chooser is optional.

## Feature procedure
1. Define RecipeExchangeManifest hashes/sizes/rights and sanitized local asset references.
2. Specify bounded archive staging rejecting traversal, symlinks, bombs, duplicate names, scripts and URLs.
3. Design sealed-envelope Views naming unverified publisher claims separately from technical checks.
4. Inspect capabilities/licenses and missing sources before committing a new local instance.
5. Review authorized asset inclusion and remove private URI/path metadata before packaging.
6. Journal packaging separately; cancellation cleans only owned partial files and death marks interruption.
7. Preserve unknown/corrupt original packages without silent repair or trust certification.

## Tests and gates
- Round-trip graph/timing/licenses locally and test malicious archive/unknown capability fixtures.
- Verify offline API 29/36 operation, no fetch, no account and unchanged source files.
- Inspect exported package for private paths and only explicitly selected redistributable assets.
- Never label chooser launch as publication, moderation approval or delivery.

## Boundaries
- No feed, ranking, upload, accounts, remote search, moderation backend or network dependency.
- Any publishing/abuse/takedown service requires a separate unapproved decision; assume none exists.
