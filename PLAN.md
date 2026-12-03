# Anime App Plan — Custom Android Client for Seanime

Dec 2, 2026 · Christian

> Copied from the "Anime App Plan" doc. The architecture diagram embedded in the doc is not reproduced here.

## Goal

Build an Android app that replaces the Seanime Android client with three things it lacks: big banner artwork, a stronger player, and reliable resume-from-where-I-left-off.

The app is a front end only. Your existing Seanime server keeps doing the hard work: AniList, finding releases and streaming through Premiumize. That keeps the first version small enough to build without being a coder.

Why resume breaks today: when Seanime hands a stream to mpv, the link is a fresh Premiumize URL each time. mpv remembers positions per URL, so it never recognizes the episode again. An app that owns its player can save positions by show and episode instead.

## How it fits your setup

The app only talks to your Seanime server at xrsn8r-anime.duckdns.org, so it needs no Premiumize or AniList keys of its own.

*(diagram: app architecture · phone, VPS, outside services)*

Seanime keeps the AniList login and the Premiumize key and hands the app a playable stream. The app keeps resume positions on the phone and fetches skip times from AniSkip directly.

## Version 1 features

Version 1 covers banners, the player and resume. Everything else waits for version 2.

| Area | Feature | Notes |
| --- | --- | --- |
| Home | Hero banner carousel | Full-width AniList banner art for shows you're watching and airing now |
| Home | Continue watching row | Thumbnail, episode number and a progress bar from saved positions |
| Home | Watching, airing, planning rows | Pulled from your AniList lists through Seanime |
| Details | Banner header + episode list | Synopsis, score, next-airing time, watched marks per episode |
| Player | Embedded mpv | Plays the Premiumize stream inside the app, not an external player |
| Player | Resume | Saves position every few seconds; asks to resume or start over |
| Player | Subtitle styling | Font, size, colour, outline, position, and a force-override toggle for styled fansubs |
| Player | Skip intro / outro | Skip button using the free AniSkip timestamp database |
| Player | Auto-play next | Countdown overlay near the end, then loads the next episode |
| Player | Gestures | Swipe for brightness, volume and seeking; double-tap to skip 10 s |
| Player | Track pickers | Audio and subtitle track selection, playback speed |
| Progress | AniList sync | Marks the episode watched through Seanime past about 85% |
| Settings | Server setup | Seanime address and password, saved securely on the phone |

Version 2 ideas: offline downloads, Simkl sync, a manga reader, a desktop build and an Android TV build.

## Resume playback design

Positions are saved by show and episode, never by stream link. Then a new Premiumize URL still resumes in the right spot.

1. **Key:** AniList show ID + episode number. This stays the same no matter which release or link plays.
2. **Save:** write the position to a local database on the phone every 5 seconds, plus on pause, on leaving the player and when the app goes to the background.
3. **Resume:** opening an episode with a saved position over 30 seconds shows "Resume from 12:34" or "Start over". Episodes past the watched mark start from the beginning.
4. **Watched mark:** past about 85%, or once the outro starts, tell Seanime to update AniList progress, then clear the saved position.
5. **Continue watching row:** built from saved positions, newest first, so the home screen always shows where you stopped.

Cross-device resume (stop on the phone, finish on the PC) is a stretch goal. Seanime may already store watch positions on the server; if its API exposes them, the app reads and writes those instead of keeping positions only on the phone. Claude Code should check this in phase 0.

## Tech stack

Native Android in Kotlin, chosen because Android comes first and Compose can later stretch to desktop and TV.

