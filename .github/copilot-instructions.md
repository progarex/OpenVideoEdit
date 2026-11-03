# Corto engineering workflow

- Plan Corto phases as a small engineering team with explicit owners and handoffs. Use parallel agents for independent, substantial workstreams; keep trivial lookups and single continuous traces with one owner.
- The coordinator forms the team. Delegated engineers stay within their assigned scope and do not spawn another team without coordinator authorization.
- Before acting, explicitly invoke the relevant project `corto-fXX` skills. Each delegated engineer must invoke the skills for their own scope; do not load all 75 skills indiscriminately.
- Reconcile the [feature plans](../docs/feature-plans/README.md), [design contract](../docs/feature-plans/design-review.md), [progress](../docs/roadmap-progress.md), [architecture/evidence](../docs/architecture.md), [qualification](../docs/alpha-qualification.md) and [roadmap](../docs/release-roadmap.md) against current code and Git status.
- Skill baseline statements and older reports may be stale. Current code and verified, artifact-linked evidence take precedence; never transfer test passes between different APK/source generations.
- Distinguish M1/N5 engineering requalification, physical/provider/performance qualification, external release approvals, and dependency-ready internal M2 work. Neither additional features nor a focused regression pass closes N5 automatically.
- Signing, release/distribution approval and CI are non-blocking for internal engineering phases. Keep their status explicit, but continue to the next dependency-ready work package when local prerequisites are satisfied; do not repeatedly stop or rerun completed qualification solely because release gates remain open.
- Select one bounded work package. Freeze shared contracts, file ownership, acceptance tests and stop boundaries before parallel implementation. Ask for approval when a product policy or rendering dependency is genuinely unresolved.
- Preserve uncommitted work, protected originals, project/recovery data, URI grants and immutable service-owned export approvals. Follow the architecture and design constraints linked above; do not rewrite the toolkit or storage stack incidentally.
- For implementation requests, deliver code, behavioral tests and updated evidence, not just another high-level plan. For planning/prompt requests, identify the exact next executable package and its blocking decisions without silently beginning implementation.
- Report actual checks and unavailable verification separately. Keep full-feature and release status partial until their complete gates pass. CI remains deferred unless the user changes that decision.
- Do not commit, generate signing credentials, release-sign, publish or deploy without an explicit request.
