# Discovery map contract

## One map since v0.4

The home map is one MapLibre Native map (`org.maplibre.gl:android-sdk-opengl` 13.0.2; the plain `android-sdk` artifact needs Vulkan and crashes on devices without it, and below OpenGL ES 3.0 the app shows the map-unavailable message instead of creating a map) drawing the app's own style over Mapbox `mapbox-streets-v8` vector tiles. Everything is WGS-84, in China too, so nothing is converted or shifted. The Google and AMap base maps, the switch between them and the AMap SDK privacy consent are gone. The rules below supersede the clustering rules further down where they disagree.

- **Style.** `assets/map/style-light.json` and `style-dark.json`; `MapLibreRuntime` puts the Mapbox public token in at run time. A theme change loads the other style, which drops every runtime source, layer and image, so `MapLibreDiscoveryMapAdapter.attach` reinstalls the dots, markers and own-location symbol after each load. Rotation and the camera stay as they were.
- **Zoom scale.** The discovery logic, the saved cameras and the dot sizes use Google's zoom scale. MapLibre's zoom is one lower for the same view; the adapter adds or removes `ZOOM_OFFSET` (1) at its edge and nowhere else.
- **Dots.** Every point is a dot in its work's colour, put into vector tiles (`DiscoveryDotTiles`, `VectorTileWriter`) that the in-process `LocalTileServer` serves to a MapLibre `VectorSource`, and drawn by a circle layer. Dots are never clustered; of dots crowded into a cell a fraction of a dot wide only the top one is drawn, and taps still list them all. Radius grows evenly from 2.5 dp at zoom 4 to 5 dp at zoom 14, with a 1 to 1.5 dp ring (white, or near-black in dark). Overlapping dots draw in a fixed order, north to south. Two ways not to go back to: raster tiles, which MapLibre stretches while a zoom is under way (in v0.4.0 dots covered half the map for a moment), and one GeoJSON source, which keeps a copy of the whole data set for every zoom level (about 200 to 450 MB of native memory on an emulator, against 3 to 20 MB for the vector tiles).
- **Layer swaps.** A new dot layer is added before the old one is removed, and the old one goes only after the new one has been quiet for 250 ms, or after 1.5 s. Rebuilds happen only when ids, coordinates, colours or the theme change; detail-only refreshes redraw nothing, and a list republished faster than the 250 ms settle delay still draws.
- **Markers** are only work covers (`work:<subjectId>`, at most 24, zoom 7 to 14, one per work, collision-tested inside the content area; colour disc with the first letter when covers are off or fail) and highlights for the open and selected places (`point:<id>`, at most 64). They are features of one GeoJSON source drawn by one symbol layer above the dots.
- **Taps.** A tap is first checked against the marker layer with `queryRenderedFeatures`. Otherwise it is hit-tested against the last drawn dot snapshot and confirmed with the map's projection: the top dot under the finger wins, otherwise the nearest within 24 dp. Dots at the same coordinate, or within 2 dp at maximum zoom, open the overlap list. Taps never wait for a viewport read. A cover opens its work without moving the camera; a highlight or dot opens the place.
- **Accessibility.** Dots and covers are map pixels, not TalkBack nodes. The card's lists remain the accessible path to every place and work. Before v0.4 the Google and AMap cover markers carried the work title; MapLibre symbols do not.
- **Locate.** Fixes come from the platform `LocationManager` only: a recent fix (two minutes) moves the map at once; FUSED (API 31+), NETWORK and GPS (precise permission only) then race for a fresh fix. A refined fix re-centres only if the user has not moved the map and it moved further than its own uncertainty. The located zoom follows accuracy. Any qualified fix may be drawn; there is no region filter.
- **Framing.** Showing a work, a city or a set of places frames the shortest way round the world (`LongitudeSpan.kt`): places in Japan and Hawaii or America are framed across the Pacific, not across Europe. MapLibre takes such bounds with an east longitude past 180 and reports a view across the date line the same way, so `visibleGeoBounds` wraps it back before the index is queried. The map stops zooming out once the world fills the view's height, which leaves a portrait phone about 200 degrees; places that need more than the content area can show are framed where most of them are. The route map frames its stops and legs the same shortest way.
- **Flights.** A locate the user asked for flies when system animations are on: one move when both ends fit at the lower zoom, otherwise out to a zoom that shows both and back in. The camera carries the content padding, so the target lands in the content centre without a correcting pan. A gesture (`REASON_API_GESTURE`) cancels the flight and never reports arrival.
- **Locate without signal.** When nothing recent was cached and the fresh read finds no signal, the last fix the system still holds, ten minutes old at most, moves the map instead. It is drawn as a rough position and a notice says it is an earlier one; a startup locate shows it without the notice. Only when the system holds none does the user get the no-position message.
- **Attribution.** The MapLibre logo is off; the attribution button stays on, kept above the card by margins from the measured content area. Settings → 数据来源 lists Mapbox and OpenStreetMap. The Mapbox wordmark is not drawn yet.

