# JengTube

A personal, ad-free YouTube client for Android. It's built for one phone and installed by hand, never published.

- No ads. Videos are fetched with [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) and played with Media3/ExoPlayer, so nothing from Google's ad system loads.
- No Shorts. There's no Shorts tab, and Shorts are filtered out of every list: anything flagged as a Short, `/shorts/` links, and videos under 60 seconds.
- Background play: audio keeps going with the screen off, with controls in the notification and on the lock screen.
- Picture-in-picture: press Home while a video plays.
- Player gestures: double-tap left or right to skip 10 s, long-press for 2x speed, swipe down to shrink to the mini player, swipe up for fullscreen.
- Quality, speed and caption choices, and videos resume where you left off.
- Google account (optional, see SETUP.md): subscriptions feed, new-upload notifications (Notifications tab and phone notifications, checked about every 2 hours), like/dislike, subscribe, save to playlists, liked videos and your playlists in Library.
- Updates itself: it checks GitHub Releases on start, and from Settings > Check for updates. Android asks once to allow "Install unknown apps".

- Loop: Settings (gear) > Loop video repeats the current video until you turn it off or open another one.
- Autoplay: when a video ends, the next one from "Up next" plays, like a mix. Previous and next work from the player, the mini player, the notification, the lock screen and headset buttons.
- Open or share any YouTube link to JengTube.
- Web player fallback: if NewPipe can't play a video (an error, HTTP 403, or no start within 8 s), JengTube switches to YouTube's own mobile player inside the app. Ads, Shorts and the header are hidden, and background play, PiP and lock-screen controls still work. Those videos are remembered, so next time they open in the web player straight away. Settings → Clear web-player list resets this.

## Install

1. Open the repo's **Releases** page on your phone.
2. Download the newest `JengTube-x.y.z.apk` and open it. Allow "install unknown apps" for your browser the first time.
3. Every push to `main` builds a new release. New APKs install over the old one, as long as the signing key stays the same (see [SETUP.md](SETUP.md)).

## When videos stop playing

YouTube changes its site often, and that breaks extraction for every NewPipe-based app until the library catches up. Usually the whole fix is a version bump:

1. Check the latest release at <https://github.com/TeamNewPipe/NewPipeExtractor/releases>. Dependabot also opens a PR when there's a new one, so you can just merge it.
2. To do it by hand, edit `gradle/libs.versions.toml` and change:
   ```toml
   newpipeExtractor = "v0.27.1"   # -> the new tag
   ```
   If JitPack fails to build a tag, use the commit hash of that tag instead. You can also use a fix that's merged but not released yet: use the commit hash from NewPipeExtractor's `dev` branch.
3. Commit to `main`. GitHub Actions builds a new APK in a few minutes. Install it from Releases.

If a fix needs app-side changes too, for example to the PoToken code in `extractor/potoken/`, compare with the same files in the [NewPipe app](https://github.com/TeamNewPipe/NewPipe/tree/dev/app/src/main/java/org/schabi/newpipe/util/potoken).

**Error log:** Settings → Error log lists every extraction or playback failure with the full stack trace. Tap an entry to copy it.

## Project layout

```
app/src/main/java/xyz/jeng/jengtube/
├─ JengTubeApp.kt, MainActivity.kt, AppContainer.kt
├─ extractor/          NewPipe downloader + PoToken (BotGuard) generator
├─ data/               YouTube repository, models, Room DB, DataStore settings
├─ player/             PlaybackController (one app-wide ExoPlayer), PlaybackService,
│                      stream selection, Media3 source building, YoutubeHttpDataSource
└─ ui/                 Compose screens: home, search, library, subscriptions, settings, video
```

## Credits and license

The PoToken generator (`extractor/potoken/`, `assets/po_token.html`) and `YoutubeHttpDataSource` are adapted from the [NewPipe](https://github.com/TeamNewPipe/NewPipe) app, which is GPLv3. NewPipeExtractor is also GPLv3. This project is for personal use only.
