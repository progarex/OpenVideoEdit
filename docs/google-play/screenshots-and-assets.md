# Store artwork and real screenshots

Captured 2026-12-02 from the **signed, non-debuggable Corto0.2.0/code3**
APK on an isolated read-only API36 emulator clone. These are actual app
screens, not mockups, generated UI images, or assertions about other devices.

## Upload files

| File under `assets/` | Dimensions / format | Suggested alt text |
|---|---|---|
| `app-icon512.png` | 512x512 RGBA PNG | Corto's coral and sun split-circle symbol on ink |
| `feature-graphic1024x500.png` | 1024x500 RGB PNG | Corto wordmark with the waving Corto mascot |
| `screenshots/01-projects.png` | 1080x1920 RGB PNG | Studio home with four locally saved video projects |
| `screenshots/02-timeline.png` | 1080x1920 RGB PNG | Video timeline with two clips and a manual title |
| `screenshots/03-text-audio.png` | 1080x1920 RGB PNG | Edit a manual title and choose font, style, colour and background |
| `screenshots/04-transitions.png` | 1080x1920 RGB PNG | Cross-dissolve, wipe-left and slide-left with exact transition duration |
| `screenshots/05-export.png` | 1080x1920 RGB PNG | Select export settings; this example uses720p,30fps and H.264 |
| `screenshots/06-saved.png` | 1080x1920 RGB PNG | Completed export saved locally, with an explicit Share action |
| `logos/*.svg` | Original supplied SVG files | Source artwork, not direct Play screenshot uploads |

Use the first four screenshots for the core phone listing; the final two
are optional. `03-text-audio.png` shows **text**, not an audio-mixing panel;
its filename is a handoff identifier rather than a feature claim.
All six are below8MB; pixel dimensions and modes were checked. The listing
icon was converted from RGB to RGBA without changing pixel colours/geometry.
The feature graphic already had the required RGB format. SVGs are unchanged.

Rights to the supplied Corto branding/mascot still require the owner's
confirmation. Source material coming from this repository is not independent
trademark or redistribution clearance.

## Sample media and capture provenance

- Two six-second moving1280x720 H.264/AAC scene inputs were drawn locally
  using original procedural gradient/mountain/water shapes and synthesized
  conventional sine tones. No stock footage, people, user photos, competitor
  screenshots, AI image generation, third-party music or remote media was used.
- Four **valid demo draft graphs** were seeded in the disposable emulator's
  app-private storage. They use the actual schema3, source trims, title and
  cross-dissolve implementation. The media/drafts are **not shipped inside**
  the APK and are not an app stock library.
- UI navigation, source seeks, text panel, transition panel, Start export and
  saved gallery output were exercised on the release itself. Seeding drafts
  is not evidence that the full system-picker/manual-edit workflow passed.
- Screenshots use the actual1080x1920 screen at360dpi in supported dark mode,
  at normal font scale. The only capture conversion is lossless RGBA-to-RGB
  PNG encoding. No composited callouts, replaced preview images, hidden error
  banners, stretched dimensions or synthetic UI labels were added.
- The signed release performed the shown eight-second720p30 export. External
  decoding checked240 frames,8,000,000us audio, rendered title and changing
  video. See [release-smoke.json](release-smoke.json). This is one short
  emulator check, not all export sizes/codecs or physical-device qualification.
- The emulator reports4096-byte pages; this run is **not** a16KB runtime test.
  Separate static native checks are in [native-alignment.json](native-alignment.json).

## Reproduce without touching a user's projects

The helper [Prepare-CortoStoreDemo.py](../../tools/Prepare-CortoStoreDemo.py)
creates source clips and draft JSON in an explicit output directory using
Pillow and a locally available FFmpeg encoder:

```powershell
python .\tools\Prepare-CortoStoreDemo.py --ffmpeg C:\path\to\ffmpeg.exe --output C:\temporary\corto-store-demo
```

Only seed those drafts/media into a **disposable emulator**, resolving the
release's actual app UID and restoring file ownership. Never use root/debug
hooks or overwrite a real installation to stage a screenshot. The app has no
added demo/developer entry point or debug flag in the release.

Navigate the actual controls, then capture each chosen screen:

```powershell
python .\tools\Capture-CortoStoreScreen.py --serial emulator-5554 --output docs\google-play\assets\screenshots\01-projects.png
```

The helper refuses a physical-device serial, the wrong release version,
a debuggable package or incorrect screenshot size. Visually inspect each
capture and recheck all images after any app/layout change. No automation
can replace checking that the depicted controls really exist and work.
