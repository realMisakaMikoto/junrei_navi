# Product context

## Product and audience

Anitabi Navigator (巡礼手帳) is a native Android app for discovering animation filming locations and arranging a personal pilgrimage. People browse places across works, add places to a trip, plan one-provider routes, and follow road or transit guidance.

## Current brief (map first, ink on paper)

- Open on a full-screen map with one bottom card; restore active navigation when present. First launch is one screen, and location is optional.
- No tab bar. The card carries search, works, places, the current trip and saved trips, layer by layer; Back returns one layer and each layer keeps its stage and scroll position. Settings and saved trips are also in the card's ⋯ menu.
- Search local works, places and cities separately from explicit Bangumi search.
- Work chips open the work. Adding places to the trip never depends on map filters. Every valid point remains on the map as a dot in its work's color; none is clustered away or hidden while zooming.
- Planner, navigation and saved trips use the same map + card layout. The card becomes a side panel on wide screens. Support dark appearance, font scaling and TalkBack.
- Every change of screen, card layer, list and control is animated with one shared set of motion, and none of it plays when the system's animations are switched off.
- Ask for notifications, overlay, AMap consent and background running only when the feature that needs them is used.
- While a map is in front, the own position is renewed every second and its dot glides instead of jumping. It comes from the phone's own providers, Google's fused provider where the phone has it and, inside mainland China after consent, AMap's location service; leaving the map stops all of them.

## Durable constraints

- The app's own ink-and-paper controls on the Material 3 theme (only the date and time pickers are stock), Android Back behavior, system fonts, at least 14 sp text and 48 dp touch targets.
- Neutral surfaces, dark-ink primary actions and per-work colors. The palette does not follow wallpaper colors.
- Short, plain copy without technical terms; one sentence per message.
- Appearance defaults to system, with manual light/dark options. Map screenshots default on; turning them off never removes places.
- Preserve saved trips, provider separation, privacy consent, quotas, route lifecycles and external navigation behavior.
- Only one active map. Never change geographic coordinates for visual positioning.

## Evidence boundary

This context records the approved brief. It does not assert completed visual, device, navigation or performance acceptance; those results belong in [FRONTEND_V3_DESIGN.md](docs/FRONTEND_V3_DESIGN.md) and the pull request record.
