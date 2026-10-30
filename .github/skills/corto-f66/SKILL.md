---
name: corto-f66
description: "Create a DEFERRED decision/RFC for Corto F66 optional encrypted backup only. Use for cloud backup threat model, snapshot/conflict contracts, key recovery, retention/deletion feasibility and local archive alternatives; block network/accounts/deployment."
---

# F66 DEFERRED backup decision

## Trigger and prerequisites
- Use for cloud backup, encryption/retention, restore conflicts or backup service requests.
- Read [F66 decision](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Decision/RFC only, outside M1-M5; no provider/backend/account is assumed.
- Inputs are F64 revisions, F65 archive proposal and F68 access, not an implementation mandate.

## Decision procedure
1. Document local-first archive alternative and third-party document-provider limitations.
2. Sketch backup-receipt comprehension only; do not ship a toggle or collect credentials/passphrases.
3. Specify hypothetical immutable snapshot/revision/hash contracts and idempotent put/get/list/delete semantics.
4. Enumerate operator/device/account/replay/metadata threats and corruption/rollback detection questions.
5. Review audited encryption/key wrapping/rotation/recovery options and explicit lost-key consequences.
6. Require divergent-branch preservation; never assume last-write-wins protects local edits.
7. Assess deletion across replicas/revisions/logs/retention and distinguish requested from verified erasure.

## Decision gates
- Record accept/reject/defer, named reviewers, funding/operator responsibility and unresolved feasibility.
- Define offline restore, kill/partial transfer, conflict and corrupted-blob tests before any approval.
- Any separately authorized local archive experiment must work without app network permission.
- Verify current manifest/dependencies remain accountless/offline with no new service, endpoint or secret.

## Stop conditions
- No cloud deployment, networking/auth SDK, backend scaffolding or assumed service contract implementation.
- No end-to-end-encryption/erasure claim before independently reviewed feasible design and tests.
