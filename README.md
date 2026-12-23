# Sidestream

Watch live streams and replays from BitChute, Kick, Odysee, Rumble, Twitch, Vaughn Live and YouTube on Android TV, Google TV or Fire TV. Resume where you left off or watch up to four streams at once.

Sidestream was called Rewind until December 2026. It's the same app, so updating from Rewind keeps your follows, history, settings and sign-ins.

![Multi-view: live streams from Twitch, YouTube, Kick and Rumble side by side](docs/screenshots/multiview-services.jpg)

| | |
|---|---|
| ![Home: Live now, then the Relax group with its buttons](docs/screenshots/home.jpg) | ![Options over four streams, in sections: Streams (change, full screen, remove), then This stream](docs/screenshots/multiview-options.jpg) |
| Home shows Live now and your follow groups, with Multi-view on each | The multi-view options (`Hold OK` or `Menu`) are grouped into Streams, This stream and All streams |
| ![Multi-view grid: four live streams at once, with their names, services and which one is heard](docs/screenshots/multiview.jpg) | ![Multi-view focus layout: one large stream with three beside it](docs/screenshots/multiview-focus.jpg) |
| Up to four streams at once in multi-view, where `◀ ▲ ▼ ▶` choose the one you hear | The Focus layout has one large stream with the rest beside it |
| ![Adding a stream right over a full-screen live stream: followed live channels first, search and service filters](docs/screenshots/add-stream.jpg) | ![Live stream options: add stream, change stream, chat, quality, watch from the start and groups](docs/screenshots/live-options.jpg) |
| Add stream lists the live channels you follow first, and can search for any streamer | The options on a live stream: add or change a stream, adjust chat and quality, manage groups, watch from the start |
| ![Search with the service dropdown open above live nature, music and space streams](docs/screenshots/search.jpg) | ![A channel page: the live stream, the Follow, Groups and Hide buttons, and past streams](docs/screenshots/channel.jpg) |
| Search can be narrowed to one service or to the channels you follow | A channel's page has its live stream, Follow and Groups, and its past streams |
| ![Live streams settings with 'When a live stream ends' selected](docs/screenshots/live-streams.jpg) | ![The phone & computer page: type or send links, Watch later and a remote D-pad, with the TV's settings sections in the menu](docs/screenshots/web.jpg) |
| In Settings you choose what happens when a live stream ends | The companion page sends links to the TV and has Watch later, a remote and the sleep timer |
| ![Chat settings: chat stats, their history and which stats to show](docs/screenshots/settings.jpg) | ![Your stats: watch time, sessions, streaks and the last two weeks by service](docs/screenshots/stats.jpg) |
| Settings, with sections on the left and choices on the right | Stats, with watch time, streaks, the last two weeks, data used and services |

## Features

### Live streams
- You can go back in a live stream, or start it from the beginning, on Kick, Rumble, Twitch and YouTube, then catch up at up to 2×. Seeking all the way forward goes straight back to live.
- When you pick a live stream, you choose between watching live and watching from the start.
- The bar over the stream shows how long it has been live.
- CH+ and CH− move between the live channels you follow.
- A pop-up tells you when a channel you follow goes live.
- Offline channels with a planned stream show when it starts.
- When a stream ends, Sidestream follows the raid, jumps to another live channel or stays put, whichever you chose.
- Quality, captions and audio only can be changed while you watch.
- Even volume plays loud and quiet streams at about the same level.
- The Twitch player has no ad banners or links a remote can't reach.

### Past streams
- Continue watching picks up where you left off.
- The bar counts down the time left as you watch.
- Watch later is a queue you add to from the TV or your phone.
- Seek previews show where you're jumping to, and bookmarks save moments.
- Chat replays in sync with the video on Kick, Twitch and YouTube.
- The seek bar marks busy chat moments, clips, most-replayed parts and muted parts.
- Twitch past streams play and seek straight past what was muted for copyright.
- Playback speed goes from 1× to 2×, and a sleep timer stops playback when you choose.

### Multi-view
- Up to four streams play at once, live or past, from any service.
- Grid makes them all the same size. Focus makes one large with the rest beside it. Each choice shows a small picture of its layout.
- Each stream's quality fits its tile and steps down if it stutters, so four stay smooth.
- The sound, chat and controls follow the stream you select.
- Chat is one per stream, or all merged.
- Line-ups save combinations of streams, and CH+ / CH− switches between them.

### Finding things
- Home has rows for Live now, Continue watching, your groups, Watch later, the Guide, past streams, Following, Recently watched and line-ups. You choose which to show and in what order.
- Search finds channels on all seven services, and live streams by category or language.
- Groups sort the channels you follow into your own lists, in any order. From a group you can pick a random stream or watch several together.
- The Guide shows planned streams day by day (Kick, Odysee, Rumble, Twitch and YouTube), with reminders and who's running late. It is also a row on Home, and can show live streamers too.
- Filters show one service at a time.
- Hold OK on a tile to hide a channel.

### Chat
- Chat sits beside or over the video, at a side or in a corner, on black or transparent. Each choice shows a small picture of where chat goes.
- Badges and emotes show, including 7TV, BetterTTV and FrankerFaceZ.
- Replies show the whole message they answer (Kick, Twitch and YouTube), and mentions of the streamer stand out.
- Twitch /me messages are in italics.
- Subs, gifts, raids, Bits, Kicks, Super Chats, rants and tips show in chat.
- YouTube and Rumble chat have profile pictures.
- Filters hide bots, commands, emote-only lines, support or chatters you name.
- To chat from your phone, scan the QR code on the TV.

### Chat stats
- A live panel shows chatters, message rate, top chatter, top emote and moderator actions. You pick what it shows.
- Support is added up too: what viewers gave, and about what the streamer gets after the service's cut.
- History keeps your last 5 to 50 streams, and you can download them as JSON.

### With a remote
- Key hints on screen say what each button does.
- Hold OK opens the options, on a tile or while you watch.
- A paused live stream carries on from where you paused.
- Who's live is checked only while you look, with a count of how far the check has got. Frozen streams are retried.
- Low memory mode is lighter on older TVs and sticks.
- Stream health and Device status show quality, buffer, dropped frames, memory, CPU and network in a corner.

### Everything else
- Stats cover watch time, streaks, top channels and data used, and stay on the TV.
- The menus come in 13 languages.
- The companion page gives you a remote, links, settings, backups and follow imports from your phone or computer. Open **Phone & computer** in the side menu and scan the QR code, or visit `http://<tv-ip>:13390/sidestream`.
- Following lists everyone you follow, with who's live now and when each channel was last live. You can open a channel or unfollow it from there. Pills filter the list by service and by who's live now, has never streamed live, hasn't streamed in 30 days to a year, or is possibly banned or deleted, and sort it by name, last live or how much you watch. The phone & computer page has the same choices.
- Streamers only makes adding and importing skip YouTube, Rumble and Odysee channels that have never streamed live, or any channel that hasn't streamed in the time you pick, so checking who's live stays quick. The summary counts what was imported and left out, and the phone page names them too.
- Find inactive channels, in Following, lists the channels that haven't streamed for a while (30 days to a year) so you can unfollow them. Posted videos can count as activity too.
- History & storage shows what's saved and clears it.
- Sync with another TV copies your setup over your home network.
- The companion page has diagnostics: playback times and crash reports.

## Installing

[Download the latest APK](https://github.com/hcallen/Sidestream/releases/latest/download/Sidestream.apk) or enter **7931727** in Downloader ([short link](https://aftv.news/7931727)). Update later in **Settings ▶︎ About & updates**.

### A. Downloader app (easiest)

**Google TV / Android TV**
1. Settings ▶︎ System ▶︎ About ▶︎ click **Android TV OS build** 7 times to turn on Developer options.
2. Install **Downloader** (by AFTVnews) from the Play Store.
3. Settings ▶︎ Apps ▶︎ Security & restrictions ▶︎ **Unknown sources** ▶︎ allow **Downloader**.
4. Open Downloader, enter **7931727** and choose **Install**.

**Amazon Fire TV / Fire Stick**
1. Install **Downloader** (by AFTVnews) from the Amazon Appstore.
2. Settings ▶︎ My Fire TV ▶︎ **Developer options** ▶︎ **Install unknown apps** ▶︎ turn on **Downloader**. If Developer options is missing: Settings ▶︎ My Fire TV ▶︎ **About** ▶︎ click your device's name 7 times.
3. Open Downloader, enter **7931727** and choose **Install**.

### B. From a computer with ADB

The computer and TV connect over your home network; no cable is needed.

**Network ADB (Fire TV and most Google TVs):**
1. On the TV, turn on ADB (enable Developer options first using the steps above):
   - Fire TV: Settings ▶︎ My Fire TV ▶︎ Developer options ▶︎ **ADB debugging**.
   - Google TV / Android TV: Settings ▶︎ System ▶︎ Developer options ▶︎ **USB debugging**. Despite its name, this also turns on ADB over the home network on TVs.
2. Find the TV's IP address: Settings ▶︎ Network & Internet (Google TV) or Settings ▶︎ My Fire TV ▶︎ About ▶︎ Network (Fire TV).
3. On the computer, run `adb connect <tv-ip>:5555`, then accept the **Allow USB debugging?** prompt on the TV (it uses that name for network connections too).
4. Run `adb install -r Sidestream.apk`.

**Wireless debugging (Android TV 11 or later on Wi-Fi, if `adb connect <tv-ip>:5555` is refused):**
1. On the TV: Developer options ▶︎ **Wireless debugging** ▶︎ turn it on, then **Pair device with pairing code**.
2. Run `adb pair <tv-ip>:<pair-port>` and enter the code, then run `adb connect <tv-ip>:<port>` using the port shown on the Wireless debugging screen.
3. Run `adb install -r Sidestream.apk`.

### C. From a phone

Send `Sidestream.apk` with **Send Files to TV** (installed on both the phone and the TV), then open it on the TV.

### Updates

- On the TV, open Settings ▶︎ About & updates ▶︎ **Check for updates**, then choose **Install now**. The first time, allow Sidestream to install apps when the TV asks.
- Once a day, when it opens, Sidestream looks for a new version and offers to install it. Turn this off in **About & updates**.
- On TVs that need it, allow Sidestream in **About & updates ▶︎ Open again after updates** so it comes back by itself after it updates.
- From a phone or computer, use **About & updates ▶︎ Check on the TV** on the companion page.
- Your follows, watch positions, settings and keys stay.

## Twitch setup

Use a free **Client ID** for Twitch. The other six services work without setup.

**Get a Client ID on a computer**

1. Your Twitch account needs a verified email address and [two-factor authentication](https://www.twitch.tv/settings/security) turned on.
2. Sign in at [dev.twitch.tv/console](https://dev.twitch.tv/console). If you've only just turned on two-factor authentication, refresh the page.
3. Choose **Applications ▶︎ Register Your Application** and fill in:
   - **Name**: anything no one else has used, such as `<your-username>-sidestream`
   - **OAuth Redirect URLs**: `http://localhost`, then **Add**
   - **Category**: Application Integration
   - **Client Type**: Public
4. Tick **I'm not a robot** and choose **Create**.
5. Choose **Manage** next to your app and copy the **Client ID**.

**Add it to Sidestream**

1. On a computer (easiest for pasting) or a phone, open Sidestream's companion page. Its address is under the QR code in **Phone & computer** on the TV; you can also scan the QR code with a phone.
2. Go to **Twitch**, paste the Client ID and choose **Save**.

The companion page is only available while Sidestream is open on the TV.

**Sign in**

1. Choose **Sign in with Twitch** on the same page, or **Settings ▶︎ Twitch ▶︎ Sign in to Twitch** on the TV. You get a short code.
2. Open [twitch.tv/activate](https://www.twitch.tv/activate) with the page's button or the TV's QR code, check the code and choose **Authorize**.

Sidestream renews your sign-in automatically. Use the same Client ID on all your TVs, and sign in on each one. Manage it in **Settings ▶︎ Twitch**.

For Turbo or subscription benefits, also choose **Sign in to Twitch player**.

## Building

```sh
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

For a private build, set `TWITCH_CLIENT_ID` in `~/.config/rewind/keys.properties`. The APK includes this value.

Your build is signed with your own key, which Gradle creates at `~/.android/debug.keystore`. Keep that file and build on the same computer so each new build installs over the last. Android only updates an app with an APK signed by the same key, so:

- Install your build on a TV that doesn't have the downloaded release, or uninstall the release first (back up on the companion page to keep your follows and settings).
- Update your build by building again, and turn off automatic checks in **Settings ▶︎ About & updates**.

To sign with a key kept elsewhere, point `REWIND_KEYSTORE` at the keystore file and set `REWIND_KEYSTORE_PASSWORD` (plus `REWIND_KEY_ALIAS` and `REWIND_KEY_PASSWORD` if they differ). On GitHub, the **Build signed Sidestream APK** workflow does this from the repository secrets `REWIND_KEYSTORE_BASE64` (the keystore in base64) and `REWIND_KEYSTORE_PASSWORD`.

## Privacy

Sidestream stores follows, history, stats, settings and keys on your TV. The companion page runs on your home network. Sidestream adds no ads, analytics or telemetry.

Sidestream connects directly to streaming services, emote providers (7TV, BetterTTV and FrankerFaceZ) and GitHub for updates. Streaming services see your IP address and viewing activity. They may also show ads.

## Credits

- Streams, chat and channel pictures: [BitChute](https://www.bitchute.com), [Kick](https://kick.com), [Odysee](https://odysee.com), [Rumble](https://rumble.com), [Twitch](https://www.twitch.tv), [Vaughn Live](https://vaughn.live) and [YouTube](https://www.youtube.com)
- Extra chat emotes: [7TV](https://7tv.app), [BetterTTV](https://betterttv.com) and [FrankerFaceZ](https://www.frankerfacez.com)
- Icons: Google's [Material icons](https://github.com/google/material-design-icons) (Apache 2.0)
- Playback: [AndroidX Media3 / ExoPlayer](https://developer.android.com/media/media3) (Apache 2.0)
- QR codes: Project Nayuki's [QR Code generator](https://www.nayuki.io/page/qr-code-generator-library) (MIT)
- Also inside the app, most of it brought along by Media3: other [AndroidX](https://developer.android.com/jetpack/androidx) libraries, [Guava](https://github.com/google/guava), the [Kotlin standard library](https://kotlinlang.org) and coroutines, and [JSpecify](https://jspecify.dev) (all Apache 2.0)

## License

[PolyForm Noncommercial License 1.0.0](LICENSE.md). Streams, channel names and images belong to their respective owners (see **Credits**).
