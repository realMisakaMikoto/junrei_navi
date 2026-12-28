# Discovery data contract

## September 23 repair clarification

The index owns point identity, WGS84 coordinates and generation membership. A validated static page can verify same-generation details; an unversioned subject API cannot replace that authority or remove indexed points through an unverified folder flag. Successful HTTP completion is separate from subject coverage, validated pages and final index consistency. Same-generation refresh rebuilds membership from the fresh index and retains only consistent page completion records.

Image metadata rule version 1 is independent of the upstream generation. The shared resolver repairs only the initial `/images/<points|user|bangumi>/` prefix on the already approved image host, keeps the complete object suffix and version query, and validates unsafe source syntax before URL canonicalization. Request boundaries repair recognizable legacy stored references without clearing user data; legacy null metadata remains eligible for a source refresh. Thumbnail requests use h160; detail/viewer requests start at h360; original bytes require explicit action. Unknown query semantics are preserved. See [image diagnosis](IMAGE_LOADING_DIAGNOSIS.md) for actual evidence and remaining live-sample/UI limits.

Verified against public primary sources on 2026-09-15, 2026-09-16 and 2026-09-20. Samples were inspected in memory. This document records structure and aggregate checks only; it contains no source titles, coordinates, search terms, or response bodies.

## Authorized endpoints

The approved frontend redesign permits a narrow exception to the previous API-only rule:

- `https://www.anitabi.cn/d/g.json`: discovery index.
- `https://www.anitabi.cn/d/g{n}.json`: nonnegative detail page numbers calculated from the index.
- `https://api.anitabi.cn/bangumi/{subjectId}/points/detail` for missing subject details. A settled close-up may supply up to eight visible subject IDs to the existing queue.
- The image loader also uses `https://www.anitabi.cn/d/bangumi-icons.json` and the same origin's `/d/bangumi-icons.webp?v=<version>` for round cover thumbnails. The fixed paths carry no point or search data. The sheet is optional, checked on unmetered networks with map covers enabled, and reused on metered networks. It accepts at most 32 KiB of metadata, 600 unique positive IDs, and 1,500,000 bytes of WebP at the expected 20 columns of 60 px squares. Redirects are disabled. Unknown formats fall back to single images. A failed update retains the prior valid copy. A daily check only fetches a new sheet when the index changes.

Browsing pictures and the sheet share an evictable 128 MB disk cache. Identical cold requests share an in-flight download. Up to six concurrent h160 downloads leave capacity for a tapped detail. A visible h160 can fill in from memory while h360 loads. Clearing browsing pictures does not delete saved offline bundles or journal media.

The dedicated public metadata client uses the app's versioned technical User-Agent. It has no Firebase token, map key, cookie jar or HTTP authenticator. Redirects are disabled. It does not use the Swift client's alternate origins. Static requests carry only a cache query parameter, shared by every request in an update round; that parameter is not the dataset version.

Images accept HTTPS on `image.anitabi.cn`, without userinfo or a nonstandard port. A source root-relative image path is resolved against that host. Covers of works are also accepted from the two hosts where the index and Bangumi's search name them: `bgm-api.anitabi.cn`, Anitabi's copy of Bangumi's pictures (561 of the 1,587 works in the index of 2026-12-22, 500 of them named with plain `http`), and `lain.bgm.tv`, Bangumi's own host (two works of that index, and every work only Bangumi knows). Nothing but the path of a cover is accepted there, `/pic/cover/<size>/xx/yy/<name>` with an optional `/img` in front. The app always asks over HTTPS, drops the query and a `/r/<width>` prefix, and takes small pictures from the size folder `c`, because `plan` has no effect on these hosts. A cover named on `bgm-api.anitabi.cn` is asked for at `lain.bgm.tv` first, which has the same file at the same path (without `/img`), and at the copy only when Bangumi does not give it or can not be reached (`CoverSource`). Once Bangumi was out of reach, or had not answered for three seconds, the copy goes first for ten minutes, and what it does not give is asked for at Bangumi. When the copy refuses and Bangumi can not be reached, the cover counts as refused and is left alone for ten minutes. The copy is a Cloudflare Worker on the free plan, whose 100,000 requests a day are shared with Anitabi's own site. On 2026-12-25 at 17:38 Beijing time they were used up and it answered 429 (error 1027); [Cloudflare](https://developers.cloudflare.com/workers/platform/limits/) counts anew at midnight UTC. All other external absolute image URLs, protocol-relative URLs and unsupported image values are omitted, and a redirect may only lead to an address accepted here. A missing or rejected image never removes a point. Images are not downloaded by the discovery repository.

