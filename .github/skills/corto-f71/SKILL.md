---
name: corto-f71
description: "Plan/review Corto F71 explicit SDR compatibility and HDR/wide-color/high-bit-depth rejection, color metadata and future conversion decisions. Use for PQ/HLG, primaries/range/transfer ambiguity or honest unsupported-color export errors."
---

# F71 Color support boundaries

## Trigger and prerequisites
- Use for HDR/wide color, bit depth, metadata ambiguity or tone-map requests.
- Read [F71 plan](../../../docs/feature-plans/f39-f75-platform.md), [shared gates](../../../docs/feature-plans/README.md) and [design](../../../docs/feature-plans/design-review.md).
- Planning/review only; M1 rejects unsupported color, SDR rendering M2/M5 is gated, HDR beyond M5 unscheduled.
- Require F68 probing and F70 planner rejection; F19/F20 controls are optional.

## Feature procedure
1. Define ColorDescriptor primaries/transfer/matrix/range/bitDepth/confidence preserving raw unknown values.
2. Design color-passport Views explaining limitation first and technical details second.
3. Keep HDR/ambiguous inputs unsupported before destination creation; offer already supported local SDR source.
4. Do not trust implicit decoder conversion or missing tags as proof of compatible SDR.
5. Separate future decode/display/working-space/alpha/encoding/tone-map contracts in a decision spike.
6. Key any future capabilities to measured API/codec/device qualification, not product marketing.
7. Revalidate after source/death and migrate descriptors without relabeling HDR as SDR.

## Tests and gates
- Use rights-cleared PQ/HLG/10-bit/missing-tag/range-mismatch fixtures.
- Verify unsupported inputs fail precisely before output and preserve original hashes.
- Independently inspect qualified SDR tags and decoded reference colors.
- Require color-capable physical hardware evidence before any future HDR claim.

## Boundaries
- No silent SDR conversion, unsupported-color success or external conversion service.
- Preview appearance alone is never evidence of correct HDR output.
