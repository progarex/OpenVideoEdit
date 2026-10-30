---
name: corto-f75
description: "Plan/review Corto F75 explicit offline operation, local-provider availability, airplane-mode workflows and network/account/model exclusion. Use for offline install/start/import/save/export audits or truthful provider-connectivity recovery."
---

# F75 Offline workflow audit

## Trigger and prerequisites
- Use for airplane mode, offline-first claims, provider connectivity or dependency/permission audits.
- Read [F75 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning/review only; M1 offline trim gate extends through M5 whole-workflow qualification.
- Require F64 local recovery, F68 access and F70 export; F73 is optional external handoff.

## Feature procedure
1. Design local-pocket Views showing actual readable/provider-unavailable/grant-missing status.
2. Explain third-party remote providers without an app network/account permission fallback.
3. Keep access checks in ContentResolver contracts, not guessed connectivity banners/probes.
4. Audit manifest/runtime dependencies for Internet, accounts, billing, uploads, AI and remote configuration.
5. Keep fonts/notices/recovery instructions bundled and usable without online initialization.
6. Restore accepted drafts/interrupted jobs after death without waiting online or restarting/uploading silently.
7. Preserve offline schema readability and distinguish persisted grants from local-byte availability.

## Tests and gates
- Perform clean offline installation/start and local import -> trim -> save/reopen -> export in airplane mode.
- Exercise reboot/kill, provider unavailability, cancelled picker and local output failure on declared devices.
- Independently decode outputs, compare original hashes and verify no app-added watermark.
- Record exact prerequisites and keep physical/signing/M1 gates open until measured.

## Boundaries
- No models/download managers, accounts, telemetry endpoints or network-required core workflow.
- Do not promise every third-party provider/file works offline or equate source inspection with device evidence.
