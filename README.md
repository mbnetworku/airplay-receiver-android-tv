# AirPlay Receiver for Android TV

**Turn your Android TV or TV box into an AirPlay receiver. No ads, no account, no subscription.**

Show your iPhone, iPad or Mac screen on the TV, or send a video from Safari or the Photos app to play full screen on the TV, just like an Apple TV.

## Download

**Latest version: 0.4.7.** [Download the Android TV APK](https://raw.githubusercontent.com/mbnetworku/airplay-receiver-android-tv/main/releases/AirPlay-Receiver-0.4.7.apk) or browse the [GitHub Releases](https://github.com/mbnetworku/airplay-receiver-android-tv/releases).

<p align="center">
  <img src="docs/home.png" width="48%" alt="Home screen">
  <img src="docs/settings-light.png" width="48%" alt="Settings, light look">
</p>

> **Status: early version (0.4).** The AirPlay conversation, password, approval, video player and settings were tested on a real Android TV box using test scripts. It has **not yet been tested with a real iPhone or Mac**. If you try it, please open an issue and tell me what worked and what did not. See [Status and limits](#status-and-limits).

---

## What it can do

| Feature | What it means for you |
|---|---|
| **Screen mirroring** | Your iPhone / iPad / Mac screen and sound appear on the TV. |
| **Video casting** | Tap the AirPlay button on a video in Safari or the Photos app. The TV plays it in its own full-screen player, and your phone becomes the remote. |
| **Rename the TV** | Choose the name your devices show in the AirPlay list (for example "Living Room TV"). |
| **Password** | Optional. Devices must type your password before they can connect. |
| **Ask before connecting** | The TV shows **Allow / Always allow / Deny** when a new device connects. Devices you choose "Always allow" are remembered. |
| **Theme matching** | The home screen and Settings follow the Light or Dark appearance selected in Apple TV Home. |
| **Made for a remote control** | Big buttons, everything works with the arrow keys and OK. |

It is free, open source, has no ads and sends no data anywhere. The only internet use is the video you choose to cast.

## What you need

- An Android TV or Android TV box (Android 5.0 or newer). Built and tested on a 32-bit ARM box with Android 12.
- Your iPhone, iPad or Mac on the **same Wi-Fi or network** as the TV.

## Install

1. Download the [latest 0.4.7 APK](https://raw.githubusercontent.com/mbnetworku/airplay-receiver-android-tv/main/releases/AirPlay-Receiver-0.4.7.apk), or browse the **Releases** page or [build it yourself](#build-it-yourself).
2. Copy it to the TV (USB stick, or a file manager app) and open it to install.
   - *Some operator boxes delete apps installed from outside the Play Store within seconds. If that happens, install the APK through a file manager app on the TV (open the file in the file manager rather than installing it with a computer cable).*
3. Open **AirPlay Receiver** from your apps. Leave it open while you cast.

## How to use it

### Mirror your screen

1. On the TV: open **AirPlay Receiver**. You will see the TV name and three short steps.
2. On your iPhone or iPad: open **Control Center** and tap **Screen Mirroring**. On a Mac: click the **Control Center** icon, then **Screen Mirroring**.
3. Choose your TV name (the default is **AirPlay TV**).
4. If "Ask before connecting" is on, press **Allow** on the TV with your remote.

To stop, press **Stop Mirroring** on the phone, or press **Back** on the TV remote.

### Play a video from Safari or Photos

1. Start a video in **Safari** or in the **Photos** app.
2. Tap the **AirPlay** icon on the video and choose your TV.
3. Press **Allow** on the TV if it asks.

The TV opens its own full-screen player. Control it from the phone, or with the TV remote:

| Remote button | What it does |
|---|---|
| **OK** | Pause / play |
| **Left / Right** | Back / forward 10 seconds |
| **Back** | Stop and close |

### Settings

Open **Settings** (the button at the top right of the home screen, or the **Menu** key on your remote).

<p align="center">
  <img src="docs/settings-dark.png" width="48%" alt="Settings, dark look">
  <img src="docs/allow-video.png" width="48%" alt="The Allow question on the TV">
</p>

- **Name**: the name shown on your phone. The receiver restarts by itself when you change it.
- **Password**: tick it on, type a password of at least 4 characters. Your phone will ask for it when connecting. Choose **Turn off** to remove it.
- **Ask before connecting**: switch the Allow / Deny question on or off.
- **Appearance** follows Apple TV Home → Settings → Appearance. Change Light/Dark there and reopen AirPlay Receiver to apply it.
- **Always-allowed devices**: see how many devices are remembered and forget them all.

> **Typing tip:** on a TV the on-screen keyboard uses the arrow keys itself. Type the text, press **Back** once to close the keyboard, then move down to **Save**.

## Troubleshooting

| Problem | Try this |
|---|---|
| The TV is not in the AirPlay list | Make sure the app is open on the TV and the phone is on the same Wi-Fi. On iPhone, allow **Local Network** for your apps (Settings > Privacy). Some routers block device-to-device traffic ("client isolation"); turn that off. |
| It asks for a password I do not know | Open Settings on the TV and look at **Password**. Turn it off or set a new one. |
| Black screen while mirroring | Wait a few seconds, then stop and start mirroring again. |
| A video does not play | Some videos are protected by their app (Netflix and similar) and cannot be cast. Plain videos in Safari and Photos should work. |
| Nothing happens when I cast and the app is closed | The app must be open on the TV. It cannot wake itself up yet. |

## Status and limits

Works (tested with scripts and on real TV hardware):
- AirPlay discovery on the network, pairing handshake, password check, Allow / Deny prompt, rename.
- Video casting protocol, full-screen player, pause / seek / stop and status updates back to the phone.
- Hardware video decoding on the TV.

**Not tested yet:** a real iPhone or Mac end to end (screen mirroring picture and sound, casting from Safari and Photos). The Photos app may send its video in a way that needs more work.

**Not supported:**
- Audio-only AirPlay (Music app, podcasts).
- AirPlay 2 multi-room audio.
- Copy-protected video (Netflix, Apple TV+ and similar).
- Starting automatically in the background: keep the app open.

## How it works

```
 iPhone / iPad / Mac                      Android TV
 ───────────────────                      ──────────────────────────────────────
  Screen Mirroring ───── Wi-Fi ─────────▶  AirPlay server (C, from RPiPlay)
  AirPlay video                             │  pairing, decryption, password check
                                            ├─ mirroring ─▶ MediaCodec (hardware H.264) ─▶ screen
                                            │              fdk-aac (AAC-ELD) ──────────▶ speakers
                                            └─ video link ─▶ ExoPlayer (Media3) ────────▶ full-screen player
  The TV is announced on the network with Android's own service discovery (NsdManager).
```

- The **AirPlay protocol** part is [RPiPlay](https://github.com/FD-/RPiPlay) (C). I changed it to add the password check, the Allow / Deny hook, plain-HTTP video casting and the video event channel, and replaced its Bonjour part with Android's own service discovery.
- The **app** (Kotlin) draws the screens, decodes video and audio, and runs the player.

## Build it yourself

You need: **JDK 17**, the **Android SDK** (platform 34), **NDK 26.1.10909125** and **CMake 3.22.1** (install the last two from the SDK Manager).

```bash
git clone <this repository>
cd <folder>
echo "sdk.dir=/path/to/your/Android/Sdk" > local.properties
./gradlew assembleRelease        # on Windows: gradlew.bat assembleRelease
```

The APK is created at `app/build/outputs/apk/release/app-release.apk`.

Notes:
- The release build is signed with the debug key so it installs easily. For anything you hand to other people, sign it with your own key.
- On some Windows machines Gradle cannot download libraries because Java does not know a newer certificate authority. The line `-Djavax.net.ssl.trustStoreType=WINDOWS-ROOT` in `gradle.properties` makes Gradle use the Windows certificate store instead.

## Project layout

```
app/                  The Android app (Kotlin screens + a small C++ bridge)
  src/main/java/      Home, Settings, dialogs, video player, AirPlay core
  src/main/cpp/       Bridge between the app and the AirPlay server, service announcement
rpiplay/              AirPlay server (RPiPlay, modified) and the AAC-ELD decoder
libplist/             Reads and writes Apple property lists
docs/                 Screenshots
```

## Credits and licences

This project stands on the work of others:

- **[RPiPlay](https://github.com/FD-/RPiPlay)** by Florian Draschbacher and contributors, GPL-3.0 (this project is therefore also **GPL-3.0**, see [LICENSE](LICENSE)). It includes code from earlier open AirPlay projects (shairplay, playfair), LGPL-2.1.
- **[libplist](https://github.com/libimobiledevice/libplist)**, LGPL-2.1.
- **fdk-aac** (Fraunhofer), under its own licence, see `rpiplay/renderers/fdk-aac/NOTICE`.
- **OpenSSL 1.1.1** (Google's prebuilt package for the Android NDK).
- **AndroidX Media3 / ExoPlayer**, Apache-2.0.

**Disclaimer:** this is an independent project. It is not made by, or connected to, Apple. "AirPlay", "FairPlay" and "Apple TV" are trademarks of Apple Inc. The software is meant for personal use, so you can show your own devices on your own TV.


## Windows screen sharing

1. Connect the Windows PC and Android TV to the same trusted home network.
2. On Windows, install Node.js if needed and run `windows-share\Start-Windows-Sharing.cmd`. If Windows Firewall asks, allow Node.js on private networks only.
3. Open http://127.0.0.1:8787 in Chrome or Edge. On the TV, open **Windows sharing** and select the laptop when it appears. If discovery fails, enter the address shown on the PC, including the pairing token. If several addresses appear, choose the PC's Wi-Fi or Ethernet address on the same network as the TV.
4. Select **Share screen** in the browser, choose **Entire Screen**, and turn on **Share system audio** in the capture dialog if offered. Select **Stop sharing** when finished.

WebRTC carries picture and captured audio in one session over the local network. It introduces some delay, and the browser and TV determine the buffer and actual latency. This mode uses the Windows sender page. Use the regular AirPlay screen for Apple devices.
