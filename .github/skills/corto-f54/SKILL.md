---
name: corto-f54
description: "Plan Corto F54 rights-cleared local stock/content packs, offline search, asset provenance, licenses and attribution. Use for installed/imported pack manifests, bounded indexes or safe shared-asset removal; unscheduled beyond M5."
---

# F54 Local content packs

## Trigger and prerequisites
- Use for pack imports, local asset search, license display or asset insertion rights.
- Read [F54 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; no stock library exists and packs are unscheduled beyond M5.
- Require F64 manifests/reference accounting and F68 access; consumer nodes validate their own support.

## Feature procedure
1. Define ContentPackManifest asset IDs/hashes/types/origin/full license/attribution/permitted use.
2. Design license-luggage-tag Views with searchable text summaries and offline full notices.
3. Specify rebuildable bounded local index and AtomicFile install transactions, not a database rewrite.
4. Validate media technical capability before insertion and rights policy independently.
5. Block unknown rights; never assign an absent license a permissive default.
6. Preserve provenance through project/archive migrations and check project references before removal.
7. Restore last complete pack after death; incomplete staging is disposable, not installed content.

## Tests and gates
- Exercise missing licenses, duplicate hashes, missing files, shared deletion and revoked grants.
- Verify every insertable bundled asset has complete offline rights records.
- Inspect future exports/archives for required attribution and unchanged originals.
- Measure search limits offline and decide allowed licenses before pack approval.

## Boundaries
- No scraping, remote catalog, downloads, paid gate or assumed rights to branding/third-party assets.
- F27/F35/F52 are optional consumers; UI mascot use is not in-video distribution clearance.
