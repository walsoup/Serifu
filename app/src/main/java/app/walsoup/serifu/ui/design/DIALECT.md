# Serifu dialect — Hanko

Serifu's screens are Hanko. Linen v2 (`linen/`, module `:linen`) is the shared bone underneath. `SerifuDialect` in this folder is the bridge. Syncing `:linen` must not overwrite this file, `SerifuDialect.kt`, or the Hanko widgets next to them.

## Metaphor

A printed page, and a vermilion seal pressed on it. The object is a block of lettering on a manga page, set in place over the reader. It is not a note, a recording, or a link.

## Color

Light ground is washi `#F3EEE3`. Dark ground is espresso `#16140F`. Vermilion `#C8322B` is both `accent` and `danger`: the brand and the thing that blocks or destroys. Green is only `positive` (ready, enabled): `#1B7A45` in light, `#8ED0A6` in dark.

| Linen role | Light | Dark | Hanko source |
|---|---|---|---|
| `ground` | `#F3EEE3` | `#16140F` | `bg` |
| `surface` | `#FFFFFF` | `#1E1B15` | `surface` |
| `surfaceMuted` | `#FDF7F0` | `#221A17` | `surfaceAlt` |
| `hairline` | `#DDD5C5` | `#2A261E` | `hairline` |
| `ink` | `#16140F` | `#F3EEE3` | `text` |
| `inkMuted` | `#6B6558` | `#998F80` | `textSecondary` |
| `inkSubtle` | `#8A8171` | `#888070` | `muted` |
| `accent` / `danger` | `#C8322B` | `#C8322B` | `primary` |
| `onAccent` / `onDanger` | `#F3EEE3` | `#F3EEE3` | `onPrimary` |
| `accentMuted` | `#C8322B` | `#E0564C` | `primaryText` |
| `accentContainer` | `#FDF7F0` | `#221A17` | `container` (`surfaceAlt`) |
| `positive` | `#1B7A45` | `#8ED0A6` | `positive` |
| `onPositive` | `#F3EEE3` | `#16140F` | `onPrimary` / dark `bg` |
| `scrim` | espresso at 38% | espresso at 72% | no Hanko token; `#16140F` with alpha |

Selected pills invert: ink fill, paper text. They are not sage chips.

## Type and mark

Display is Dela Gothic One. The wordmark is that face beside the launcher mark. The seal is a vermilion stamp with the glyph セ, drawn by `SealMark` in this folder. Body is the system sans. Numbers, sizes, and counts are monospace. Do not put a colored period on the wordmark.

## What stays in this folder

These are Serifu's, not Linen's: `SealMark`, `ScriptCell`, `BrandLockup`, `SegmentedControl`, `ChipGrid`, `SerifuSlider`, `SerifuProgressBar`, `StatusBadge`, and the rest of `SerifuUi.kt`. The overlay HUD is a classic `View` in `overlay/HudView.kt`. It reads `LightPalette` and `DarkPalette` directly. Do not replace it with a Linen composable.

## Packs

Adopt, when a new screen actually needs them: `.choice`, `.editorial`, `.tasks`, `.overlay`.

Refuse: `.audio` (Serifu does not record) and `.telemetry` (Serifu is not a link instrument).

New screens still use `Serifu.colors` and `Serifu.type`. Reach for a Linen pack only after the Hanko widget in this folder does not already do the job.
