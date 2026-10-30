---
name: corto-f64
description: "Plan/review Corto F64 AtomicFile drafts, autosave-before-acknowledgement, schema migration, editor/picker journal and durable service export recovery. Use for process death, corrupt/newer schemas, interrupted jobs and protected-original guarantees."
---

# F64 Transactional drafts and recovery

## Trigger and prerequisites
- Use for save acknowledgements, journal recovery, migration, process kill or interrupted exports.
- Read [F64 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning/review only; M1 subset is Partial, existing physical/signing/storage gates remain open.
- Ground in ProjectStore/ProjectJson/AtomicTextFile/EditorJournal/ExportJobStore/ExportJobs.

## Feature procedure
1. Preserve Views/AtomicFile/app ID and integer-microsecond schema semantics.
2. Separate acknowledged model, raw invalid input, pending picker, approval and durable job states.
3. Specify sync/verify-before-acknowledgement and byte-exact backup before changed migrations.
4. Design draft-receipt Views showing saved/unaccepted/interrupted states with accessible recovery actions.
5. Require durable-before-service-start ordering and live-owner attachment without duplicate execution.
6. Cold unfinished jobs become INTERRUPTED; retry revalidates approval and selects fresh output.
7. Preserve corrupt/newer files; explicit journal reset keeps a unique recovery copy and no source mutation.

## Tests and gates
- Exercise real AtomicFile backup-only recovery, denied writes, true disk-full and stale activity results.
- Ten kill cycles must retain exact last acknowledged model; extend current API evidence to physical devices.
- Verify unknown schemas remain byte-identical and no failed write/job reports success.
- Keep current 20-unit/67-per-API evidence distinct from unpassed broader M1 gates.

## Boundaries
- No Compose/Room rewrite, automatic partial-export resume or consumer-feature prerequisite cycle.
- Grant/source unavailability must not prevent metadata recovery or justify overwriting originals.
