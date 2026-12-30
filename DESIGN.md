---
name: Anitabi Navigator
description: Full-screen map and personal journal, ink on paper, per-work colors, one shared set of motion
colors:
  surface: "#FFFFFF"
  surface-muted: "#F2F2F0"
  surface-strong: "#E6E6E3"
  ink: "#242426"
  ink-muted: "#5E5E63"
  ink-faint: "#8A8A8F"
  hairline: "#E2E2DF"
  action-outline: "#77777E"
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
  action-outline-dark: "#98989F"
  on-ink-dark: "#1E1E20"
  warning-dark: "#F0B25A"
  location-dark: "#6EA2F2"
typography:
  page-title:
    fontFamily: system sans-serif
    fontSize: 28sp
    lineHeight: 34sp
    fontWeight: 600
  headline:
    fontFamily: system sans-serif
    fontSize: 24sp
    lineHeight: 30sp
    fontWeight: 600
  sheet-title:
    fontFamily: system sans-serif
    fontSize: 22sp
    lineHeight: 28sp
    fontWeight: 600
  title:
    fontFamily: system sans-serif
    fontSize: 18sp
    lineHeight: 24sp
    fontWeight: 500
  section-label:
    fontFamily: system sans-serif
    fontSize: 14sp
    lineHeight: 20sp
    fontWeight: 500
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
  button:
    fontFamily: system sans-serif
    fontSize: 18sp
    lineHeight: 24sp
    fontWeight: 600
  figure:
    fontFamily: system sans-serif
    fontSize: 34sp
    lineHeight: 40sp
    fontWeight: 400
rounded:
  badge: 8dp
  thumb: 14dp
  row: 16dp
  card: 20dp
  screenshot: 20dp
  sheet: 28dp
  dialog: 28dp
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
    typography: "{typography.button}"
    rounded: "{rounded.pill}"
  primary-button-dark:
    backgroundColor: "{colors.ink-dark}"
    textColor: "{colors.on-ink-dark}"
    typography: "{typography.button}"
    rounded: "{rounded.pill}"
  bottom-card:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.ink}"
    rounded: "{rounded.sheet}"
  row-group:
    backgroundColor: "{colors.surface-muted}"
    textColor: "{colors.ink}"
    rounded: "{rounded.card}"
  search-capsule:
    backgroundColor: "{colors.surface-muted}"
    textColor: "{colors.ink-muted}"
    rounded: "{rounded.pill}"
  notice:
    backgroundColor: "{colors.surface-muted}"
    textColor: "{colors.ink}"
    rounded: "{rounded.card}"
  dialog:
    backgroundColor: "{colors.surface}"
    textColor: "{colors.ink}"
    rounded: "{rounded.dialog}"
---

# Design System: Anitabi Navigator

## Overview

**The map opens first.** The top search control and the floating tab bar leave the center clear for finding a shot. A discovery card opens on demand. The journal opens directly to the latest personal note. Surfaces are neutral paper; the only strong color in the interface is each work's own color on its markers, chips and selected rows. Primary buttons are dark ink. Nothing appears or leaves without moving: every change of screen, card layer, row and control uses one shared set of motion.

This file records the implemented design. The implementation source is the `ui/design` package ([Tokens.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Tokens.kt), [Motion.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Motion.kt), [Press.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Press.kt), [Buttons.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Buttons.kt), [ListRows.kt](app/src/main/java/cn/anitabi/navigator/ui/design/ListRows.kt), [Controls.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Controls.kt), [Overlays.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Overlays.kt), [Progress.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Progress.kt), [States.kt](app/src/main/java/cn/anitabi/navigator/ui/design/States.kt), [Timeline.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Timeline.kt), [ReorderState.kt](app/src/main/java/cn/anitabi/navigator/ui/design/ReorderState.kt), [ReorderableRow.kt](app/src/main/java/cn/anitabi/navigator/ui/design/ReorderableRow.kt), [RowOrder.kt](app/src/main/java/cn/anitabi/navigator/ui/design/RowOrder.kt), [SecondTap.kt](app/src/main/java/cn/anitabi/navigator/ui/design/SecondTap.kt), [ButtonRow.kt](app/src/main/java/cn/anitabi/navigator/ui/design/ButtonRow.kt), [LargeText.kt](app/src/main/java/cn/anitabi/navigator/ui/design/LargeText.kt), [Pages.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Pages.kt), [WorkColor.kt](app/src/main/java/cn/anitabi/navigator/ui/design/WorkColor.kt)) and [Theme.kt](app/src/main/java/cn/anitabi/navigator/ui/theme/Theme.kt). The structure comes from the v0.3 [prototype](docs/design/frontend-v3-prototype.html); the ink-and-paper pass that followed v0.4.2 changed shapes, type weights, components and motion, and where the prototype differs the Compose code wins. Structure, superseded v2 requirements and known limits are in [FRONTEND_V3_DESIGN.md](docs/FRONTEND_V3_DESIGN.md).

