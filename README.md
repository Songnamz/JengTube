# JengTube

A personal, ad-free YouTube client for Android, in English and Thai. It's built for one phone and installed by hand from GitHub Releases, never published to a store.

Website: <https://jengtube.songnam.xyz> · [Privacy Policy](https://jengtube.songnam.xyz/privacy.html) · [Terms](https://jengtube.songnam.xyz/terms.html)

## Features

### Watching
- **No ads.** Videos are fetched with [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) and played with Media3/ExoPlayer, so nothing from Google's ad system loads.
- **No Shorts.** There's no Shorts tab, and Shorts are filtered out of every list: anything flagged as a Short, `/shorts/` links, and videos under 60 seconds.
- **Quality, speed and captions** from the player's settings (gear), with a default quality in Settings. Videos resume where you left off.
- **Player gestures:** double-tap left or right to skip 10 s, long-press for 2x speed, swipe down to shrink to the mini player, swipe up for fullscreen.
- **Mini player** that stays at the bottom while you browse, with play/pause, next and close.
- **Background play:** audio keeps going with the screen off or in another app, with controls in the notification, on the lock screen and on headset buttons.
- **Picture-in-picture:** press Home while a video plays (can be turned off in Settings).
- **Screen stays on** while a video plays, and goes back to the phone's normal timeout once it's paused, ends or is closed.
- **Loop:** player settings → Loop video repeats the current video until you turn it off or open another one.
- **Autoplay and Up next:** when a video ends, the next one from "Up next" plays, like a mix. Previous and next work from the player, the mini player, the notification, the lock screen and headset buttons.
- **Queue:** long-press any video, or tap its ⋮ button, and choose **Play next** or **Add to queue**. Queued videos play before the related ones, even with autoplay off. The video screen lists the queue with move up/down, remove and clear.
- **Chapters:** chapter marks on the seek bar, the current chapter's name next to the time, and a row of chapters under the video. Tap one to jump to it.
- **SponsorBlock:** sponsor segments, self-promotion and "subscribe" reminders are skipped automatically, with a one-tap Undo. Other categories (intro, endcards, preview, filler, non-music parts) can be set to skip, or just be marked on the seek bar with a Skip button. Only a 4-character hash prefix of the video ID is sent to SponsorBlock.
- **Comments:** a preview under the video, and a full sheet with more comments and replies.
- **Video page:** readable upload times ("3 days ago"), view counts, an expandable description with clear "...more" / "Show less", like/dislike, subscribe, save to playlist, share, and download.
- **Web player fallback:** if NewPipe can't play a video (an error, HTTP 403, or no start within 8 s), JengTube switches to YouTube's own mobile player inside the app. Ads, Shorts and the header are hidden, and background play, PiP and lock-screen controls still work. Those videos are remembered, so next time they open in the web player straight away. Settings → Clear web-player list resets this.
- **Open or share any YouTube link** to JengTube.

### Finding videos
- **Home tabs:** For you, Music, Gaming, Movies & shows, Podcasts and Live. "For you" is built from what you've watched. Pull down to refresh: it brings new videos and jumps back to the top.
- **Search** with suggestions and search history.
- **Voice search:** tap the mic and speak in Thai or English; it listens for both at once.
- **Search filters:** type (video, channel, playlist), duration, upload date and sort order. Channel and playlist results open their own pages.
- **Channel pages** with the channel's videos, and **public playlists**.

### Your library (You tab)
- **History:** a sideways row of recently watched videos with "Show all". This is JengTube's own history, kept on the phone. (YouTube's real watch history isn't available through any API.)
- **Playlists** and **Liked videos** from your YouTube account.
- **Downloads**, split into **Videos** and **Audio**:
  - Save a video in the quality you choose, or as audio only. A video can keep both a video and an audio download at the same time.
  - Downloads run in the background with a progress notification and play offline.
  - Audio is saved to the phone's **Music/JengTube** folder, so music apps can play it too.

### Google account (optional, see [SETUP.md](SETUP.md))
- **Subscriptions tab:** the newest videos from your channels.
- **New-upload notifications:** a Notifications tab and phone notifications, checked about every 2 hours.
- **Like/dislike, subscribe/unsubscribe, save to playlists** (including creating a new playlist).
- **Several Google accounts:** add more and switch between them from the You tab.

### App
- **English and ไทย:** Settings → Language (System, English or Thai). Dates, view and subscriber counts are in Thai too.
- **Error reports:** new Error log entries and crashes are sent to the developer and filed as issues in this repo (label `error-report`), with repeats grouped together (see [tools/report-worker](tools/report-worker/README.md)). No account details are sent, stream URLs are stripped of IP addresses and signatures, and Settings → Send error reports turns it off.
- **Updates itself:** it checks GitHub Releases on start, and from Settings → Check for updates. Android asks once to allow "Install unknown apps".
- **Settings:** default quality, autoplay, background play, picture-in-picture, SponsorBlock categories, language, clear watch/search history, clear the web-player list, an error log, and sending error reports.
- **Dark theme** throughout.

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
├─ account/            Google sign-in (several accounts) and YouTube Data API v3 calls
├─ data/               YouTube repository, search filters, models, Room DB, DataStore settings, formatting
├─ download/           Downloads: chunked fetch, MediaMuxer merge, foreground DownloadService
├─ extractor/          NewPipe downloader + PoToken (BotGuard) generator
├─ i18n/               English/Thai strings (tr())
├─ notifications/      New-upload checker (WorkManager)
├─ report/            Error reports (Error log entries and crashes) sent to the report Worker
├─ player/             PlaybackController (one app-wide player, queue, SponsorBlock skipping),
│                      PlaybackService, stream selection, web player, YoutubeHttpDataSource
├─ sponsor/            SponsorBlock client
├─ update/             In-app updates from GitHub Releases
└─ ui/                 Compose screens: home, search, subscriptions, notifications, library (You),
                       channel, video (player, comments, chapters, downloads), settings
```

The website (home page, privacy policy, terms) used for Google sign-in verification is hosted at jengtube.songnam.xyz and isn't part of this repo.

## Credits and license

The PoToken generator (`extractor/potoken/`, `assets/po_token.html`) and `YoutubeHttpDataSource` are adapted from the [NewPipe](https://github.com/TeamNewPipe/NewPipe) app, which is GPLv3. NewPipeExtractor is also GPLv3. This project is for personal use only.
