---
name: Anitabi Navigator
description: Full-screen map with one bottom card, neutral surfaces and per-work colors
colors:
  surface: "#FFFFFF"
  surface-muted: "#F2F2F0"
  surface-strong: "#E6E6E3"
  ink: "#242426"
  ink-muted: "#5E5E63"
  ink-faint: "#8A8A8F"
  hairline: "#E2E2DF"
  on-ink: "#FFFFFF"
  warning: "#9A5B00"
  location: "#2B6FD6"
  surface-dark: "#1E1E20"
  surface-muted-dark: "#2A2A2D"
  surface-strong-dark: "#353538"
  ink-dark: "#F3F1EE"
  ink-muted-dark: "#B4B4B9"
  ink-faint-dark: "#85858B"
  hairline-dark: "#38383B"
  on-ink-dark: "#1E1E20"
  warning-dark: "#F0B25A"
  location-dark: "#6EA2F2"
typography:
  headline:
    fontFamily: system sans-serif
    fontSize: 24sp
    lineHeight: 30sp
    fontWeight: 600
  sheet-title:
    fontFamily: system sans-serif
    fontSize: 22sp
    lineHeight: 28sp
    fontWeight: 700
  title:
    fontFamily: system sans-serif
    fontSize: 18sp
    lineHeight: 24sp
    fontWeight: 600
  body:
    fontFamily: system sans-serif
    fontSize: 16sp
    lineHeight: 24sp
    fontWeight: 400
  supporting:
    fontFamily: system sans-serif
    fontSize: 14sp
    lineHeight: 20sp
    fontWeight: 400
  label:
    fontFamily: system sans-serif
    fontSize: 16sp
    lineHeight: 22sp
    fontWeight: 500
rounded:
  badge: 8dp
  thumb: 10dp
  row: 12dp
  card: 14dp
  screenshot: 18dp
  sheet: 20dp
  dialog: 24dp
  pill: 50%
spacing:
  xxs: 4dp
  xs: 6dp
  s: 8dp
  m: 12dp
  l: 16dp
  xl: 20dp
  xxl: 24dp
components:
  primary-button:
    backgroundColor: "{colors.ink}"
    textColor: "{colors.on-ink}"
    typography: "{typography.label}"
    rounded: "{rounded.pill}"
  primary-button-dark:
    backgroundColor: "{colors.ink-dark}"
    textColor: "{colors.on-ink-dark}"
    typography: "{typography.label}"
    rounded: "{rounded.pill}"
  bottom-card:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.ink}"
    rounded: "{rounded.sheet}"
  search-capsule:
    backgroundColor: "{colors.surface-muted}"
    textColor: "{colors.ink-muted}"
    rounded: "{rounded.pill}"
  notice:
    backgroundColor: "{colors.surface-muted}"
    textColor: "{colors.ink}"
    rounded: "{rounded.card}"
---

# Design System: Anitabi Navigator (v0.3)

## Overview

**North star: a map app first, a journal second.** The map fills the screen. One card at the bottom carries search, works, places, the trip and saved trips, and changes its content layer by layer. Surfaces are neutral; the only strong color in the interface is each work's own color on its markers, chips and selected rows. Primary buttons are dark ink.

This file records the implemented v0.3 design. The implementation source is [Tokens.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Tokens.kt), [Components.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Components.kt), [WorkColor.kt](app/src/main/java/cn/anitabi/navigator/ui/design/WorkColor.kt) and [Theme.kt](app/src/main/java/cn/anitabi/navigator/ui/theme/Theme.kt). The approved reference is the [prototype](docs/design/frontend-v3-prototype.html); structure, superseded v2 requirements and known limits are in [FRONTEND_V3_DESIGN.md](docs/FRONTEND_V3_DESIGN.md).

**Key characteristics:**

- Full-screen map, one bottom card with three stages; a side panel on wide windows.
- Neutral light and dark surfaces, dark-ink primary actions, per-work accent colors.
- Short, plain copy kept in `ui/copy` and checked by `CopyStyleTest`.
- System fonts, at least 14 sp text, at least 48 dp touch targets, TalkBack semantics.

## Colors

`AppColors` holds the surface and ink roles; `AnitabiTheme` maps them onto Material 3 roles so stock controls match. Components read `LocalAppColors` rather than copying literals.

- **Surfaces:** `surface` for the card and dialogs, `surfaceMuted` for the search capsule, notices and secondary fills, `surfaceStrong` for pressed and track states, `hairline` for separators.
- **Ink:** `ink` for text and primary buttons, `inkMuted` for supporting text, `inkFaint` for hints and disabled text. Ink equals the marker artwork foreground (rgb 36,36,38 light / 243,241,238 dark), so markers and controls read as one system.
- **Work colors:** taken from the work's data color, falling back to the existing `subjectColor`. If contrast against the card surface is below 3:1, the color is darkened or lightened in small steps. Selected rows use the work color at 14% alpha.
- **Status:** `warning` for warning notices, `location` for the location dot.