**Key characteristics:**

- Full-screen map with four labeled tabs. Discovery lists and detail cards use three stages or a side panel on wide windows.
- Neutral light and dark surfaces, dark-ink primary actions, per-work accent colors.
- Rows grouped by space and by muted blocks, not by divider lines; one large light figure per card where a number matters most.
- One set of motion for the whole app, shortened to nothing when the system's animations are off.
- Short, plain copy kept in `ui/copy` and checked by `CopyStyleTest`.
- System fonts, at least 14 sp text, at least 48 dp touch targets, TalkBack semantics.

## Colors

`AppColors` holds the surface and ink roles; `AnitabiTheme` maps them onto Material 3 roles so the two stock controls that remain (the date and time pickers) match. Components read `LocalAppColors` rather than copying literals.

- **Surfaces:** `surface` for the card, pages and dialogs; `surfaceMuted` for the search capsule, notices, row groups and secondary fills; `surfaceStrong` for tracks, the handle and the circle of a stop that is done; `hairline` for the card's edge and the line above whatever is pinned below a list: a footer, or the row 行程 of a card that covers the map (`footerLine`).
- **Ink:** `ink` for text and primary buttons, `inkMuted` for supporting text, `inkFaint` for hints, disabled text and the outline of a stop still ahead. Ink equals the marker artwork foreground (rgb 36,36,38 light / 243,241,238 dark), so markers and controls read as one system.
- **Work colors:** taken from the work's data color, falling back to the existing `subjectColor`. If contrast against the card surface is below 3:1, the color is darkened or lightened in small steps. A chosen place shows a check in the work's color; rows are not tinted.
- **Status:** `warning` for warning notices, `location` for the location dot and for the way the user goes on foot, by bicycle or by car.
- **Line colors:** a railway has the color of its own line, as on its signs (`TripPaints`): from the route service, for metro lines in China from the table the app brings along, and otherwise one of `OWN_LINE_GROUNDS`, always the same for the same name and never one another line of the trip has, blue or gray. A bus without a color has none. On the map a color that is hard to see there is darkened or lightened like a work color; the badge keeps the color of the signs.

Appearance follows the system by default, with explicit light and dark choices in Settings. Wallpaper-derived Dynamic Color is not used.

## Typography

`FontFamily.SansSerif` uses the device's system font and Chinese fallback. Text uses scalable Material roles from `Theme.kt`, starting at 14 sp. Page names use `headlineLarge` (28 sp) and card titles use `titleLarge` (22 sp, SemiBold). Row titles and body text use `bodyLarge`, supporting text uses `bodyMedium`, and section labels use `titleSmall` (14 sp, Medium, slightly spaced). Capsule buttons use a semibold variant of `titleMedium`.

`NumericTextStyle` adds tabular figures for changing numbers. `DisplayNumeralStyle` (34 sp, Regular, tabular) is the one large figure of a card: the whole trip's time on the route preview, the distance left and the arrival time while navigating, the straight distance on a place. `Figure` draws it from ordinary copy such as "1.2 公里": whatever starts with a digit is large, the words beside it stay small, and it remains one piece of text for wrapping and TalkBack. Large text wraps and scrolls; it is never shrunk to keep a layout. A name takes two lines before it ends in "…", three from 1.3 times the ordinary size on; the buttons and the figure of a card are never cut.

## Layout

