# Product context

## Product and audience

Anitabi Navigator (巡礼手帳) is a native Android app for discovering animation filming locations and arranging a personal pilgrimage. People browse places across works, add places to a trip, plan one-provider routes, and follow road or transit guidance.

## Current brief (map first, ink on paper)

- Open on a full-screen map with one bottom card; restore active navigation when present. First launch is one screen, and location is optional.
- No tab bar. The card carries search, works, places, the current trip and saved trips, layer by layer; Back returns one layer and each layer keeps its stage and scroll position. Settings and saved trips are also in the card's ⋯ menu.
- Search local works, places and cities separately from explicit Bangumi search.
- Opening a work leaves only its places and those of the same series on the map, rings the areas they lie in and fades the rest; closing it brings every work back. Works can also be pinned: they stay on the map, across restarts, until they are released.
- Which works belong to one series is looked up from Bangumi when a work is opened. The story line and the same work in another medium are shown together; spin-offs and shared worlds are only offered. A switch in the layers menu turns the lookup off.
- Adding places to the trip never depends on what the map shows. Every valid point of the works shown is a dot in its work's color; none is clustered away or hidden while zooming.
- Planner, navigation and saved trips use the same map + card layout. The card becomes a side panel on wide screens. Support dark appearance, font scaling and TalkBack.
- Every change of screen, card layer, list and control is animated with one shared set of motion, and none of it plays when the system's animations are switched off.
- Ask for notifications, overlay, AMap consent and background running only when the feature that needs them is used.
- While a map is in front, the own position is renewed every second and its dot glides instead of jumping. It comes from the phone's own providers, Google's fused provider where the phone has it and, inside mainland China after consent, AMap's location service; leaving the map stops all of them.

## Field use

- At street level, show scene previews beside their real map dots. Offset or group the pictures when space is tight. Selecting a picture opens the corresponding scene.
- Save wishes by scene and build trips by day. Separate arrival, photography, reshoots and access restrictions. Keep private stops out of the default share. Preview changes to the return schedule before applying them.
- Keep downloaded maps and reference images available across restarts. Preserve original photos independently from the optional comparison and the download cache.
- Use a single position along the active walk or ride for the timeline, upcoming action, notification and floating window. Wait for boarding and use ordered stops. Label timetable estimates. Avoid inventing progress when the evidence is missing.
- Pair each spoken instruction with a vibration. Use a short preview and a long action cue for turns, two short pulses at two remaining stops and a set of long pulses at the last stop.

## Durable constraints

- The app's own ink-and-paper controls on the Material 3 theme (only the date and time pickers are stock), Android Back behavior, system fonts, at least 14 sp text and 48 dp touch targets.
- Neutral surfaces, dark-ink primary actions and per-work colors. The palette does not follow wallpaper colors.
- Short, plain copy without technical terms; one sentence per message.
- Appearance defaults to system, with manual light/dark options. Map screenshots default on; turning them off never removes places.
- Preserve saved trips, provider separation, privacy consent, quotas, route lifecycles and external navigation behavior.
- Only one active map. Never change geographic coordinates for visual positioning.

## Evidence boundary

This context records the approved brief. It does not assert completed visual, device, navigation or performance acceptance; those results belong in [FRONTEND_V3_DESIGN.md](docs/FRONTEND_V3_DESIGN.md) and the pull request record.
