# JengTube

A personal, ad-free YouTube client for Android, in English and Thai. It's built for one phone and installed by hand from GitHub Releases, never published to a store.

Website: <https://jengtube.songnam.xyz> · [Privacy Policy](https://jengtube.songnam.xyz/privacy.html) · [Terms](https://jengtube.songnam.xyz/terms.html)

## Features

What JengTube does that the free YouTube app doesn't:

**Watching**
- **No ads.** Videos play through [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) and Media3, so nothing from Google's ad system loads.
- **Shorts only where you look for them.** No Shorts menu, and they're kept out of Home, Search and Subscriptions. They're in the Shorts tab of a channel and in playlists that contain them.
- **Whole channels.** Home, Videos, Shorts, Live, Releases (albums), Podcasts, Playlists and Posts, whichever the channel has.
- **Playlists, albums and mixes.** They play in order in a list you can open, shuffle and loop. Mixes go on forever: from "For you", from Up next, or with Start mix on any video.
- **Background play.** Audio keeps going with the screen off or in another app, with controls in the notification, on the lock screen and on headset buttons.
- **Picture-in-picture** for every video.
- **SponsorBlock.** Sponsor segments, self-promotion and "subscribe" reminders are skipped automatically, with a one-tap Undo.
- **Two subtitle languages at once.** Both together at the bottom: normal captions with a second language under them, e.g. English and Thai for learning. When a video has no Thai or English track, YouTube's own translation fills in.
- **Search inside a video.** Type a word to see every moment it's said (from the captions), then tap to jump there.
- **Swipe for brightness and volume** in fullscreen: left side for brightness, right side for volume.

**Your feeds, your rules**
- **Hidden words.** Any video with one of your words in its title disappears from Home, Search, Subscriptions and Up next. Good for spoilers.
- **Block channels everywhere.** A blocked channel is gone from every list and from autoplay, not just from recommendations.
- **Channel groups.** Sort channels into groups like "Thai", "Tech" or "Music", each with its own feed in Subscriptions. No Google account needed: any channel can go in a group.
- **No account needed.** "For you" is built from what you watch, and that history stays on the phone. Signing in with Google is optional (see [SETUP.md](SETUP.md)).

**Yours to keep**
- **Downloads you keep.** Save a video in the quality you choose, or audio only. Audio goes to the phone's **Music/JengTube** folder, so other music apps can play it too.
- **Watch time per channel.** Today, the last 7 days, which channels take your time, and an optional daily-limit reminder.
- **Back up and restore.** Settings, history, searches, blocked and hidden items, channel groups and watch time in one file you can keep or move to a new phone.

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