- **App shell.** The home destination owns the four tabs 地图, 收藏, 行程 and 手帳. Each has an icon above a visible label. The map stays in place while another tab is open. The keyboard and detail screens take precedence over the tab bar. The existing planner, navigation, saved trip, settings and route service destinations remain separate.
- **Journal.** The cover photo sits above the latest note. A previous photo has its own timestamp and opens its own entry. Two columns pair icons with 记一笔, 对照拍摄, 相册 and 足迹. At large text sizes the icons sit above the labels. Download and shield rows below open offline materials and private backup. The header opens all records, grouped by date first.
- **Planning.** Group map and favorite picks with the draft and trip creation. Under the selected date, show the draft, rescheduling and route actions that apply to that day. The entire selection row acts as one checkbox. A draft thumbnail opens its details. Keep the confirm action visible while there is room to scroll the list above it.
- **Shot detail.** Keep 收藏 and 加入行程 near the shot name, with 记一笔 and 对照拍摄 side by side below the list. Carry an explicit day through frame changes. Show the date before adding and offer undo for only the new occurrences.
- **Bottom card:** three stages (small, medium, large). The medium stage is a fixed fraction of the window per layer, and more where its header, first row and footer need it; the large stage leaves 56 dp of map above it, down to 24 dp where a low window needs the room. Map padding updates only after the card settles, and never before its header has been measured. Dragging the map while the card is at medium tucks it to small. At 840 dp width, or in a window wider than high and at least 560 dp wide, the card becomes a 380 dp side panel with the same layers. What a layer remembers (its scroll position, folded groups, an open picture or question) stays when the phone is turned, when the card becomes the side panel and when it is folded.
- **The whole card follows a finger:** a swipe up in its list opens the card first and scrolls the list then, a list pulled down at its top takes the card down, a quick swipe goes one stage at a time, a slow one goes on by itself once it has carried the card 56 dp, and a tap on the handle always leads to a stage that looks different.
- **Layers:** home, search, work, Bangumi-only work, place, overlapping members, trip, saved trips, shown works. Back returns one layer; each layer keeps its own stage and scroll position. Closing the discovery card returns to the unobstructed map. In the trip card and in the lists of a work, which shot a place is (第 n 话 and the time) stands under its name.
- **Map overlays:** locate + layers capsule and the trip pill sit just above the card and hide when the card is large, together with the turn banner; the pill for pinned works stands above the trip pill while any work is pinned; both start 44 dp from the edge so they never cover the map's attribution mark; the north button appears only after the map is rotated. In a low window the round buttons stand beside each other instead of on top of each other, and none of them lies on a pill or on the turn banner. Only where the turn leaves less than the height of one button, as a long one in the largest text on a phone on its side, do the buttons and the pill of guidance cover the end of the turn, rather than the card.
- **Works on the map:** an open work and its series, or the pinned works, are ringed area by area: a 3 dp line in the open work's color, ink when only pinned works are shown, on a 6 dp paper casing. Outside the rings 45% paper lies over the map, so roads and names stay readable. Rings and veil lie under every dot, cover and marker, and fade in and out.
- **Route pages:** planner, navigation and saved trips use the same map + card layout. The route preview opens with the whole trip's time as its figure and lists the stops as a timeline with a connecting line; a transit journey puts its sections and legs on the same rail. The stops of a trip under way stand on the same rail (done, next, ahead). A small dot at either end of the rail (`TimelineEnd`) says where the way begins when that is none of the places, and that it leads back there; every list of a trip's places has them. Wherever a map shows a way, the card on it says where that comes from, on the page of a saved trip as well. The main action of the route preview is the footer of its layer, as everywhere. A route map keeps the view its user has chosen when the phone is turned, the window changes or the appearance does, and never frames places closer than street level (zoom 17 as Google counts it).
- **Navigation:** what to do next stands at the top of the map, how long it still takes at the bottom, and the map is free in between.
  - *Banner* (`TurnBanner`): an arrow, the distance to the turn, the instruction, and the turn that follows right after it. Only the first part of a long instruction is large; what the service adds to it is small and at most two lines, so the map stays in view. A turn the route service names in no known way gets a neutral sign, never a guessed arrow. Planning again, waiting for a position and problems show here too. A screen reader hears it as one sentence.
  - *Card on the road:* opens small with the time left as its figure, the distance along the route, the arrival time, how much of that time is spent waiting for rides (from 10 minutes on), the next stop and "结束". On the way to a station a line below says which ride comes next, when it leaves and when to set out at the latest: the walk still ahead and 5 minutes in the station before it. "到达" joins them within 150 m of the stop, and further away "我已到达" stands in the opened card. With only a rough position allowed the app cannot see the user arrive, so "到达" stands in the small card all the way. A one-time hint about the lock screen stands in the small card, because a hint below the fold is none; in large text (from 1.3 times on) and in a window lower than 540 dp it would push the card over the map and the next turn, so there it waits in the opened card.
  - *Any card:* open all the way it covers the banner, so it says itself what the banner says (not for the ride under way, whose timetable is on the card). How far it is open is kept when the phone is turned, for each kind of card on its own. When its buttons have just changed, those that end the trip or move it on take no tap for half a second, because the trip changes them just when the user reaches for "到达"; a button that stays in its place takes every tap.
  - *Card at a place:* medium, with the place reached, the next one and how far it is. "去下一站" is the ink action, "完成" after the last place. Walking away also leads on.
  - *Rides* keep the medium card, because the timetable is what counts there; the banner names the line, when it leaves and where to get off.
  - *Map:* follows the user with the way ahead at the top and the user in the lower third. Dragging it ends that and shows "回到我的位置", or where large text leaves these words no room in one line a round button with the same icon, which TalkBack still calls that. Eight seconds after the last finger has left the map it returns to the user by itself; not while the whole way is shown, and not at a place. On a transit trip the way ahead is at the top while the user walks or looks for the platform; in a vehicle north is, from further away. The buttons on the map are the compass (north or the way ahead at the top), the whole way, and the voice. The whole way is framed again at every tap, clear of the buttons and the pill. The way to go is blue, dotted where a transit trip is walked, and rides have the color of their line. The leg under way is the strongest line, the rest of the way to the next place a little thinner. The way behind the user and the way to later places are thin and gray and lie below the others.
  - *In a map app:* the floating window has one ink action at a time. Its buttons open a page nobody sees: the map app stays in view, a small card says "请稍等" only when a step takes long, and a question floats over the dimmed map. The window grows with the system's font and shows a name in two lines. It is asked for until the user allows it or is content with the notification; the trip's card leads to the setting later. A distance is only told on the way and from a position that is not old, otherwise window and card say "等待定位". A paused trip that cannot go on yet keeps its notification, which says what is missing. The end looks like that of any other trip.
  - Leaving the screen never ends the trip; only "结束" does. The screen stays on while turns are told.
