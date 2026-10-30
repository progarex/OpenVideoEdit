# Corto Android design kit

Everything you need to give the Android app the Corto look: launcher icon, splash screen, logo, the Corto mascot stickers, colors, fonts, and ready-made theme code for Jetpack Compose and for XML views.

The folder mirrors an Android project, so most of it is copied straight into your `app/` module.

![Corto mascot stickers](preview/stickers.png)

## What's inside

| Path | What it is |
|---|---|
| `app/src/main/res/font/` | Nunito (Bold, ExtraBold, Black) and Nunito Sans (Regular, Italic, SemiBold, Bold) as `.ttf`, plus `nunito.xml` and `nunito_sans.xml` font families |
| `app/src/main/res/values/colors.xml` | Brand palette and light-mode semantic colors |
| `app/src/main/res/values-night/colors.xml` | Dark-mode semantic colors |
| `app/src/main/res/values/type.xml` | Text appearances for XML views |
| `app/src/main/res/values/themes.xml` | `Theme.Corto` (app) and `Theme.Corto.Starting` (splash) |
| `app/src/main/res/mipmap-anydpi-v26/` | Adaptive launcher icon, including the Android 13 themed (monochrome) icon |
| `app/src/main/res/mipmap-*dpi/` | Bitmap launcher icons for Android 7.1 and older |
| `app/src/main/res/drawable/` | Launcher icon layers, `splash_icon`, notification icon `ic_stat_corto`, logo and symbol vectors, and the mascot (`sticker_corto_*`, `mascot_corto_*`) |
| `app/src/main/java/com/example/corto/ui/theme/` | Compose theme: `Color.kt`, `Type.kt`, `Theme.kt` |
| `app/src/main/java/com/example/corto/ui/mascot/` | `CortoMascot.kt`: composables for showing the mascot and ready-made empty, success and error states |
| `stickers/png/`, `stickers/svg/` | All 14 stickers as 512 px transparent PNGs and SVGs, for the in-video sticker library, social posts and docs |
| `store/` | Google Play icon (512 × 512) and feature graphic (1024 × 500) |
| `logo/` | Logo, symbol and app icon as SVG |
| `licenses/` | SIL Open Font License texts for Nunito and Nunito Sans |
| `preview/` | Preview images used in this README |

## 1. Copy the files into your app

1. Commit or back up your project first.
2. Delete the launcher icon files Android Studio created, so they don't clash with the new ones:
   - `res/mipmap-*/ic_launcher.webp` and `ic_launcher_round.webp` (or `.png`)
   - `res/mipmap-anydpi-v26/ic_launcher.xml` and `ic_launcher_round.xml`
   - `res/drawable/ic_launcher_foreground.xml` and `res/drawable/ic_launcher_background.xml`
   - `res/values/ic_launcher_background.xml`, if it exists
3. Copy this kit's `app/src/main/res` folder into your `app/src/main/res` and merge the folders.
   If you already have `values/colors.xml` or `values/themes.xml`, don't overwrite them: paste the entries from the kit's files into yours. Every name starts with `corto_` or `Corto`, so nothing collides.
4. Copy the Kotlin files into your source folder. Then replace `com.example.corto` with your app's package (the `namespace` in `app/build.gradle.kts`) in the `package` lines and in `import com.example.corto.R`.
5. Keep the `licenses/` folder with the fonts, for example in your repo and in your app's open-source licenses screen.

Your project needs `compileSdk` 33 or newer (for the themed icon) and works from `minSdk` 21.

## 2. Add the dependencies

In `app/build.gradle.kts`:

```kotlin
dependencies {
    // Splash screen on every Android version
    implementation("androidx.core:core-splashscreen:1.0.1")

    // Only if you use XML views (Theme.Corto and type.xml need it)
    implementation("com.google.android.material:material:1.12.0")
}
```

Compose apps need Material 3 1.2 or newer (Compose BOM `2024.02.00` or newer), because `Color.kt` sets the newer surface roles. Newer versions of everything above are fine.

## 3. App icon

