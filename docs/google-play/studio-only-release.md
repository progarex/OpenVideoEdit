# Studio-only release: 0.2.1 / version code 4

The user explicitly removed Classic to eliminate its foreground-service
features and permission declarations. Do not prepare evidence videos for
features that are no longer in this package.

## What changed

- Studio is the only editor; the Classic menu, navigation effect and
  host-activity metadata hook are removed.
- The packaged manifest contains only Studio home/editor Activities,
  no services, and no `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`,
  `FOREGROUND_SERVICE_MEDIA_PROCESSING` or `POST_NOTIFICATIONS` permission.
- A release-build guard checks the merged manifest. R8 check-discard rules
  ensure Classic's `MainActivity`, `ExportService` and
  `GalleryDeliveryService` are not in the release. Historical implementation
  sources/tests remain in the repository; they are not installed components.
- Shrinking removes unreachable code **without optimization or obfuscation**
  of the existing Studio/experimental media pipeline. This is a packaging
  change, not a renderer rewrite or a new dependency.
- The application ID remains `org.libreframe.app`; minSDK29/targetSDK36 are
  unchanged. The same external upload key signs the new bundle and APK.
- Original media, Studio and legacy private files, recovery metadata and
  persisted grants are not deleted or migrated. Old Classic drafts are not
  converted to Studio or accessible in this version. Back up important work;
  uninstalling or clearing app data still removes private files.
- Finish or cancel any running Classic export/gallery task before upgrading.
  Studio does not resume or perform Classic's old job-recovery/owned-output
  cleanup. Retained metadata is not evidence that an interrupted output
  completed; inspect any such destination separately.
- Studio export remains an in-process operation. Keep the app open until
  export completes; this change does not add background export.

## Files

Use the new handoff, not the historical0.2.0/code3 archive:

```text
app\build\outputs\play\0.2.1\corto-0.2.1.aab
app\build\outputs\play\0.2.1\corto-0.2.1.apk
app\build\outputs\play\0.2.1\release-verification.json
app\build\outputs\play\0.2.1\SHA256SUMS.txt
app\build\outputs\play\corto-0.2.1-studio-only.zip
```

The upload key remains outside the repository. No new key, Play upload,
rollout, Git commit or CI deployment is part of this handoff.
See [signing and key custody](signing-and-build.md).

## Play Console

1. Upload the **code4 AAB** to the intended testing/release track.
2. Remove/replace code3 from the pending release; inspect other active
   test/production tracks and retained artifacts. Old bundles keep their
   old permission requirements.
3. In App Bundle Explorer, confirm that code4 has no foreground-service or
   notification permission and no service components.
4. Reopen App content's foreground-service declaration. For this verified
   Studio-only artifact no foreground service is used. Do not claim that a
   Studio export is Classic's old background service.
5. If Play still requires evidence, inspect which older artifact/track
   triggers it. Removing a local menu or uploading a new bundle does not
   automatically change every active Play artifact or declaration.

No evidence requirement is assumed to disappear before Console is checked.
Data safety, optional microphone use, support contact, privacy access,
audience/IARC, rights and remaining physical/performance/release gates still
apply.

## Verification boundary

Focused checks on this package:

- Home ViewModel12/12 and affected native home UI1/1 pass. Debug app and
  instrumented sources build; signed shrink-only release build/lint pass
  with0errors/141warnings.
- Final APK/AAB signatures use the existing upload certificate. Bundletool
  validates the final AAB; manifest and12,799 declared DEX classes were
  inspected. Both editing Activities are Studio; no Classic Activity/service
  class or registered service/FGS/notification permission remains.
- Static64-bit ELF/RELRO and16KB ZIP/bundle alignment checks pass. The emulator
  uses4KB pages, not a16KB runtime proof.
- On the final signed shrink-only binary, an actual preserved-project UI
  export/gallery save passes; independent decode finds240frames and
  8,000,000us audio with the title and changing scenes.
- A separate initial-code4 upgrade cohort verifies10 protected files,
  including a real old Classic draft/session, four Studio projects and
  original media, byte-identical across signed0.2.0→0.2.1. Final-binary
  installation over intermediate code4 separately preserves7 Studio/source
  files. These are distinct cohorts, not one final-binary code3-upgrade claim.
- Initial optimized/obfuscated intermediate builds had emulator decoder
  initialization failures and a native `Sequence is not active` render
  failure. Logs remain in the handoff. The final package uses **shrinking
  only**, avoiding unnecessary changes to Studio's experimental renderer;
  its real export was reverified. No earlier failed generation is labelled
  passed.
- The local privacy-policy source now distinguishes Studio-only0.2.1 from
  historical Classic data. Redeploying the existing Cloudflare page was
  attempted but OAuth refresh failed. The hosted page remains the previous
  version until the site owner's correct account is reauthenticated;
  no new site/account was substituted.

The handoff's `release-verification.json` binds checks to exact APK/AAB hashes.
Historical0.2.0/debug/native test totals are not transferred. Retain all
failed intermediate export logs and separate their APK generations from
the final package. A specific API36 emulator result is not physical-device,
16KB-runtime, long-media or universal-codec qualification.