| Piece | Choice | Why |
| --- | --- | --- |
| Language + UI | Kotlin, Jetpack Compose | Modern native Android; good for banner-heavy layouts and animation |
| Player | libmpv (prebuilt Android build, like mpv-android and Nuvio use) | Same engine you already like; full subtitle styling control |
| Networking | OkHttp + Retrofit or Ktor | Talks to the Seanime server API |
| Images | Coil | Loads and caches AniList banners and covers |
| Local storage | Room (positions), DataStore (settings) | Positions survive app restarts |
| Secrets | Encrypted storage for the server password | Password never stored in plain text |
| Skip times | AniSkip API | Free crowd-sourced intro/outro timestamps by MAL ID + episode |
| Later platforms | Compose Multiplatform | Reuse screens for a desktop and Android TV build |

Subtitle settings map straight onto mpv options: `sub-font`, `sub-font-size`, `sub-color`, `sub-border-size`, `sub-pos` and `sub-ass-override`. The app bundles a few fonts and points mpv at them with `sub-fonts-dir`.

## Screens and flows

Five screens cover version 1. Watching an episode should take two taps from the home screen.

| Screen | What's on it |
| --- | --- |
| Home | Banner carousel, Continue watching, Watching, Airing this season, Planning |
| Details | Banner header, synopsis, score, next airing, episode list with watched and in-progress marks |
| Source picker | Shown only when auto-pick fails: releases found by Seanime, with resolution, group and size |
| Player | mpv video, controls, skip intro/outro, next-episode countdown, track and subtitle menus |
| Settings | Server address and password, subtitle style with live preview, player defaults, auto-pick rules |

Main flow:

1. Tap a banner or a Continue watching card.
2. Details opens; tap an episode (or Resume).
3. The app asks Seanime for a Premiumize stream, auto-picking your preferred release (for example 1080p from a favourite group).
4. The player opens, offers Resume if there's a saved position, and plays.
5. Near the end, the next episode counts down; AniList updates in the background.

## Build phases

Build in five phases, each ending in an APK you install and test on your phone. Phase 0 decides whether the plan works as written.

1. **Phase 0 — API check. ✅ Done 2 Dec 2026, playback confirmed on the phone.** Claude Code reads the Seanime source, finds the endpoints the web UI uses, and confirms the app can log in with your password, list your AniList shows, and get a Premiumize stream URL for an episode. Output: a short API notes file and a test screen that plays one episode.
2. **Phase 1 — Player.** Embedded mpv with controls, gestures, track pickers and subtitle styling. Output: any episode plays inside the app with your font.
3. **Phase 2 — Resume + progress.** Position saving, the resume prompt, the watched mark and AniList sync.
4. **Phase 3 — Home + details.** Banner carousel, rows, details page, episode list.
5. **Phase 4 — Polish.** Skip intro/outro, auto-next countdown, release auto-pick rules, settings screen, app icon.

Pin your Seanime server to the version tested in phase 0. In `/opt/stack/docker-compose.yml`, change `ethxn/seanime:latest` to that version's tag, and only update after checking the app still works.

## Risks and open questions

The biggest risk is that Seanime's API is built for its own web UI, not outside apps, so phase 0 must confirm the streaming step.

| Risk | Impact | Fallback |
| --- | --- | --- |
| Seanime may not hand the Premiumize stream URL to an outside app | No in-app playback | Register the app as Seanime's external player so it receives the URL; match it to the episode the user just tapped |
| Seanime updates change the API | App breaks after a server update | Pin the server version; update deliberately |
| AniSkip has no timestamps for a show | No skip button | Manual +85 s skip button as a fallback |
| Styled fansubs ignore your font | Subtitles look unchanged | Force-override toggle, off per show if it breaks signs |
| Building and installing APKs is new to you | Slow first steps | Claude Code sets up GitHub Actions to build the APK, so you just download and install it |

Open questions:

- [x] Does Seanime store watch positions on the server that the app can reuse for cross-device resume? *Yes, partly: one position per show ("watch history"). See API_NOTES.md §6.*
- [x] How does Seanime's API take the server password (header, cookie or token)? *Header `X-Seanime-Token` = SHA-256 of the password. See API_NOTES.md §1.*
- [ ] Which release preferences should auto-pick use (resolution, groups, sub vs dub)?