## Selection and own location

Viewport selection is valid only for its data/member, filter, camera and measured-layout generation. Movement, commands, preparation, layout change, list mode and disposal invalidate it immediately. The ViewModel rejects late results and performs one selection update from the latest valid immutable snapshot; retained old markers confer no selection authority.

The own-location indicator is a separate symbol layer above the dots and covers. A qualified WGS-84 fix (`locationShown`) reaches the adapter and is drawn where it is, in one of two looks. A fix of 150 m or better that the latest read renewed is the dot. A coarser fix, or one the latest read could not renew, is a rough position (`isLocationApproximate`): a ring of the same size, without the heading arrow. A read that finds no signal keeps the point for ten minutes, counted from when it was read, and then hides it; a revoked permission or a switched-off location service removes it at once. Passive location updates and phone-heading changes do not move the camera. Heading is nullable, corrected for screen rotation and local magnetic declination, and stops with the map lifecycle; a rough position has none. The symbol rotates clockwise with the map.

This document contains no source point coordinates, titles, queries, credentials, route content, or endpoint secrets.

## Sources and implementation consequences

MapLibre signatures used here were checked with `javap` against the 13.0.2 AAR. Reference: [MapLibre Native Android API](https://maplibre.org/maplibre-native/android/api/).

| Scope | Contract and implementation |
| --- | --- |
| Thread and camera callbacks | Map operations run on the main thread. Camera movement invalidates calculation tokens; idle starts a 300 ms debounce. A gesture start retires pending automatic focus. |
| Projection | Screen coordinates are physical pixels relative to the map view. Visible bounds come from the projection's visible region; workers receive plain screen points, never SDK objects. |
| Padding and framing | Content padding is part of every camera the adapter builds, and attribution margins follow it. Bounds framing waits for a laid-out map. A tapped point uses minimum pixel pan; explicit focus uses the measured content centre. |
| Anchors and theme | A symbol's offset puts the bitmap's anchor on the coordinate. Light and dark are two app styles, not a server-side style. |
| Lifecycle | `MapLibreMapView` forwards the host lifecycle and disposes the view; there is one map per screen and no cross-map lease. |

## Data, privacy, and lifetime invariants

- `DiscoveryMapPoint.id` is the composite subject/point identity. Every point goes to the one map; there is no region filter.
- `dataVersion` identifies the coordinate/member set, including any caller-side filtering. Detail-only title/image changes do not reconstruct the spatial index. `FitAll.pointIds` frames a subset of the full data set without clipping outliers.
- Canonical points, user selections and the map's display coordinates are all WGS-84, passed through unchanged.
- `DiscoveryCameraPosition` is a view-only WGS-84 position saved with `crs = WGS84`. A camera saved by an older version is restored only if it was a Google camera; an AMap camera had a GCJ-02 centre and is dropped, so the map opens on its default view.
- Disposal detaches listeners and unregisters the adapter's dot tiles.
- No automatic reframing occurs on metadata, theme, selection, or panel updates. A first map with no camera command uses an authored country overview. Explicit restore/location commands take precedence. Navigation follow remains owned by the navigation session.

## Computation and rendering invariants

- The latitude-band index uses sorted longitude ranges, splitting date-line intervals into two disjoint queries. Duplicate composite identities are rejected; separate subjects with the same bare point ID remain distinct.
- Camera idle is debounced for 300 ms. A generation token includes data version and a monotonically increasing request number. Movement immediately invalidates it; cancellation and token checks precede publication. Index construction/query and clustering check cancellation on workers.
- Projection and marker updates remain on Main. Long loops yield after approximately 4 ms of work and retain every element. This is a scheduling budget, not a claim that an individual native call or a device frame always completes in 4 ms.
- Every visible member is in the dot tiles, except one hidden under another dot in the same cell; the viewport's visible IDs are the indexed members whose projection falls inside the content area. No point limits, distance clipping, or priority pruning are used.
- Covers are optional collision-tested decoration. Turning covers off, a missing cover, and load failure leave the work's colour disc and every dot intact. The image workload has three concurrent requests, an 8 MiB local decoded-image cache, HTTPS host validation, and a bounded failure cache. Covers are requested only for works currently shown with one. No main-site data fetch is caused by panning.
- Stable IDs drive add/update/remove differences; a visual selection or successful cover load updates an existing marker. Exactly overlapping dots return every member to the shared panel at any zoom.

## Verification and honest boundaries

`DiscoveryMapEngineTest` covers date-line and brute-force range equivalence, composite identity, stale generations, stable marker deltas and measured camera pan. Its synthetic scale test runs 1,000, 10,000, and 100,000 points, checks that the tiles draw no spot twice, and emits aggregate index/query/snapshot/tile durations. `DiscoveryDotSnapshotTest`, `DiscoveryDotTilesTest`, `DiscoveryMapHitTestTest`, `DiscoveryWorkAvatarsTest` and `DiscoveryDotLayerTest` cover draw order, the tile format, tile edges and the date line, tap resolution, cover choice and layer swaps. None of them emits real coordinates or titles.

Execution results and their scopes are recorded in the frontend acceptance report. Pure JVM timing is not SDK rendering, frame-time, accessibility, screenshot, or device evidence. Native projection/anchor, dense-map memory/frame observations, rotation, font scale and TalkBack rely on their dedicated checks; the contract alone does not prove them. CI does not run the native tests under `androidTest/.../ui/discovery/map/`. On an API 37 emulator on 2026-12-17, after the framing fix, `DiscoveryNativeMapInstrumentedTest` passed 9 of 10, `DiscoveryNativeTapInstrumentedTest` 4 of 4, `DiscoveryUserLocationNativeInstrumentedTest` 2 of 2 and `DiscoveryNativeViewportSelectionInstrumentedTest` 1 of 1; `DiscoveryCameraFlightNativeTest` passed 2 and skipped 1 on its assumption. `fitAllIncludesDateLineMembersAndDistantOutlierInsidePadding`, which failed on v0.4.0 and v0.4.1, passes. `gestureSurvivesLateCoverAndMeasuredPanelPadding` still times out waiting for the view after a drag near Tokyo, as it did on v0.4.0; it does not touch framing or the date line. `LongitudeSpanTest` and `DiscoveryMapEngineTest` cover the framing rule and the wrapped view on the JVM.

## Before v0.4

v0.3.1 and earlier drew the home map with the Google Navigation SDK outside China and the AMap SDK (GCJ-02) inside it, switched between them with a captured cross-fade, and required AMap SDK privacy consent first. The official-source reviews, emulator runs and acceptance notes for those SDKs are in this file's Git history (for example at `88ddb47`, the v0.3.1 release) and in the frontend acceptance documents; none of them applies to the MapLibre map.

Marker images are still requested with hardware bitmaps disabled, because marker artwork is composed on a software Canvas.
