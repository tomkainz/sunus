# Sunus

**Sonos Bridge** for Android, successor to [tomkainz/sonos-bridge](https://github.com/tomkainz/sonos-bridge)

An Android app that plays your phone's audio live on a Sonos speaker. The phone acts like a Bluetooth source, except the audio goes over Wi-Fi and no extra computer is involved.

The first Sonos Bridge needed a Linux machine as the Bluetooth receiver. Here the phone does that job itself.

Current release: version 2.1, beta: fixes and a calmer look for 2.0, see [New in 2.1](#new-in-21). On top of streaming the phone's audio it now has an equalizer and room tuning, a player for the music stored on the phone, several speakers at once, Sonos controls, announcements and a new interface: see [New in 2.0](#new-in-20). Most of this was built and tried in the Android emulator against simulated speakers and only partly on real ones: see [What has been tested](#what-has-been-tested). The connections to UPnP, Google Cast and AirPlay speakers (such as HomePod) are still alpha: they may not work on every speaker yet.

## New in 2.1

**Fixed**

- With a VPN or mobile data next to the Wi-Fi, the app could look for the speaker in the wrong network. It now always takes the network the speaker is on.
- The stream ended without a word when the speaker was switched to something else. The app now says so and names what plays.
- "All apps" could stream silence or warn about the volume for no reason. Only the volume of the capture counts now, and the app raises it when it stands at 0.
- Without Wi-Fi the app says so, and searches by itself once it is back.
- The hint about a missing permission no longer appears before you have answered Android's question.
- "Wireless debugging" could not be opened on some phones.

**Look**

- Switches, buttons and cards look the same on every page, on a darker, calmer background.
- When nothing plays, the start page shows a picture of your speaker.
- The settings, the speakers page and the pairing steps are sorted anew.

2.1 installs as an update over 2.0 Beta.

## New in 2.0

**Sound**

- **Equalizer** inside the stream: ten bands and presets. It works with any speaker, on everything the phone streams, and can be remembered for each app that plays.
- **Room tuning:** the speaker plays short pings, the phone listens to them close to the speaker and then at your seat, and the app evens out what the room and the placement do to the sound. You choose the tone to aim for (Neutral, Warm, Bright) and can keep up to six places to listen from per speaker.
- The Sonos's own sound settings are on the same page.

**Music**

- **A player for the music stored on the phone.** It needs neither pairing nor screen sharing. Titles follow each other without a gap or with a crossfade, and can be brought to the same loudness.
- **Lyrics in time with the music**, from [lrclib.net](https://lrclib.net). Off by default, because the title and artist of what plays are sent to that site.
- **A large now-playing view** with cover, lyrics and what comes next. Swiping on the cover or title skips to the next or previous title.
- **Party:** guests wish for titles from their own phones, through a page the phone serves in the local network.

**Speakers**

- **Several speakers at once,** each with its own volume slider and delay. "Same volume" brings all of them to the main speaker's level, "Pause all" stops every Sonos room.
- **Sonos controls:** rooms and groups, sleep timer, alarms, favourites.
- **Scenes** keep which speakers play at which volume and bring that back with a tap.
- **Announcements:** hold and speak, or type a text that the phone reads out. Music gets quieter for it and carries on afterwards.
- **A buffer at the speaker** against dropouts: none, 1 s (default) or 2.5 s.

**Using it**

- **New interface** in three looks: Glass, Black & white, and Retro with a click wheel; each in light and dark.
- **One round button:** a tap starts and stops the stream, holding it opens the menu.
- **A home page you arrange yourself:** show, hide and reorder its sections.
- The phone's volume keys set the speaker while the stream runs. There is a quick settings tile, a home screen widget, and app shortcuts that open an app and start the stream.
- **System check:** shows what causes dropouts (battery optimization, a slow Wi-Fi band, missing permissions, a speaker in another network) and how to fix it.
- **Off after silence:** the stream of the phone's audio can end by itself when nothing has played for a while.
- **Only one app** (Standard mode): only the chosen app is heard on the speakers.
- Before Android asks whether Sunus may share the screen, a page explains what that question is about: only the audio is taken.
- Android TV and Google TV: the app can be used with the remote.

2.0 installs as an update over 1.6 Beta. The selected speaker and the mode stay, and the pairing is stored the same way as before.

## Built with AI

I built this app with the help of AI. Plenty of people are skeptical about that, and I understand why. It works anyway.

## How it works

The app captures the audio and serves it at `http://<phone>:8090/live.wav` as an endless WAV stream (PCM, 16 bit, 48 kHz, uncompressed). Via UPnP on port 1400 the Sonos is given this address and pulls the stream. Only Sonos speakers on the network may fetch the stream; other devices get an error. Every few seconds the app checks whether the speaker is still on the stream and reconnects it after a dropout. Choosing a different source in the Sonos app ends the stream as well.

The app finds speakers via SSDP. If the router filters multicast, it scans the local subnet on port 1400. As a last resort the IP can be entered by hand.

## Capture modes

### All apps

Captures all media audio, including apps that block normal recording. The phone itself stays silent.

A small helper (`shell/SubmixRecorder`) runs with shell privileges and reads the `REMOTE_SUBMIX` source. The app starts it over an ADB connection to itself, so you need neither root nor a PC. scrcpy works on the same principle with `--audio-source=output`.

One-time setup:

1. In the app, tap **Start pairing**. The **Wireless debugging** page opens.
2. Turn it on and tap **Pair device with pairing code**.
3. Leave the dialog open, pull down the notification shade and enter the 6-digit code in the **Pair Sunus** notification.

The app finds the port itself via mDNS and, if that fails, by scanning the phone's own ports. If neither works, the notification asks for the code and the port shown in the dialog together, for example `123456 37123`. You enter the code in the notification because Android closes the pairing dialog as soon as you leave Settings. There is no public intent for the Wireless debugging page; the app takes the same route as a long press on the Quick Settings tile. Where that isn't available, Developer options open instead.

During pairing the app uses the shell once to grant itself `WRITE_SECURE_SETTINGS` and the `PROJECT_MEDIA` app op. That lets it turn Wireless debugging back on after a reboot or a Wi-Fi change, as Shizuku has done since version 13.6. It also sets `adb_allowed_connection_time` to 0, so the pairing does not expire after a week without use. That setting applies to every ADB authorization on the phone, including computers; "Revoke USB debugging authorizations" in Developer options still removes them all. Requirements: Developer options stay enabled, and the Wi-Fi network was confirmed once with "Always allow on this network". The app remembers the ADB port. With a known port the connection is up in a fraction of a second; otherwise it searches via mDNS and, in parallel, probes the local ports for the ADB service. This mode requires Android 12.

### Standard

This mode needs no setup. It uses the official `AudioPlaybackCapture` API, and Android asks for consent on every start. Once "All apps" has been set up, that prompt no longer appears. Apps may opt out of this capture; Netflix and Audible do, for example. The phone keeps playing the audio as well. If you don't want that, turn down the phone's media volume; users report that this does not affect the stream to the Sonos.

## Sound

The **Sound** page has three parts.

**Equalizer:** ten bands from 31 Hz to 16 kHz and presets. It is applied to the stream inside the phone, so it works with every kind of speaker, but only on what the phone streams. With **Remember for each app** the equalizer keeps a setting of its own for every app that plays, and for the app's own player; this needs "Show title and cover" (see below), so that Sunus knows which app is playing.

**Room tuning:** the stream has to be running. Hold the phone a hand's length in front of the speaker and tap Measure, then go to where you listen and move the phone around slowly. The app compares the two and sets filters that even out what the room adds. **Tone to aim for** bends the result towards a little more bass and softer treble (Warm) or the opposite (Bright); a change takes hold at once, without measuring again. **Place to listen from** keeps separate measurements, for the sofa and the desk for example. The correction is applied to the stream, like the equalizer.

**Sonos sound:** adjusts the selected speaker like the Sonos app does: bass and treble from −10 to +10 and Loudness. Home theater speakers such as the Arc, Beam or Ray also get Night Sound and Speech Enhancement; on other speakers these stay hidden. These settings live on the speaker, so they also apply to everything else it plays.

## Music from the phone

The **Music** page plays the audio files stored on the phone, by title or by album. The player feeds the same stream as the live capture, so it works with every speaker the app supports, and it needs neither pairing nor Android's screen-sharing prompt.

In Settings under **Music from the phone:**

- **From title to title:** without a gap, or with the end of one title laid over the beginning of the next for 3, 6 or 10 seconds (never more than a quarter of a title).
- **Same loudness:** each title is listened to once in the background and then played at about the same level as the others. A title that is played for the very first time, as the first one, starts unmeasured and is eased to its level within a few seconds.
- **Lyrics:** loaded from lrclib.net for the title that plays and shown in the large view, in time with the music where the site has timed lyrics. To load them, lrclib.net is sent the title, artist, album and length; nothing else leaves the phone. Off by default.

Tapping the cover or title of the now-playing card opens the large view. In the Retro look there is no large view and there are no lyrics.

## Now playing

In Settings, **Show title and cover** adds a card with the title, artist and cover of whichever app is playing, with play/pause, next and previous. It uses Android's media sessions, so it works with any music app that has one. Android calls the permission notification access; Sunus uses only the media controls and does not read your notifications. If "All apps" is set up, the app turns it on through its ADB shell. Otherwise Android's settings open, and for an APK installed by hand you may first have to choose App info > ⋮ > Allow restricted settings.

## Automation

In Settings, **Control by other apps** lets Tasker, Home Assistant and others control Sunus. It is off by default, because while it is on, any app on the phone can start the stream.

| Action | Extra | What it does |
|---|---|---|
| `de.tomkainz.sonoslive.action.START` | optional `speaker` | Starts the stream |
| `de.tomkainz.sonoslive.action.STOP` | | Stops the stream |
| `de.tomkainz.sonoslive.action.SELECT_SPEAKER` | `speaker` | Selects a speaker |

`speaker` is a room name or an IP address on the local network. Send the action as an activity intent, for example:

```
adb shell am start -n de.tomkainz.sonoslive/.AutomationActivity -a de.tomkainz.sonoslive.action.START --es speaker "Living Room"
```

Android restricts background apps from starting activities, so the sending app may need a permission for that, such as "Display over other apps". In Standard mode, or before "All apps" is set up, START opens Sunus, because Android may ask for consent or the setup has to be done there.

## Requirements

- Android 10 or newer
- Phone and Sonos on the same Wi-Fi
- UPnP enabled in the Sonos app under Account > Privacy & Security > Connection Security (default)
- From Android 17: the local network permission

Versions up to 1.6 Beta were tested with Android 17 and a Sonos Play:1 running S2 software. For 2.0 and 2.1 see below.

## What has been tested

Version 2.1 was tested in the Android emulator against a simulated Play:1: the fixes above, the new look and the update from 2.0 Beta. It has not run on a real phone or a real speaker yet, and the fixes for a VPN or mobile data and for opening "Wireless debugging" could not be reproduced there.

Version 2.0 is a beta, and a large one. To be clear about what stands on what:

- **On a real phone with a real Sonos Play:1:** live streaming with earlier 2.0 builds. For the final build and for most of the new features there is no test on a real phone on record yet.
- **On the real Play:1, from the emulator:** the player with crossfades and a typed announcement over the music, with the final code. The speaker played for 68 seconds without a stall, going by its play clock. It was muted for the test, so this says nothing about how it sounds.
- **In the Android emulator against simulated speakers:** everything else, including the live capture, several speakers at once, the Sonos controls, scenes, the party page, room tuning (against a simulated room), the system check, "Only one app" and the three looks. The update from 1.6 Beta was tried there too. The Android TV version was last tried in the Google TV emulator with an earlier 2.0 build.
- **Not confirmed on real hardware yet:** room tuning with a real microphone in a real room, several real speakers at once, home theater speakers, "Only one app" with real music apps, and UPnP, Google Cast and AirPlay speakers beyond what 1.6 Beta did.

If something does not work on your phone or speaker, please open an issue; the log in Settings helps a lot.

## Compatibility

| Speaker | Android | Status |
|---|---|---|
| Play:1 (S2) | 17 | Works, used by the author |
| Arc Ultra, One SL | 16 | The stream did not start on 1.0 Beta ([#1](https://github.com/tomkainz/sunus/issues/1)). 1.5 Beta has a fix that no user has confirmed yet |

[BitChord](https://github.com/kushagrasinghx/BitChord) 1.9 was captured in both modes in the emulator, with its sound showing up in the stream and stopping when paused. Now playing also shows and controls it. This has not been tried on a real speaker.

Tried it on another speaker or phone? Please open an issue, whether it worked or not.

## Latency

The stream is lossless but reaches the speaker an estimated one to three seconds late, most of it probably buffered by the Sonos itself. That is fine for music. With video, picture and sound drift apart. The **Buffer at the speaker** in Settings (1 s by default) bridges short stalls in the Wi-Fi and adds its length to the delay; set it to None for the shortest delay.

## Error codes

If a start fails, the app shows a code such as `SL-A1` and writes an error report with the device, Android version and the helper's log lines. You can share the report straight from the message or in Settings under **Log**, or save it to Downloads.

## Installation

Download the APK from the [Releases page](https://github.com/tomkainz/sunus/releases).

## Building

You need JDK 21 and the Android SDK with platform 37. Set the SDK path via `ANDROID_HOME` or as `sdk.dir` in `local.properties`.

```
gradlew.bat assembleRelease
```

On Linux and macOS, use `./gradlew` instead of `gradlew.bat`. `testDebugUnitTest` runs the unit tests.

Release builds are signed with `keystore/sonoslive.jks`, whose password is read from `sunus.keystore.password` in `local.properties`. Neither is in the repository; without them, `gradlew.bat assembleDebug` produces an installable debug APK.

AGP 9.3.1, Kotlin Compose plugin 2.4.10, compileSdk 37, minSdk 29.

## Structure

- `Sonos.kt`, `SonosHome.kt`, `SonosCenter.kt`: discovery, UPnP control, rooms and groups, alarms, sleep timer
- `Upnp.kt`, `Cast.kt`, `airplay/`: the other kinds of speakers
- `LiveStreamServer.kt`: WAV stream for any number of clients
- `CaptureEngine.kt`: capture in both modes
- `LiveService.kt`: foreground service and connection watchdog
- `Player.kt`, `PlayerDeck.kt`: the player for music on the phone, gapless and crossfade
- `sound/`: equalizer, room measurement and correction, loudness
- `Announcement.kt`, `Speech.kt`: announcements, spoken or typed
- `Jukebox.kt`, `JukeboxServer.kt`: the party page for guests
- `Lyrics.kt`: lyrics from lrclib.net
- `SystemCheck.kt`: what stands in the way of a stream without dropouts
- `adb/`: pairing and starting the helper
- `Diagnose.kt`: error codes and error report
- `shell/`: the helper that runs as a shell process
- `Ui*.kt`, `Glass.kt`, `Theme.kt`, `MainActivity.kt`: interface, the three looks, permissions

## Open questions

- Does "All apps" keep running with the screen locked?
- Can Spotify be captured in Standard mode?
- In the emulator, Standard mode stays at full level with the phone's media volume at zero, while All apps follows the media volume and goes silent at zero. The app warns about a low volume when All apps starts. Is it the same on real phones?
- The latency is estimated, not measured.
- Night Sound and Speech Enhancement have only been tried against a simulated speaker, not a real soundbar.
- How well does room tuning work with a phone's microphone in a real room? So far it has only met a simulated one.
- Does "Only one app" work with every music app? It was tried with a test tone only.
- Android 17 ignores volume changes from apps in the background in some cases. In the emulator the phone's volume came back after the stream ended in the background; on real phones this is unconfirmed.

## License

Sunus is released under the [MIT License](LICENSE).

Three source files are adapted from Apache-2.0 projects and stay under the Apache License 2.0, as noted in their headers: `shell/ShellRuntime.java` and `shell/ShellContext.java` (from scrcpy) and `adb/AdbKeyManager.java` (from the libadb-android example).

## Third-party code

| Component | Used for | License |
|---|---|---|
| [libadb-android](https://github.com/MuntashirAkon/libadb-android) 3.1.1 | ADB connection and pairing | GPL-3.0-or-later or Apache-2.0, used under Apache-2.0; parts BSD-3-Clause and MIT |
| [spake2-java](https://github.com/MuntashirAkon/spake2-java) 2.2.1 (via libadb-android) | pairing code exchange | LGPL-3.0; native part also ISC, MIT, LGPL-2.1, Apache-2.0 |
| [sun-security-android](https://github.com/MuntashirAkon/sun-security-android) 1.1 | ADB certificate | GPL-2.0 with Classpath exception |
| [Bouncy Castle](https://www.bouncycastle.org) 1.81 (via libadb-android) | cryptography | MIT |
| [AndroidHiddenApiBypass](https://github.com/LSPosed/AndroidHiddenApiBypass) 6.2 | access to the system TLS stack | Apache-2.0 |
| [scrcpy](https://github.com/Genymobile/scrcpy) | template for the shell helper | Apache-2.0 |
| AndroidX, Jetpack Compose, Kotlin, kotlinx.coroutines | app framework | Apache-2.0 |
| [Inter](https://rsms.me/inter/) 4.1 and [Jersey 10](https://github.com/scfried/soft-type-jersey) | typefaces | SIL Open Font License 1.1 |
| [Phosphor Icons](https://phosphoricons.com) 2.1.1 | icons, as outlines in `Symbols.kt` | MIT |

All libraries are used unmodified; the two typefaces are cut down to the weights and scripts the app uses. Lyrics come from the [LRCLIB](https://lrclib.net) service at run time; none of its code is in the app. The Classpath exception keeps GPL-2.0 from extending to Sunus. To swap the LGPL library for a modified version, build Sunus from source. The source code of sun-security-android and spake2 is in [`third_party`](third_party).

Copyright notices and the full license texts are in [`app/src/main/assets/licenses`](app/src/main/assets/licenses) and in the app in Settings under **Open-source licenses**.