- **Pages:** Settings is a full page (`SettingsPage`): only a back arrow at the top, the page's name large as the first thing that scrolls, then groups of rows in muted rounded blocks under quiet labels. The location check is a second page inside it, the route service a page of its own, and both slide the same way. On the first screen the mark stands above the words, beside them in a window lower than 480 dp and at least 560 dp wide, and is left out where less than 56 dp remains for it.
- **Permissions:** Android is asked once per purpose, when the feature is used. After that the app says itself what is missing, with "去系统设置", and looks again by itself when the user comes back (`LookAgain`). Only location is required for guidance; without notifications it works, and only the shade and the lock screen stay empty.
- **Own location:** a dot with an arrow at its rim that shows which way the user faces, on every map. The arrow follows the phone's compass; on a bike or in a car it follows the road. Without a direction only the dot is drawn. It moves only when the heading changes by 2° or more, so a phone lying still does not redraw the map. A position coarser than 150 m, or one that could not be renewed, is a ring of the same size and colors without the arrow; it is hidden once it is ten minutes old.
- **Reachability:** honor status/navigation bars, cutouts and the keyboard, also at the sides of a phone lying on its side (`SheetInsets.start` and `end` hold them); the keyboard only shrinks the card's list and footer, never its handle or header. The system bars follow the app's own light/dark choice, not the phone's. Card footers (primary actions, and the reason an action is disabled) stay pinned outside the scrolling list. Where the window is too low for that, as in half of a split screen or in large text on a phone on its side, the home card, the card of a trip under way and the page of a saved trip begin their list with them instead, right below the header. A list resting at the top stays at the top when rows arrive above its first row, so late notices and area chips are not inserted out of view.

### Scene previews and live progress

- Keep each scene dot fixed at its coordinate. Place stills in free space near the dot and connect them with thin leaders. When nearby stills collide, let them share a row. Leave room for map controls and attribution.
- Keep the active position on the walking dots, station circle or rail between consecutive stops. A ring and pointer identify the active position in both appearances. Show text for uncertain or estimated progress.
- In the camera, keep three angles visible together on a phone. Mark the selected angle with ink and a check. Put the episode, timecode and opacity control next to the viewfinder.

