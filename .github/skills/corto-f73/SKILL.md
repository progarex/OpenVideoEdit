---
name: corto-f73
description: "Plan Corto F73 MediaStore saving and Android chooser sharing with completed-output verification, scoped read grants, pending-row recovery and honest delivery status. Use for save-to-gallery or share-file workflows, not direct social/cloud integrations."
---

# F73 Local output delivery

## Trigger and prerequisites
- Use for gallery saving, share sheet, temporary read grants or pending MediaStore cleanup.
- Read [F73 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; current M1 SAF output exists, MediaStore/chooser is M5; direct integrations unapproved.
- Require F70/F74 completed output and F64 durable delivery recovery.

## Feature procedure
1. Define DeliveryRecord completed job/output identity, owned MediaStore row and publication state.
2. Design delivery-tray Views separating export complete, gallery saved and chooser opened.
3. Stage pending owned MediaStore output, validate readability, then publish idempotently.
4. Share only exact completed URI/MIME with temporary read-only grant; never file paths/source grants.
5. Treat chooser cancel as neither export failure nor remote-delivery success.
6. Reconcile owned pending rows after death; cancel deletes only owned partials and reports refusal.
7. Keep delivery schema separate from edit graph and preserve completed job history.

## Tests and gates
- Test chooser cancel/no target, revoked read grants, pending-row kill windows and deletion refusal.
- On API 29/36 verify scoped grants, MIME, no broad storage permission and no interrupted file publication.
- Independently open/decode delivered fixture for streams/duration.
- Decide save-versus-copy/duplicate-name policy before UI approval.

## Boundaries
- No direct social login, automatic post, contact access, remote delivery claim or upload integration.
- F65/F53 local archive handoff is optional and separately scoped.
