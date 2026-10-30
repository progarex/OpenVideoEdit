---
name: corto-f52
description: "Plan Corto F52 versioned local editable templates, slot replacement, timing/crop constraints, capability validation and original recipe assets. Use for template manifest/instance schemas or atomic recipe application; unscheduled beyond M5."
---

# F52 Local template recipes

## Trigger and prerequisites
- Use for recipe schemas, replaceable slots, template compatibility or apply-as-new-project.
- Read [F52 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning only; templates are unscheduled beyond M5.
- Require F01 graph commands, F64 transactions, F68 access and F70 renderer.

## Feature procedure
1. Define immutable TemplateManifest version/capabilities/slots/graph/provenance/licenses.
2. Keep TemplateInstance replacements and source-to-slot microsecond mappings separate.
3. Design slot-passport Views with required/optional checklist, timing summary and expand-to-edit action.
4. Validate bounded node count/nesting/durations and an explicit engine capability whitelist.
5. Apply as a new project or reviewed reversible command against a checked base revision.
6. Preserve original recipe bytes and unsupported schemas; death commits either prior graph or complete instance.
7. Treat F08/F19/F25/F35/F39 nodes as optional validated capabilities, never mandatory cycles.

## Tests and gates
- Test missing slots, unknown algorithms/fonts, recursive/oversized manifests and interrupted application.
- Same version/inputs must produce identical graph without silently substituting unsupported effects.
- Run ten kill cycles and independently decode timing/crop fixtures.
- Check embedded asset notices/provenance offline before any recipe distribution.

## Boundaries
- No scripts, executable URLs, AI nodes, downloads, marketplace or automatic semantic assembly.
- Do not approve the whole feature merely because one recipe preview works.
