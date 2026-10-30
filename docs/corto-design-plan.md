# Corto design integration

The product's commercial name is **Corto**. Apply the supplied [Android design kit](../assets/README.md) before resuming N5 qualification/alpha packaging. This is a branding/UI work package, not a new editing/rendering phase or a release announcement.

## Plan

1. **Brand foundation:** merge the supplied resource kit without overwriting existing strings/IDs. Add the specified Material Components 1.12.0 and AndroidX splash-screen 1.0.1 dependencies. Use the Views path, not a Compose migration.
2. **Application identity:** label the launcher Corto; use supplied adaptive/round/themed icons, ink splash and white notification symbol. Preserve `org.libreframe.app`, project schemas/storage, grants and service actions so an update keeps existing drafts and permissions.
3. **Screens:** apply semantic light/dark colors, Nunito headings and Nunito Sans body/controls/timecodes. Use Material buttons, outlined trim fields, cards and dialogs; keep 12/20/28 dp rounded shapes and accessible touch targets. Handle system bars, cutouts, keyboard and large text.
4. **Brand moments:** use the unchanged light/reverse logotype at least 96 dp wide with clear space. Use at most one mascot per screen: unbordered on plain cream, sticker on dark/colored surfaces, with empty/loading/done/error poses only where meaningful. Do not expose unimplemented sticker-in-video, music, caption or sharing tools.
5. **Notices:** bundle both supplied SIL OFL files in the APK and expose their complete text from About Corto. Record fonts, brand assets and new runtime dependencies in the license inventory.
6. **Verification:** compile/build/lint; check branding resources, typography and color contrast in light/dark configurations, launcher/splash/notification wiring, accessible layout and in-app notices. Run existing storage/recovery/media/export regressions and inspect the running app. Update the roadmap completion/evidence with actual results and remaining N5 gates.

## Acceptance

- Corto is the user-visible name; no data-losing package rename, uninstall or schema change.
- Supplied logos/fonts/icon geometry and brand palette remain unmodified. Dynamic wallpaper colors do not replace the palette.
- Coral/sun buttons use ink text, not white. Small accent text on cream uses Coral Deep; secondary text uses the semantic muted colors.
- Both day/night layouts remain readable, scrollable and usable with large text; existing field IDs, input retention, confirmation and cancellation semantics remain intact.
- Font notices are available offline inside the installed app. No font download, account, network permission, AI dependency or CI work is introduced.
- Existing functionality is preserved; branding does not imply M1 release, trademark clearance, broad codec/device support or completion of N5.

## Scope decisions

The kit's Compose examples are intentionally not added: the app uses Views, and the kit provides the matching XML implementation. Store artwork and source SVG/PNG sticker libraries remain in the supplied assets for future distribution/manual-editing phases; there is no new rendered-sticker feature. Historical LibreFrame references in old verification records remain historical, while current product copy uses Corto.

## Delivery

Implementation and measured results are recorded in [roadmap completion](roadmap-progress.md) and [architecture/verification](architecture.md). N5 remains next after this branding package.