In `AndroidManifest.xml`:

```xml
<application
    android:icon="@mipmap/ic_launcher"
    android:roundIcon="@mipmap/ic_launcher_round"
    android:theme="@style/Theme.Corto.Starting"
    ... >
```

- Android 8 and newer use the adaptive icon: an ink background with the coral and sun symbol on top. The symbol sits inside the 66 dp safe zone, so it is never clipped by round, squircle or teardrop masks.
- Android 13 and newer can show the themed icon (`ic_launcher_monochrome`) when the user turns on themed icons.
- Older versions use the `.webp` files in `mipmap-*dpi`.

## 4. Splash screen

The manifest change above already points the app at `Theme.Corto.Starting`. Then call `installSplashScreen()` in your launcher activity, before `super.onCreate()`:

```kotlin
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // setContent { ... } or setContentView(...)
    }
}
```

The splash shows the symbol on ink, then switches to `Theme.Corto` automatically.

## 5. Colors, type and shapes

### Jetpack Compose

Wrap your UI in `CortoTheme`:

```kotlin
setContent {
    CortoTheme {
        // your screens
    }
}
```

Then use the theme as usual: `MaterialTheme.typography.headlineMedium`, `MaterialTheme.colorScheme.primary`, and so on. The brand colors are also available directly as `CortoCoral`, `CortoSun`, `CortoInk` and `CortoCream`. `CortoTheme` follows the system's light or dark setting. Material You wallpaper colors are left off on purpose so Corto looks the same on every phone.

### XML views

`Theme.Corto` is applied automatically after the splash. Use the text appearances from the theme:

```xml
<TextView
    android:layout_width="wrap_content"
    android:layout_height="wrap_content"
    android:text="@string/my_projects"
    android:textAppearance="?attr/textAppearanceHeadlineMedium" />
```

Buttons, cards, dialogs and text fields from Material Components pick up the colors, fonts and rounded corners on their own.

### Compose-only apps without Material Components

If you don't want the `com.google.android.material` dependency, delete `values/type.xml` and replace the `Theme.Corto` style and the three `ShapeAppearance.Corto.*` styles in `values/themes.xml` with:

```xml
<style name="Theme.Corto" parent="android:Theme.Material.Light.NoActionBar">
    <item name="android:windowBackground">@color/corto_background</item>
</style>
```

Keep `Theme.Corto.Starting` as it is.

### Color rules

| Color | Hex | Use it for |
|---|---|---|
| Coral | `#FF5B3A` | Primary buttons and highlights. Put ink text on it, never white (white on coral is only 3.1 : 1). |
| Sun | `#FFC93C` | Secondary accents, floating action button, badges. Ink text on it. |
| Ink | `#1F1A33` | Text on light backgrounds, dark mode background. |
| Cream | `#FFF4E6` | Light mode background, text on ink. |
| Coral Deep | `#C2391B` | Small coral text or links on light backgrounds (5.0 : 1). |
| Muted | `#5A5470` / `#B7B1CC` | Secondary text on cream / on ink. |

### Type scale

![Android type scale](preview/type-scale.png)

| Role | Font | Size / line height (sp) |
|---|---|---|
| Display Large, Medium | Nunito Black | 57 / 64, 45 / 52 |
| Display Small, Headline Large, Medium, Small | Nunito ExtraBold | 36 / 44, 32 / 40, 28 / 36, 24 / 32 |
| Title Large | Nunito Bold | 22 / 28 |
| Title Medium, Small | Nunito Sans Bold | 16 / 24, 14 / 20 |
| Body Large, Medium, Small | Nunito Sans Regular | 16 / 24, 14 / 20, 12 / 16 |
| Label Large | Nunito Sans Bold | 14 / 20 |
| Label Medium, Small | Nunito Sans SemiBold | 12 / 16, 11 / 16 |

Use Nunito for headings only. Anything people read in sentences, tap, or scan (buttons, lists, timecodes) uses Nunito Sans.

## 6. Mascot stickers

Corto is the logo's "o" with a face. Each pose comes in two versions:

