<div align="center">

<img src="docs/media/logo.png" width="96" height="96" alt="Harmony logo">

# Harmony

### Your music. Your sound. Your devices.

A lossless-first music player for your personal music collection.<br>
Listen offline, shape the sound in real time, discover your next favourite song<br>
and take your queue from Android to Windows.

<br>

[![Download for Android](https://img.shields.io/badge/Android-Download%20APK-3A795C?style=for-the-badge&logo=android&logoColor=white)](https://github.com/R4duQ/HarmonyApp/releases/download/v1.0/Harmony-v1.0-arm64-v8a.apk)
&nbsp;
[![Download for Windows](https://img.shields.io/badge/Windows-Download-3A795C?style=for-the-badge&logo=windows&logoColor=white)](https://github.com/R4duQ/HarmonyApp/releases/tag/desktop-v1.0)

<sub>Version 1.0 &nbsp;·&nbsp; Android 10+ (ARM64) &nbsp;·&nbsp; Windows 10 / 11 (64-bit) &nbsp;·&nbsp; No ads &nbsp;·&nbsp; No Harmony account required</sub>

[What's new](#whats-new) · [Features](#features) · [Clarity Studio](#clarity-studio) · [Harmony for Windows](#harmony-for-windows) · [Get started](#get-started)

<br>

<img src="docs/media/hero.png" alt="Harmony in Sage & Chalk: Smart Shuffle queue, vinyl Now Playing and the four-tile equalizer" width="100%">

<sub>Screens from the current app interface, shown with a demo music collection.</sub>

</div>

## What's new

The latest source on `main` includes Android build 223 and a new audio and visual experience for both platforms. Available installers are listed on the [Android](https://github.com/R4duQ/HarmonyApp/releases/tag/v1.0) and [Windows](https://github.com/R4duQ/HarmonyApp/releases/tag/desktop-v1.0) release pages.

<table>
  <tr>
    <td width="50%" valign="top">
      <b>Touch the record</b>
      <p>Now Playing puts the seek control along the exposed vinyl. Drag the arc to move through a song, follow the floating time display, or swipe the cover to change tracks. Softly sculpted playback controls and expressive new typography complete the player.</p>
    </td>
    <td width="50%" valign="top">
      <b>Sage &amp; Chalk</b>
      <p>A calm green and chalk palette across Android, Windows and the equalizer, with a matching light and dark appearance.</p>
    </td>
  </tr>
  <tr>
    <td valign="top">
      <b>Clarity Studio</b>
      <p>A shared 40-band adaptive audio engine with three processing modes, precise frequency limits, live feedback and loudness-matched bypass. The Android Sound screen now has four tiles that open into focused controls.</p>
    </td>
    <td valign="top">
      <b>Steadier music downloads</b>
      <p>Mornye 5.6.0 and improved SpotiFLAC verification reduce duplicate checks, let verified sources finish finding a stream, and report real download failures more clearly.</p>
    </td>
  </tr>
</table>

[Read the complete build history →](docs/RELEASE-v1.0-STABLE.md)

## Features

<table>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/media/features/lossless.svg" width="44" height="44" alt=""><br>
      <b>Lossless and hi-res playback</b>
      <p>Enjoy FLAC, ALAC, MP3 and more with gapless playback and optional crossfade. Inspect the codec, bit depth, sample rate and bitrate, and check FLAC files for signs of lossy encoding. Download quality choices include CD-quality lossless and hi-res up to 24-bit / 96 kHz when available.</p>
    </td>
    <td width="50%" valign="top">
      <img src="docs/media/features/bitperfect.svg" width="44" height="44" alt=""><br>
      <b>Know your audio path</b>
      <p>Use bit-perfect USB output on Android 14+ with a compatible DAC and the mode enabled. When this route is active, DSP is bypassed. On Windows, Signal path shows the output format and any processing or conversion performed by Harmony.</p>
    </td>
  </tr>
  <tr>
    <td valign="top">
      <img src="docs/media/features/equalizer.svg" width="44" height="44" alt=""><br>
      <b>Sound, your way</b>
      <p>Shape the music with a ten-band Graphic EQ, Winamp-style controls, presets, Clarity Studio, ReplayGain and output protection. Windows includes parametric EQ, tone, crossfeed and stereo width controls.</p>
    </td>
    <td valign="top">
      <img src="docs/media/features/shuffle.svg" width="44" height="44" alt=""><br>
      <b>Smart Shuffle &amp; mixes</b>
      <p>Build a queue from your own listening history, favourites and song analysis. Steer it by mood or energy, see why a track was picked, and choose library-only or online-assisted mixes.</p>
    </td>
  </tr>
  <tr>
    <td valign="top">
      <img src="docs/media/features/discover.svg" width="44" height="44" alt=""><br>
      <b>Discover &amp; grow your library</b>
      <p>Get online recommendations based on your music, create playlists and recognise a song around you. Optional SpotiFLAC, Soulseek and YouTube tools help you add tracks and albums you are entitled to keep.</p>
    </td>
    <td valign="top">
      <img src="docs/media/features/connect.svg" width="44" height="44" alt=""><br>
      <b>Harmony Connect</b>
      <p>Play your phone's music through your PC speakers over Wi-Fi or USB, browse the phone's library on Windows, edit a shared queue and keep playback and music volume in sync.</p>
    </td>
  </tr>
  <tr>
    <td valign="top">
      <img src="docs/media/features/library.svg" width="44" height="44" alt=""><br>
      <b>Your music library</b>
      <p>Browse songs, albums, artists and playlists, jump through a large library with the A–Z bar, edit tags and import M3U or Spotify playlists. Android Auto and tablet layouts keep listening within reach.</p>
    </td>
    <td valign="top">
      <img src="docs/media/features/private.svg" width="44" height="44" alt=""><br>
      <b>Private and offline</b>
      <p>Your library, playback history, playlists and sound settings live on your devices. Local playback and Smart Shuffle work without internet. Optional online discovery, recognition and download sources use the connections they require.</p>
    </td>
  </tr>
</table>

## Clarity Studio

Harmony's native Rust engine analyses the music across 40 perceptual bands and adjusts its frequency balance continuously. Clarity Studio gives you control over how much detail to recover, how strongly to tame excess energy and where the processor works.

<img src="docs/media/desktop-clarity-studio.png" width="100%" alt="Clarity Studio showing its live adaptive equalization graph, frequency range, Recover and Tame controls and input/output meters">

- **Standard, Live and Master** modes adapt the processing to everyday listening, low-latency use or finer corrections.
- **Recover, Tame, Bias, Brighten, Boost and Gain** give independent control over the sound.
- **A–B range limits** focus correction within or outside a selected frequency range.
- **Loudness-matched bypass** makes it easier to compare the original and processed sound at similar levels.
- **Live graph, meters and WAV sidechain** provide deeper control and analysis.

The same processor runs on Android and Windows, including music received through Harmony Connect. Existing Clarity settings are preserved under Classic when updating, and you can switch to Studio from the Clarity tile.

On Android open **Sound → Clarity → Open Clarity Studio**. On Windows open **Settings → Sound studio → Clarity**. Enable processing and try the Balanced preset to get started.

[Clarity Studio guide and audio-engine details →](docs/CLARITY-STUDIO.md)

## Harmony for Android

<table>
  <tr>
    <td align="center" valign="top" width="33%"><img src="docs/media/phone-now-playing-light.png" alt="Now Playing in the Chalk light theme with vinyl seek arc"><br><sub><b>Now Playing</b> — seek directly on the record</sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/media/phone-queue.png" alt="Smart Shuffle and the user-curated playback queue"><br><sub><b>Up next</b> — your songs and the mix</sub></td>
    <td align="center" valign="top" width="33%"><img src="docs/media/phone-equalizer.png" alt="Equalizer with Graphic EQ, Clarity, Auto live and Output in the Chalk light theme"><br><sub><b>Sound</b> — four controls, one place</sub></td>
  </tr>
</table>

Android is where the whole collection comes together. Listen, Library and Add make it easy to play your files, organise your music and find something new. The floating mini player stays close at hand, with portrait and landscape layouts, Android Auto and a tablet side rail.

[View Now Playing in Sage dark mode →](docs/media/phone-now-playing.png)

Dolby Atmos versions are supported on Android devices that have a compatible decoder, when a configured source offers the format. Harmony can keep a compatible Atmos version alongside your local music. [Dolby Atmos details →](docs/DOLBY-ATMOS.md)

## Harmony for Windows

<img src="docs/media/desktop-listen.png" alt="Harmony for Windows in Sage & Chalk, showing recent albums and daily mixes" width="100%">

Your desktop music library gets the same detail-oriented playback experience, with local folders, daily mixes, favourites, history, tags and dedicated Now Playing and lyrics views.

Windows decodes music with FFmpeg, supports 24-bit output on compatible audio devices with a 16-bit fallback, and lets you choose a playback rate from 44.1 to 192 kHz. The Signal path panel shows the file's format, output format and sound processing. Clarity Studio is available in Sound studio.

<table>
  <tr>
    <td valign="top" align="center" width="50%"><img src="docs/media/desktop-now-playing.png" alt="Windows Now Playing with album art, playback controls and upcoming songs"><br><sub><b>Now Playing</b></sub></td>
    <td valign="top" align="center" width="50%"><img src="docs/media/desktop-phone-library.png" alt="Windows showing songs from a connected phone's library"><br><sub><b>Phone library</b></sub></td>
  </tr>
</table>

### One queue across your devices

With **Harmony Connect**, you can send music from your phone to your PC speakers, or keep it playing on your phone and control it from Windows. Choose **On this Wi-Fi** or **USB cable** in Play on. When USB disconnects and the devices can reach each other over Wi-Fi, Harmony can reconnect using the network. The **Send to phone** action also transfers original music files from Windows into your phone's library for offline listening.

[Windows guide](docs/DESKTOP-v1.0.md) · [Phone ↔ PC link](docs/PHONE-LINK.md) · [Shared queue](docs/UNIVERSAL-QUEUE.md) · [File transfer](docs/PC-TO-PHONE-TRANSFER.md)

## Get started

| Android | Windows |
| --- | --- |
| Android 10 or later, 64-bit ARM | Windows 10 or 11, 64-bit |
| [Download the APK](https://github.com/R4duQ/HarmonyApp/releases/download/v1.0/Harmony-v1.0-arm64-v8a.apk) | [Download the installer](https://github.com/R4duQ/HarmonyApp/releases/tag/desktop-v1.0) |
| Open the APK and grant access to your music library. | Run the installer and add your music folders. |

Updates installed with the same signing identity keep your library, playlists and preferences. The Windows installer is currently unsigned. Release pages include SHA-256 checksums for the packages.

To connect the devices, open Harmony on Windows, then open **Play on** on Android and choose the computer. Enter the four-digit pairing code once. USB Connect needs USB debugging and an authorised computer. Wi-Fi Connect works on your local network.

## Frequently asked questions

<details>
<summary><b>Can I listen without an internet connection?</b></summary>

Yes. Music stored on the device, equalizer settings, local Smart Shuffle and playlists work offline. Online recommendations, downloads and song recognition need connectivity.
</details>

<details>
<summary><b>Do I need an account or a subscription to use Harmony?</b></summary>

Harmony has no account system, subscription, analytics or ads. Optional third-party providers may have their own authentication and access requirements.
</details>

<details>
<summary><b>Can I use Clarity Studio with bit-perfect playback?</b></summary>

Clarity Studio changes the audio while it is active. The supported Android bit-perfect USB mode bypasses that processing, and the Windows Signal path shows how the sound is being processed.
</details>

<details>
<summary><b>Is Harmony available on iPhone?</b></summary>

Harmony currently supports Android and Windows.
</details>

## Under the hood

Harmony uses Kotlin, Jetpack Compose and Media3 on Android, Compose Desktop and FFmpeg on Windows, and Rust for the audio and music-analysis engines. The source is organised into feature modules, shared models, playback components and native processing libraries.

- [Build Harmony from source](docs/BUILDING.md)
- [Release notes and all recent changes](docs/RELEASE-v1.0-STABLE.md)
- [Mornye download engine](docs/MORNYE-DOWNLOAD-ENGINE.md)
- [Privacy policy](docs/PRIVACY.md)
- [Licence: GNU General Public License v3](LICENSE)
- [Third-party notices](THIRD_PARTY_NOTICES.md)
- [Report an issue or suggest an improvement](https://github.com/R4duQ/HarmonyApp/issues/new)

## Licence

Copyright (C) 2026 R4duQ

Harmony is free software: you can redistribute it and modify it under the terms of the [GNU General Public License, version 3](LICENSE). It comes without any warranty. The parts made by others keep their own licences, listed in the [third-party notices](THIRD_PARTY_NOTICES.md).

---

<div align="center">

<sub>Download only music that you own or have permission to download. Harmony grants no rights to music and third-party services have their own terms.</sub>

</div>