Appearance follows the system by default, with explicit light and dark choices in Settings. Wallpaper-derived Dynamic Color is not used.

## Typography

`FontFamily.SansSerif` uses the device's system font and Chinese fallback. All text uses `sp` Material roles from `Theme.kt`; nothing in the app is smaller than 14 sp. Card titles use `titleLarge`, row titles and body text `bodyLarge`, supporting text `bodyMedium`, button labels `labelLarge`. `NumericTextStyle` adds tabular figures for changing numbers. Large text wraps and scrolls; it is never shrunk to keep a layout.

## Layout

- **App shell:** five routes (`home`, `planner/{draftId}`, `navigation`, `trip/{id}`, `settings`), no bottom bar or rail. Active navigation is restored at startup.
- **Bottom card:** three stages (small, medium, large). The medium stage is a fixed fraction of the window per layer; the large stage leaves 56 dp of map above it. Map padding updates only after the card settles. Dragging the map while the card is at medium tucks it to small. At 840 dp width or in landscape the card becomes a 380 dp side panel with the same layers.
- **Layers:** home, search, work, Bangumi-only work, place, overlapping members, trip, saved trips. Back returns one layer; each layer keeps its own stage and scroll position.
- **Map overlays:** locate + layers capsule and the trip pill sit just above the card and hide when the card is large; the north button appears only after the map is rotated.
- **Route pages:** planner, navigation and saved trips use the same map + card layout. Google padding always follows the card so the Google logo and legal text stay visible. Google road guidance places the SDK view above the card and below the status bar.
- **Own location:** the heading arrow moves only when the heading changes by 2° or more, so a phone lying still does not redraw the map. A position coarser than 150 m, or one that could not be renewed, is a ring of the same size and colors without the arrow; it is hidden once it is ten minutes old.
- **Reachability:** honor status/navigation bars, cutouts and the keyboard; the keyboard only shrinks the card's list and footer, never its handle or header. The system bars follow the app's own light/dark choice, not the phone's. Card footers (primary actions, and the reason an action is disabled) stay pinned outside the scrolling list. A list resting at the top stays at the top when rows arrive above its first row, so late notices and area chips are not inserted out of view.

## Elevation & Depth

The card and floating controls use small native shadow elevation (about 2 dp). The card is opaque. No blur or glass.

Top-level `NavHost` transitions are disabled. Map camera motion checks the system animator setting.

## Shapes

Card top corners 20 dp; rows 12 dp; cards and notices 14 dp; thumbnails 10 dp; place screenshots 18 dp; badges 8 dp; dialogs 24 dp. Buttons, chips, the search capsule and map controls are pills.

## Components

- **Actions:** `InkButton` (filled ink pill, the one primary action of a layer), `OutlineButton`, `TextAction`, `IconAction`.
- **Card structure:** `SheetHeader` (title, optional subtitle and actions, close button with a content description), `SectionTitle`, `Notice` (one sentence, optional warning tone).
- **Lists:** `ListRow` (at least 56 dp, thumbnail or work dot, title, one supporting line), `AddToggle` (add/remove in the work color with a non-color check icon).
- **Works:** `WorkDot`, `WorkChip` (opens the work layer; it does not filter; drawn 40 dp tall with Compose's 48 dp minimum touch area), `ChipRow`.
- **Map:** `MapControls` (locate + layers), `TripPill` ("行程 · N"), `ToastCapsule`.
- **Settings:** `SettingRow`, `SwitchRow`, `ChoiceRow`, `Segmented`.

## Copy

Copy lives in `ui/copy/*Copy.kt`. One sentence per message, no trailing full stop, no exclamation marks, emoji, filler particles or "您". Internal terms (索引, 核对, 提供方, 数据源, 缓存, 版本, SDK) do not appear in the interface outside legal and about text. Units read "12 个地点", "第 3 话", "800 米", "1.2 公里". Loading says "加载中"; success is not announced. `CopyStyleTest` checks every copy object and sample function output.

## Do's and Don'ts

### Do:

- Do keep one primary ink action per layer and let work colors carry identity.
- Do keep every valid place on the map as a work-colored dot, never clustered away or hidden while zooming, and keep places when covers fail or are turned off.
- Do keep the one-active-map, AMap-consent-before-SDK, region fail-closed and saved-trip boundaries.
- Do keep Google's logo, legal text and SDK navigation chrome uncovered.
- Do keep 14 sp text, 48 dp targets and TalkBack labels at large font scales.

### Don't:

- Don't add tab bars, nested cards or a second sheet on top of the card.
- Don't use wallpaper colors, blur or glass, or a brand accent other than work colors.
- Don't show technical status text, success toasts or multi-sentence messages.
- Don't move geographic coordinates to fit the card.
- Don't make local search send a Bangumi request.
