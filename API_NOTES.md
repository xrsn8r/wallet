# Seanime API notes (Phase 0)

Studied from the Seanime source at **v3.10.5** (commit `d4d58b2`, 21 Nov 2026).
File references below are paths inside `github.com/5rahim/seanime`.

The API is the same one the Seanime web UI uses. Nothing here is a public,
versioned API, so pin your server version (see PLAN.md) and re-check these
notes before upgrading.

---

## 0. Response format

Every JSON endpoint wraps its result (`internal/handlers/response.go`):

```json
{ "data": <result> }        // success
{ "error": "message" }      // failure (HTTP 4xx/5xx)
```

Base path: `https://<server>/api/v1/...`

---

## 1. Authentication (server password)

`internal/handlers/server_auth_middleware.go`, `internal/core/app.go:232`

- The token is **SHA-256 of the password, as lowercase hex**. The web login page
  does the same (`seanime-web/src/app/public/auth/server-auth.tsx`).
- Send it on every request as a header:

  ```
  X-Seanime-Token: <sha256hex(password)>
  ```
- Wrong or missing token → `401 {"error":"UNAUTHENTICATED"}`. Repeated failures
  are rate-limited (`429`), so the app must not retry a bad password in a loop.
- `GET /api/v1/status` always answers but returns a stripped-down result when
  unauthenticated, so it is **not** a good login check. The app checks the
  password with `GET /api/v1/anilist/collection` instead (401 = wrong password).
- The websocket (`/events`) takes the same hash as a query parameter:
  `?token=<sha256hex(password)>`.
- When a password is set, Seanime's "trusted local request" and CORS checks
  are relaxed (`isRequestPermitted` returns true), so a phone app is allowed.

### Client identity (needed for streaming)

`internal/handlers/client_identity.go`, `routes.go` (client ID middleware)

Seanime gives every client an ID, and some events are sent **only to one
client ID**. Every response carries:

```
X-Seanime-Client-Id: <uuid>
X-Seanime-Client-Id-Proof: <HMAC token>
```

and the websocket's first message is:

```json
{"type":"client-identity","payload":{"clientId":"…","proof":"…","platform":""}}
```

The app must reuse that ID + proof on later requests
(`X-Seanime-Client-Id` / `X-Seanime-Client-Id-Proof` headers). The server
ignores the `clientId` field in request bodies when a signed header is present
(`getRequestClientId` in `local_security.go`), so the header and the websocket
must agree.

**What the app does:** open the websocket first, read `client-identity`, then
send that ID + proof as headers on every HTTP call.

---

## 2. List the AniList collection

`internal/handlers/anilist.go`

| Call | Meaning |
| --- | --- |
| `GET  /api/v1/anilist/collection` | Cached collection (fast) |
| `POST /api/v1/anilist/collection` | Re-fetch from AniList (slow, refreshes cache) |
| `GET  /api/v1/anilist/collection/raw` | Same, but custom lists not filtered out |

Shape (`seanime-web/src/api/generated/types.ts`, `AL_AnimeCollection`):

```text
data.MediaListCollection.lists[]          ← note the capital M
  .status        CURRENT | PLANNING | COMPLETED | DROPPED | PAUSED | REPEATING
  .name, .isCustomList
  .entries[]
    .progress    episodes watched on AniList
    .status, .score
    .media
      .id                AniList ID  (the key for everything else)
      .idMal             MyAnimeList ID (needed for AniSkip later)
      .title.userPreferred / .english / .romaji
      .bannerImage       ← the wide banner art for Phase 3
      .coverImage.extraLarge / .large / .color
      .episodes, .status, .format, .meanScore, .description
      .nextAiringEpisode { airingAt, episode }
```

Phase 3 also has `GET /api/v1/library/collection` (Seanime's own "library"
view, includes a `continueWatchingList`) but it is built around local files;
for a streaming-only setup the AniList collection above is the reliable source.

---

## 3. Episode list for a show

`internal/handlers/anime.go` → `GET /api/v1/anime/episode-collection/{anilistId}`

```text
data.hasMappingError   true when Seanime could not match AniDB metadata
data.episodes[]
  .episodeNumber       AniList-relative number (1, 2, 3…)
  .aniDBEpisode        string, e.g. "1", "S1" — pass this to the stream call
  .progressNumber      number to report to AniList (usually = episodeNumber)
  .displayTitle        "Episode 1"
  .episodeTitle        "The Beginning"
  .episodeMetadata.image / .summary / .length / .isFiller
```

Also useful later: `GET /api/v1/library/anime-entry/{anilistId}` returns the
full entry (media + AniList list data + episodes).

---

## 4. Start a Premiumize stream and get a playable URL

`internal/handlers/debrid.go` (`HandleDebridStartStream`),
`internal/debrid/client/stream.go`

**The key finding:** `POST /api/v1/debrid/stream/start` only returns `true`.
The actual URL arrives later **over the websocket**, the same way Seanime
hands links to an "external player". So the plan's fallback ("register as an
external player") is the real mechanism, and it works without any setting on
the server.

### Steps

1. Open the websocket:
   `wss://<server>/events?token=<hash>` → read `client-identity`.