## Primary source evidence

- [Pinned Swift loader](https://github.com/anitabi/anitabi-swift-app/blob/51e597120c32932d5f9af129a2e2f9b08a74d3d6/anitabi/Home/AnitabiDataLoader.swift).
- [Current web application](https://www.anitabi.cn/map), whose observed loader was [`/_/b10d4589.js`](https://www.anitabi.cn/_/b10d4589.js). The deployed asset name is an observation, not a runtime dependency.
- [Official API documentation](https://github.com/anitabi/anitabi.cn-document/blob/main/api.md).
- Live index, first detail page and selected existing API responses, inspected without writing samples to the workspace.

The index sample contained 1,527 subjects and 50,579 point tuples, with a page size of 250. A subsequent same-round probe contained 1,531 subjects, still with page size 250. This is changing public data, not a fixed expected test count. The first detail page's subject IDs matched the corresponding index slice exactly; every index point in that slice had a detail row. The implementation derives page count with ceiling division, never the current number of pages.

## Index mapping

Root: `[subjectRows, pageSize, modified]`. Subject rows have 18 fields. The adapter consumes:

| Index | Meaning |
| --- | --- |
| 0 | Numeric subject ID |
| 1 | Chinese name |
| 2 | English name |
| 3 | Original name |
| 4 | City label supplied by Anitabi |
| 5 | Subject color |
| 6 | Cover image |
| 9, 10 | Latitude and longitude of the middle of the map Anitabi opens for the work, mostly in the city of field 4; zero or null when there is none |
| 12 | Flat point tuples: `[pointId, latitude, longitude, priority]` repeated |

Remaining subject fields are not needed to place discovery markers. The middle of a work's map places none either: it only helps to find a city that few works name. A value that is no place on earth is left out and does not reject the index. Coordinates are parsed as `Double`, explicitly latitude before longitude. Optional zero/null sentinels are not presented as text. Structural corruption, conflicting duplicate identities, non-finite/out-of-range coordinates, missing required fields and truncated point tuples reject the new index. An invalid update never replaces the old valid index.

Point identity is always `subjectId::pointId`. Identical repeated point tuples are deduplicated within a subject; the same raw ID in different subjects remains two independent points. Duplicate subject rows and conflicting duplicate point tuples fail validation.

The dataset version combines the source `modified` value with a SHA-256 digest of the parsed index document. A changed payload with an unchanged source timestamp is therefore a new generation too.

## Detail mapping

Page root: a list of `[subjectId, theme, pointRows, modified]` cells. Point rows have 15 fields:

| Index | Meaning |
| --- | --- |
| 0 | Point ID |
| 1 | Name |
| 2 | Chinese name |
| 3 | Folder flag |
| 4 | Source map ID, not consumed |
| 5 | Contributor ID, not consumed |
| 6 | Image |
| 7 | Folder ID |
| 8 | Episode, string or number |
| 9 | Timecode in seconds |
| 10 | Description (`mark` in the web parser) |
| 11 | Source attribution |
| 12 | Source URL |
| 13 | Folder label |
| 14 | Density, not consumed |

The pinned Swift loader labels slots 2 and 13 differently. Android follows the verified current web parser: slot 2 is `cn`, slot 13 is `folder`. It does not translate the Swift offsets blindly. A referenced folder row can supply a group name; folder rows themselves never become navigation points. Unknown optional fields remain absent. Ungrouped points remain available to the UI.

Detail merging updates display metadata only. It never reads API coordinates into the discovery model, creates a new marker without an index coordinate, or modifies a selected/saved journey. A refreshed row also clears optional fields removed by the new data, instead of retaining old metadata under a fresh label.

## Coordinate evidence boundary

The 2026-09-20 follow-up selected three subjects from the current index itself (first, middle and last eligible rows with at least three indexed points), rather than relying on remembered subject IDs. The index returned HTTP 200 with 1,533 subjects and page size 250. All six subject requests returned HTTP 200. Their detail arrays contained 26, 10 and 3 point objects; recursively inspecting every response found no point-level `geo` values. Two lightweight responses contained a root `geo`, but this describes the subject center and cannot establish any individual point's coordinate.

A full field/type inspection of the middle sample confirmed that the lightweight point collection is named `litePoints`. Its 10 entries contained only `id`, `cn`, `name`, `image`, `s`, `origin` and `originURL` across optional field variants. The matching detail response's 10 entries used `id`, `name`, `image`, `ep`, `s`, `origin` and `originURL`. Neither collection hid coordinates in a wrapper, alternative field name or numeric tuple. Responses stayed in process memory; only structure, counts and HTTP status were emitted, with serial requests spaced by two seconds and the app's versioned technical User-Agent. No credentials, cookies or alternate origins were used.

Consequently **a live new-index versus old-API coordinate equality check remains unproven**: there were zero comparable point-coordinate pairs, not a successful equality result. Current official API documentation still includes `geo` in its lightweight-point and detail examples, so the observed metadata-only samples differ from the documented examples. The verified evidence does not establish whether this behavior applies to every subject or why the service omits those fields. The old adapter's empty-coordinate default cannot supply a coordinate baseline; subject centers must not be substituted. The user approved the replacement acceptance basis below on 2026-09-21; this does not change the original comparison's unproven result.

A September 21 independent follow-up used the two subjects explicitly linked by the official API document, rather than another arbitrary index sample. The document revision was `61c62f78ad15699e612065f06646c76af8e3db8f`; both subjects existed in the 1,533-subject current index. Their two lightweight responses contained 10 rows each; the detail responses contained 84 and 63 rows. None had the documented point-level `geo` field, so all four comparisons again had zero comparable pairs. Requests were serial with two-second spacing and the versioned technical User-Agent; responses and comparison values remained in memory. No new endpoint, credential, cookie or mirror was used. This strengthens the observed absence of a usable old-API baseline without claiming that every subject or future response behaves identically.

What is established: the current web index parser explicitly maps the tuple to `[latitude, longitude]`; the previously observed deployed script remained available on 2026-09-20 and still contained the point mapping `geo:[b[I+1],b[I+2]]`. Synthetic regression tests verify exact Double preservation, no coordinate overwrite during API/page merging, and subject-scoped identity. Device projection, Google/Amap conversion and old saved-journey coordinate checks belong to the separate integration acceptance work.

### Approved replacement baseline (2026-09-21)

The user explicitly approved replacing the unavailable live old-API same-ID comparison with three required evidence layers: **the current primary web parsing contract, native Google and AMap projection/anchor checks, and saved-coordinate regression checks**. All three layers have recorded evidence at the [requirement matrix](FRONTEND_REQUIREMENT_MATRIX.md)'s stated scopes, including actual API 37 ARM AMap projection on the repaired signed artifact. The user's later option **"1"** on 2026-09-21 separately accepted **API 37 native AMap + API 26 UI/Google/safe fallback**; API 26 native AMap remains untested. The original live old/new comparison stays unproven and must never be relabeled as passed. Neither approval authorizes coordinate correction, a new data origin or wider network access.

Execution update: `cb89265` passed exact-head CI `35556295376` and signed build `35557984317`; artifact hashes/fixed signer were independently verified. API 37 passed all three AMap native cases and seven Google native cases, including coordinate anchors across presentation changes; local 417 JVM and saved-coordinate results retain their recorded scope. The first AMap suite had one initial tap-callback timeout after projection/pixel checks had passed; the same APK then passed the single case, full suite and visual-capture case. Its cause is unproven and the initial failure is retained. API 26 passed unsupported-ABI safe fallback as part of the user's explicitly accepted substitute; it does not establish native AMap projection. See the [signed test plan](FRONTEND_SIGNED_TEST_PLAN.md).

## State, lifecycle and cache

- `indexAvailable`: a valid coordinate index exists, independently of detail loading.
- `detailsComplete`: every remaining index point has some detail content, which may be from the previous generation.
- `detailsCurrent`: every dynamic page validated, every point's detail version matches the index, and the final index recheck matched.
- API-prioritized content is tagged `api:<indexVersion>`, because that endpoint does not establish index-generation consistency. It cannot substitute for a validated current detail page.
- Missing/failed/malformed pages remain retryable even when the initial index check happened less than 24 hours ago. Old details are an explicit stale fallback.
- A successful, complete cache is checked again after 24 hours; manual refresh checks immediately. Cache state appears before network updates.
- One network request runs at a time, with a one-second interval. An already queued subject request gets the next network slot before subsequent bulk pages. Duplicate in-flight requests for the same subject share one deferred result.
- Backgrounding cancels the update and subject work; foregrounding resumes from validated pages. There is no polling triggered by camera movement, local search, clustering or filtering.
- An update that failed for lack of a network is done again when the phone gets one while the app is open: still one request at a time, and without polling. A manual update that was cut off stays owed. A server that answers with an error is reported as `SERVICE`, not as a missing network. When only one page got no answer and the next requests did, nothing is wrong any more but the snapshot stays unfinished (`endVersionVerified` is false): the home card says that some places did not load and offers another try, and a new network fetches the page.
- Once every detail is current, an error met on the way no longer counts: neither that of a single work nor that of an earlier write. Only the last write of the round decides whether the places are kept.
- A work outside the index is asked for again after 24 hours. Until the answer is there, or when it fails, a stored copy with places stands in after five seconds at most. A copy without places does so only while its day lasts: after that the card says that the work could not be loaded, and offers to try again.
- Only a whole list takes places away from such a work. A place without a position, or one missing from a list that is shorter than announced or does not say how long it is, keeps the position of the older copy, and the incomplete copy is asked for again at the next opening. When a work has places and none can be shown, that is a failure to be tried again, not a work without places.
- At the end of a round, the index is fetched again using the same cache token. A generation mismatch leaves detail freshness unverified and permits another update.

`FileDiscoveryCache` writes typed snapshots under the app cache directory, separately from Room schema 2 and `StoredTourV2`. A pending file is flushed and atomically moved over `current.json`; a new generation preserves the previous valid generation. A pending file that could not be written to its end, or that was left when the app ended, is deleted, so a full phone gets the space back. Corrupted current data falls back to `previous.json` and is never promoted over that backup. Only the current and previous generations are retained, plus the transient pending write. No route response or provider content enters this cache.

## Validation and encountered issues

JVM tests use synthetic data only and cover mapping, precision, ID collisions, malformed data, folder handling, optional values, image restrictions, stale carry-over, dynamic pages, the 24-hour interval, manual refresh, missing/wrong pages, final-version mismatch, subject request deduplication, lifecycle cancellation and atomic-cache recovery. HTTP tests inspect constructed requests, plus a local MockWebServer redirect test; they do not contact a public service.

At authoring time these tests were prepared but had not yet been run; the root task coordinates Gradle execution and records the actual outcome in the frontend acceptance document.

Read-only research initially received HTTP 403 using Python's default User-Agent. Retrying the same authorized public data endpoint with the app's technical User-Agent through curl succeeded. The webpage's minified script tags also omitted quoted `src` values, so a quoted-only extraction initially found no scripts; extraction of the actual deployed asset paths located and verified the current parser. Neither issue required credentials, mirrors or production changes.
