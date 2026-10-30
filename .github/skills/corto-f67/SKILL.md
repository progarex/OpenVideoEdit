---
name: corto-f67
description: "Create a DEFERRED decision/RFC for Corto F67 workspaces, sharing/review, revocation, version conflicts and collaboration only. Use for permission/encryption/deletion feasibility and local revision handoff; block network/accounts/backend implementation."
---

# F67 DEFERRED collaboration decision

## Trigger and prerequisites
- Use for shared workspaces, review comments, invitations, revocation or concurrent edits.
- Read [F67 decision](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Decision/RFC only, outside M1-M5; no collaboration service exists or is committed.
- Inputs are F64 stable revisions and F65 archives; F66 comparison is optional, not cyclic.

## Decision procedure
1. Document local revision-file handoff retaining separate branches as the accountless alternative.
2. Sketch handoff-ledger review only; collect no contacts, emails, credentials or invitations.
3. Define hypothetical revision/base/comment IDs, idempotent submit/review/revoke/delete and stale anchors.
4. Model hostile collaborators, link leaks, replay, privilege escalation, abusive comments and malicious media.
5. Examine key distribution/rotation/membership removal and metadata visibility without promising encryption.
6. Define conflict review preserving both graphs and missing references; do not assume CRDT/LWW solves it.
7. Distinguish access revocation from impossible recall of exported/cached copies and assess retention/deletion.

## Decision gates
- Record explicit accept/reject/defer with legal/privacy/security/operator responsibility and roadmap amendment.
- Define offline divergence, duplicate submissions, stale comments, permission and deletion tests.
- Any separately authorized handoff test preserves both branches without upload.
- Verify no new network/account/backend dependency, endpoint, credential or production workspace UI.

## Stop conditions
- No cloud deployment, authentication scaffolding, live presence or collaboration implementation.
- Do not promise recall of downloaded files or transfer source rights/grants through a manifest.
