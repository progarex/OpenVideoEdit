---
name: corto-f65
description: "Plan/review Corto F65 project names, list/reopen, confirmed source relinking, safe metadata deletion, duplication/tags/search and portable archives. Use for source reference accounting, rename identity or archive scope; advanced organization remains unscheduled."
---

# F65 Project organization and source repair

## Trigger and prerequisites
- Use for project rename/delete/relink, shared grants, duplication or portable archives.
- Read [F65 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning/review only; M1 N3 exists, N6 rename is optional, advanced tools unscheduled beyond M5.
- Require F64 atomic model; ground in ProjectStore/ProjectMedia/EditProject.withSource.

## Feature procedure
1. Define rename as name/revision-only and future duplicate as new ID with shared source references.
2. Design source-passport Views separating project title/source availability/saved status.
3. Probe replacements, show duration/identity and clamp/reset effects, then require confirmation.
4. Persist accepted relink before UI acknowledgement; reject stale picker/project contexts.
5. Delete only verified owned metadata; retain USED/UNCERTAIN grants including migration references.
6. Preserve per-file listing failures and exact originals rather than silently dropping projects.
7. Keep tags/search rebuildable; treat archive staging/rights/hashes/missing assets as a separate proposal.

## Tests and gates
- Test shared grants, same-URI regrant, corrupt migration copies and deletion refusal.
- Verify rename leaves source identity unchanged and delete leaves source hashes unchanged.
- Test cancel/death during relink; qualify physical providers beyond existing API fixture evidence.
- Any later archive round trip must restore graph exactly or report missing references before export.

## Boundaries
- No source deletion, guessed filesystem paths, remote organization or archive commitment in M1.
- Keep optional N6/advanced organization from blocking the existing P0 reliability gates.