2. Start the stream:

   ```http
   POST /api/v1/debrid/stream/start
   X-Seanime-Token: <hash>
   X-Seanime-Client-Id: <id>
   X-Seanime-Client-Id-Proof: <proof>
   Content-Type: application/json

   {
     "mediaId": 21,
     "episodeNumber": 1,
     "aniDBEpisode": "1",
     "autoSelect": true,
     "torrent": null,
     "fileId": "",
     "playbackType": "externalPlayerLink",
     "clientId": "<id>"
   }
   ```

   - `autoSelect: true` lets Seanime search the torrent providers and pick a
     release using its own debrid settings (preferred resolution in
     Seanime → Settings → Debrid). This is the auto-pick from the plan.
   - `playbackType` choices: `default` (server launches its own media player,
     useless for us), `externalPlayerLink` (send URL to this client — what we
     use), `none` / `noneAndAwait` (only status events, no URL),
     `nativeplayer` (Seanime desktop app only).
3. Watch websocket messages (`{"type": "...", "payload": ...}`):

   | type | payload | meaning |
   | --- | --- | --- |
   | `debrid-stream-state` | `{status, torrentName, message}` | progress; `status` is `downloading`, `started`, `ready` or `failed` |
   | `external-player-open-url` | `{url, mediaId, episodeNumber, mediaTitle}` | **the playable Premiumize URL**, sent only to our client ID |
   | `show-indefinite-loader` / `hide-indefinite-loader` | `"debridstream"` | UI hints, can be ignored |
   | `error-toast` / `info-toast` | string | human-readable messages worth showing |

4. Play `payload.url` directly in mpv. It is a direct HTTPS download link
   from Premiumize (`internal/debrid/premiumize`, `GetTorrentDownloadUrl`),
   not proxied through the VPS, so the video goes Premiumize → phone.
5. To abort: `POST /api/v1/debrid/stream/cancel` with
   `{"options":{"removeTorrent":false}}`.

Notes:
- If the torrent is not cached on Premiumize yet, Seanime adds it and polls
  every 5 s; `debrid-stream-state` messages report progress until it is ready.
- Send a websocket `{"type":"ping","payload":{"timestamp":…}}` every ~25 s
  so reverse proxies don't drop an idle connection (server replies `pong`).
- Manual release picking (the plan's "source picker") uses
  `POST /api/v1/torrent/search` (`{type:"smart", media, episodeNumber,
  resolution, bestRelease}`), then the same `stream/start` call with
  `autoSelect:false` and the chosen `torrent` object. Not needed for Phase 0.

---

## 5. Update AniList progress

`internal/handlers/anime_entries.go`

```http
POST /api/v1/library/anime-entry/update-progress
{ "mediaId": 21, "episodeNumber": 5, "totalEpisodes": 12, "malId": 0 }
```

Sets AniList progress to `episodeNumber` (use the episode's
`progressNumber`) and refreshes Seanime's cached collection. The source notes
this endpoint is what Seanime's own "online streaming" feature uses, i.e.
exactly the case where Seanime isn't running the player itself.

(`/api/v1/playback-manager/manual-tracking/start` is the web UI's way of
tracking an external player, but it polls the player itself, so it doesn't fit
an embedded mpv. We report progress ourselves.)

---

## 6. Are watch positions stored server-side? Yes — "Continuity"

`internal/continuity/`, `internal/handlers/continuity.go`

| Call | Meaning |
| --- | --- |
| `GET   /api/v1/continuity/item/{anilistId}` | `{found, item}` for one show |
| `GET   /api/v1/continuity/history` | map of anilistId → item |
| `PATCH /api/v1/continuity/item` | save a position |

```json
PATCH /api/v1/continuity/item
{ "options": {
    "mediaId": 21, "episodeNumber": 5,
    "currentTime": 734.2, "duration": 1420.0,
    "kind": "external_player"
} }
```

Item fields: `kind` (`onlinestream` | `mediastream` | `external_player`),
`mediaId`, `episodeNumber`, `currentTime` (s), `duration` (s),
`timeAdded`, `timeUpdated`.

Limits that matter for the plan:
- **Only one item per show** (the last episode touched), not one per episode.
- Max 100 shows; oldest dropped first.
- The server **hides** an item when it is under 5 % or at/over 90 % watched.
- Only works when **Settings → App → Episodes → "Enable watch history"** is
  turned on in Seanime (setting `library.enableWatchContinuity`). When off, reads return `found:false` and writes
  are ignored.

So: Seanime can provide cross-device resume for "the episode I was last on",
which covers the stretch goal. The phone should still keep its own per-episode
positions (PLAN.md design) and additionally push the latest position to
Continuity so the PC sees it. That's a Phase 2 decision.

---

## 7. Verified on a real phone (2 Dec 2026)

Tested against the owner's server (Seanime **3.10.5 Saisei**, Linux, Docker
image `ethxn/seanime`) with the Phase 0 test build:

- Password login, live websocket and client identity: work.
- AniList collection and episode list: work.
- `debrid/stream/start` with `autoSelect` + `externalPlayerLink`: the
  Premiumize URL arrives over the websocket and plays in embedded mpv from the
  phone's own network, subtitles included.

Pin the server to the tested version: in `/opt/stack/docker-compose.yml`
change `ethxn/seanime:latest` to `ethxn/seanime:3.10.5`.