## Elevation & Depth

The card and the floating controls lie on the map like paper: `paperShadow` draws one wide, faint shadow (7% black) with a slightly darker line under the edge (14% black), 24 dp for the card and 10 dp for the map controls, the trip pill and messages, and the card adds a hairline border. Phones before Android 9 cannot soften a shadow's color, so theirs is a third of the size. Everything is opaque. No blur or glass.

A shadow never clips what casts it, and anything that fades keeps its shadow's room inside the part that fades, because a layer drawn below full opacity is clipped to its bounds.

## Motion

[Motion.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Motion.kt) is the only place that names a spring or a duration.

- **Things that travel** (the card's height, a row finding its new place, the selected block of a control) settle on `Motion.spatial()`: a spring with damping 0.86 and stiffness 380.
- **Small controls answering a finger** use `Motion.control()`: damping 0.9, stiffness 700. Buttons, chips and pills give way to 0.97 of their size while pressed; every tappable thing shows a faint wash of ink instead of a ripple ([Press.kt](app/src/main/java/cn/anitabi/navigator/ui/design/Press.kt)); the theme names it as the indication inside `MaterialTheme`, which would otherwise put its ripple back.
- **Whatever only appears or leaves** fades in 180 ms; pictures fade in over 200 ms above a neutral block, without a spinner.
- **Screens:** the map screens (home, planner, navigation, saved trip) cross-fade in 220 ms, because their maps differ. Settings slides in 24 dp from the end side while it fades, and back out the other way. First launch cross-fades into the app, and the welcome screen's pieces rise in one after another (420 ms each, 70 ms apart), once.
- **The card between screens:** `LocalSheetMotion` remembers the last card's height, so the next screen's card starts there and springs to its own stage; it reads as one card changing shape.
- **Layers of the card:** the new layer fades in and travels 12 dp, rising when going deeper and sinking when coming back; the old one fades out in half the time. A leaving body stays where it was even when the next header is taller or shorter.
- **Lists:** every row of a `LazyColumn` has a key and `rowMotion()`, so adding, removing and reordering slide the rest.
- **Map:** a map fades in once its style has loaded, above a neutral block; floating controls scale and fade in and out.
- **Controls:** `Segmented` slides its selected block, `AddToggle` turns its plus into a check with a light haptic, `TripPill` rolls its number, `ToastCapsule` drops in from the top edge, `InkProgress` animates its 2 dp line.

Compose shortens all of it to nothing when the system's animations are switched off, and map camera motion checks the same setting.

## Shapes

Card top corners 28 dp; row groups, notices and muted blocks 20 dp; a pressed row 16 dp; thumbnails 14 dp (64 dp square); place screenshots 20 dp; badges 8 dp; dialogs 28 dp. Buttons (52 dp tall), chips, the search capsule and map controls are pills.

## Components

- **Actions.** Use one filled `InkButton` per action group. Frame secondary controls with `actionOutline` for at least 3:1 contrast against the paper surfaces. Use 18 sp semibold labels on regular buttons and 17 sp on compact `TextAction` buttons. Pair a 24 dp icon with a short verb, keep touch targets at least 48 dp square and move controls to separate rows when space runs out.
- **Two quick taps:** whatever turns into its opposite in the same place takes no tap for half a second after it did (`hasSettledOn`), so the second tap of two does not undo the first: 加入行程, 全部加入, 固定显示, 全部固定, the plus of a row (and the row itself where it opens nothing), the chips of related works and of vehicles, switches, headings that fold, the details of a ride, and the voice and compass buttons of guidance. The same goes for the main button of the planner, of a saved trip and of the navigation card, there also right after their page has opened (`comesWithPage`): "取消" comes up where "生成路线" was, and "结束" where "开始导航" was. What comes to lie under a finger that has just tapped rests as long: the answers of a question, the buttons of a home card that has just opened, which lie where the last rows of the card before it were, the entries of a menu, which in a low window opens over its own button, the lists and pages that a menu opens (`takingNoTapAtFirst`), and the rows that close up when one is taken out of the trip or of the later stops. A new layer of the card does not take the second tap on the same spot, wherever on the page the first one was made (`takingNoSecondTap`), so a place tapped twice does not open its picture as well; any other tap on it is meant, however soon it comes. Two quick taps on the cross therefore close one layer. Only the tap is held back: a swipe that begins with it moves the card or the list. Nor does the second tap send away the question or the menu that the first one has opened.
- **Card structure:** `SheetHeader` (title, optional subtitle and actions, close button with a content description), `SectionTitle`, `Notice` and `NoticeAction` (one sentence, optional warning tone), `EmptyNote` (one sentence and at most one action), `Figure`.
- **Lists:** `ListRow` (at least 56 dp, thumbnail or work dot, title, one supporting line; no divider), `AddToggle` (add/remove in the work color with a non-color check icon), `TimelineRow` (a numbered stop on a rail: done, next or ahead; the rail and its circles grow with large text), `TimelineEnd` (where a way begins or leads back to), `LineBadge` (the name of a line on its color, on paper with an edge where it has none).
- **Putting stops in order:** a long press or the handle lifts a row, which then follows the finger while the others make room (`ReorderState`); held at an edge, the list runs on under it. The arrows and TalkBack's actions move the same row one place at a time, and the row tapped stays under the finger.
- **Buttons side by side:** `ButtonRow` puts them on one line only while each can say its words there; otherwise they stand below each other in the same order.
- **Works:** `WorkDot`, `WorkChip` (opens the work layer, which also leaves only that work and its series on the map; drawn 40 dp tall inside 48 dp of room), `PlainChip`, `ToggleChip` (ink when chosen, faint when it cannot be changed), `ChipRow`.
- **Map:** `MapControls` (locate + layers), `MapButton`, `MapPill` ("回到我的位置", paper, a round button where its words do not fit), `TripPill` ("行程 · N", ink), `ScopePill` ("固定显示 · N", paper, opens the layer of shown works), `ToastCapsule`.
- **Pages and settings:** `PageBar`, `PageTitle`, `RowGroup`, `SettingRow`, `ValueRow`, `SwitchRow`, `ChoiceRow`, `Segmented`.
- **Overlays and progress:** `InkDialog` with `DialogAction`, `InkMenu` with `InkMenuItem`, `InkProgress` (a 2 dp line, moving when the amount is unknown). Material's `AlertDialog`, progress indicators, buttons and dividers are not used. `InkMenu` is the stock `DropdownMenu` given the paper's shape, edge and shadow; the date and time pickers are the only other stock Material surfaces, colored by the theme. A tap beside a question closes it like "取消". It does nothing where it would throw away what was just set (the day and the time of a ride, the later stops) or be kept as an answer (the question about AMap location, which is asked only once); Back still leads out of these.

## Copy

Copy lives in `ui/copy/*Copy.kt`. One sentence per message, no trailing full stop, no exclamation marks, emoji, filler particles or "您". Internal terms (索引, 核对, 提供方, 数据源, 缓存, 版本, SDK) do not appear in the interface outside legal and about text. Units read "12 个地点", "第 3 话", "800 米", "1.2 公里". Loading says "加载中"; success is not announced. `CopyStyleTest` checks every copy object and sample function output.

## Do's and Don'ts

### Do:

- Do keep one primary ink action per layer and let work colors carry identity.
- Do draw every valid place of the works shown as a work-colored dot, never clustered away or hidden while zooming, show every work unless one is open or pinned, and keep places when covers fail or are turned off.
- Do keep the one-active-map, AMap-consent-before-SDK, region fail-closed and saved-trip boundaries.
- Do name "Google Maps" exactly like this, whole and untranslated, wherever its routes are shown, and give the Transitous and OpenStreetMap credits their links.
- Do say every time by the clock of the places it is about.
- Do keep 14 sp text, 48 dp targets and TalkBack labels at large font scales.
- Do take every spring and duration from `Motion`, give list rows keys and `rowMotion()`, and build a card layer's parts outside composition so the layer that leaves can still be drawn.

### Don't:

- Don't add tab bars, nested cards or a second sheet on top of the card.
- Don't use wallpaper colors, blur or glass, or a brand accent other than work colors.
- Don't separate rows with divider lines or tint a whole row to show a choice.
- Don't show technical status text, success toasts or multi-sentence messages.
- Don't show a spinner where a line or a neutral block will do, or let something appear without a transition.
- Don't move geographic coordinates to fit the card.
- Don't make local search send a Bangumi request.
- Don't show the words of an exception; say in one sentence what happened and offer the next step.
