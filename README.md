# wallet

A custom Android app for your self-hosted Seanime server: big banners, an
embedded mpv player and reliable resume. See [PLAN.md](PLAN.md) for the full
plan and [API_NOTES.md](API_NOTES.md) for how the app talks to Seanime.

**Current stage: Phase 0 (test build).** It's an ugly test screen whose only
job is to prove the hard parts work: log in, list your shows, get a
Premiumize stream from Seanime and play it inside the app with mpv.

---

## Getting the app onto your phone

Every time code is pushed to GitHub, GitHub builds the app for you. You never
need to install Android tools.

1. On your phone, open **github.com/xrsn8r/wallet** in the browser and sign in.
2. Tap **Releases** (on the repo's main page, or go to
   `github.com/xrsn8r/wallet/releases`).
3. Open **Latest debug build** and tap **wallet-debug.apk** to download it.
   - Not there yet? Tap the **Actions** tab. A yellow dot means it's still
     building (takes about 5–10 minutes); a green tick means done; a red ✗
     means the build broke — tell Claude.
   - The same file is also attached to each run on the Actions page, under
     **Artifacts** (that one downloads as a .zip you'd have to unzip).
4. Open the downloaded file. Android will warn about installing apps from
   unknown sources: tap **Settings**, allow it for your browser, go back and
   tap **Install**.
5. Updating later: download the new APK and install it over the old one. Your
   saved login is kept.

## Testing Phase 0

1. Open **wallet**.
2. Server address: `https://xrsn8r-anime.duckdns.org` (or whatever address
   you use for Seanime in a browser). Type your Seanime password. Tap
   **Connect**.
   - You should see "Password accepted. Live connection OK." and then your
     AniList shows.
3. Tap a show, then an episode. The screen shows messages from Seanime while
   it finds a release and gets it ready on Premiumize. Then the video should
   start.
4. Tap the video to show or hide the controls. Two test buttons are there:
   - **Save position to Seanime** — checks the server can store where you are.
     Needs *Settings → App → Episodes → Enable watch history* turned on in Seanime.
   - **Mark watched on AniList** — really updates your AniList progress to this
     episode, so only tap it on an episode you've finished.
5. If something fails, take a screenshot of the message (and the orange mpv
   lines at the bottom of the player) and send it to Claude.

**Player-only test:** on the first screen, paste any direct video link under
"Player-only test" and tap **Play in mpv**. This checks the player without
Seanime, which helps narrow down where a problem is.

Before you start: make sure Seanime's debrid settings have Premiumize enabled
and a preferred resolution set. The app asks Seanime to auto-pick a release,
using those settings.

---

## For developers

- Kotlin + Jetpack Compose, single module `app/`.
- libmpv from `io.github.abdallahmehiz:mpv-android-lib` (the same build
  NuvioMobile uses).
- Build locally: `./gradlew assembleDebug` (needs JDK 17+ and Android SDK 37).
- Live API test against a real server:
  `SEANIME_TEST_URL=https://… SEANIME_TEST_PASSWORD=… ./gradlew testDebugUnitTest`