- `sticker_corto_<name>`: with a white die-cut border. Use it on dark, colored or busy backgrounds, and anywhere it should feel like a sticker.
- `mascot_corto_<name>`: no border. Use it on plain cream or white backgrounds.

| Name | Use it for |
|---|---|
| `hello` | Welcome and onboarding |
| `done` | Export finished, project saved |
| `loading` | Rendering, importing, any wait |
| `oops` | Errors, failed export |
| `empty` | Empty timeline, no projects yet |
| `cut` | Trim and split tutorials |
| `idea` | Tips and hints |
| `party` | First export, milestones |
| `sleep` | Paused, offline, idle |
| `music` | Audio, music and sound |
| `love` | Rate the app, favorites |
| `captions` | Text, titles and captions |
| `share` | Share and upload |
| `base` | General use, About screen |

**Compose:**

```kotlin
CortoMascot(CortoMood.Hello, size = 220.dp, contentDescription = "Corto waving hello")

CortoMessage(
    mood = CortoMood.Empty,
    title = "No projects yet",
    message = "Tap + to start a new video.",
    actionLabel = "New project",
    onAction = { /* open the video picker */ },
)
```

**XML:**

```xml
<ImageView
    android:layout_width="200dp"
    android:layout_height="200dp"
    android:src="@drawable/sticker_corto_empty"
    android:importantForAccessibility="no" />
```

Sizes that work well: 200–240 dp on full-screen states, 120–160 dp in dialogs and cards, 64–96 dp in list rows and snackbars. Use one Corto per screen, for moments that need warmth: first run, empty, waiting, success and errors.

Accessibility: when a title next to Corto already says what's happening, mark the image as decorative (`contentDescription = null` in Compose, `importantForAccessibility="no"` in XML). Otherwise describe it, for example "Corto celebrating".

**Sticker library inside the editor:** if users can add stickers to their videos, use the transparent PNGs in `stickers/png/` (512 × 512) or the SVGs in `stickers/svg/`.

## 7. Logo, symbol and notification icon

| Drawable | Use |
|---|---|
| `corto_logo` | Logotype on light backgrounds (About screen, sign-in, empty app bar) |
| `corto_logo_reverse` | Logotype on dark backgrounds |
| `corto_symbol` | Symbol on dark backgrounds |
| `corto_symbol_on_light` | Symbol on light backgrounds (coral and ink) |
| `ic_stat_corto` | Notification small icon (white, the system tints it) |

Keep the logotype at least 96 dp wide, with clear space of about one "o" around it. Don't close the cut, flip the step, recolor the halves or add effects.

For notifications, for example while exporting:

```kotlin
NotificationCompat.Builder(context, CHANNEL_ID)
    .setSmallIcon(R.drawable.ic_stat_corto)
    .setColor(ContextCompat.getColor(context, R.color.corto_coral))
```

## 8. Google Play listing

- `store/play_store_icon_512.png`: upload as the app icon. It's a full square; Play rounds the corners for you.
- `store/feature_graphic_1024x500.png`: upload as the feature graphic.

## Troubleshooting

| Problem | Fix |
|---|---|
| "Duplicate resources" when building | An old `ic_launcher` file is still in a `mipmap` folder. Delete it (step 1.2). |
| `attr/colorSurfaceContainer not found` | Update Material Components to 1.11 or newer, or delete the two `colorSurfaceContainer*` lines in `themes.xml`. |
| `Unresolved reference: R` in the Kotlin files | Change `com.example.corto` to your app's package. |
| Purple or blue colors show up in Compose | That screen isn't inside `CortoTheme { }`, or another theme sets `dynamicColorScheme`. |
| `unexpected element <monochrome>` | Raise `compileSdk` to 33 or newer. |
| Old icon still shows on the phone | Uninstall the app and install again; launchers cache icons. |

## Licenses

- Nunito and Nunito Sans are free fonts under the SIL Open Font License 1.1. The license texts are in `licenses/`.
- The Corto name, logo, app icon and mascot are your own brand assets.
