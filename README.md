<div align="center">

<img src="logo.png" alt="PulseT Logo" width="108" height="108" />

# PulseT

### Minimalist Dark OLED Audiophile Music Player

<p>
  <a href="https://github.com/thetanmaygupta/PulseT/releases/latest"><img src="badges/release.png" alt="Release v1.0 Apricot" /></a>
  <a href="#technical-architecture"><img src="badges/android.png" alt="Android 8.0+" /></a>
  <a href="https://github.com/thetanmaygupta/PulseT/releases/latest"><img src="badges/size.png" alt="APK Size 800 KB" /></a>
  <a href="#features"><img src="badges/audio.png" alt="Audio 24-bit / 192 kHz" /></a>
</p>

[**Overview**](#overview) · [**Features**](#features) · [**Screenshots**](#screenshots) · [**Download**](#download) · [**Architecture**](#technical-architecture) · [**Roadmap**](#roadmap)

<br />

<img src="Banner.png" alt="PulseT Music Player UI Showcase" width="100%" />

</div>

> [!IMPORTANT]
> **Under 800 KB · USB DAC Ready · In-App OTA Updates:** Built in pure Java—delivering bit-accurate `24-bit / 192 kHz` lossless playback, live USB DAC / Bluetooth telemetry, and seamless GitHub Releases updates in a featherweight footprint.

<div align="center">

# Overview

</div>

**PulseT** is a lightweight Dark OLED audiophile music player for Android built in pure Java—delivering `24-bit / 192 kHz` lossless playback, live USB DAC / Bluetooth telemetry, and built-in GitHub Releases OTA updates inside an **~800 KB** footprint.

<div align="center">

# Features

</div>

<table>
<tr>
<td width="50%" valign="top">

### Playback
- **Hi-Res & USB DAC Audio (Up to 24-bit / 192 kHz)** — native playback for `FLAC`, `WAV`, `MP3`, `AAC`, `OGG`, and `OPUS` with automatic detection of external USB DACs.
- **Gapless Playback & True Crossfade** — seamless album transitions with adjustable crossfade duration.
- **Skip Silence** — automatically trims dead air between tracks.
- **Smart Resume & Auto-Pause** — resumes playback on launch and pauses automatically when headphones or Bluetooth disconnect.
- **Background Foreground Service** — reliable media session playback with lock-screen and notification transport controls.

### Controls & Audio
- **Live Output & Bluetooth Telemetry** — displays active device, sample rate, volume, and headset battery level.
- **5-Band Graphic Equalizer & Rotary Dials** — tactile `Bass` & `Treble` rotary knobs with live dynamic accent arcs, `Tone` & `Limiter` switches, and one-tap `Reset EQ`.
- **In-App OTA Updates** — checks `thetanmaygupta/PulseT` GitHub Releases directly inside `Settings` to download and install new builds seamlessly.

</td>
<td width="50%" valign="top">

### Experience
- **Dynamic, Artwork-Driven Theming** — real-time color palette extracted from each track's cover art across `Now Playing`, waveform scrubber, rotary dials, and library rows—plus curated static OLED presets (`Amber`, `Coral`, `Teal`, `Lavender`, `Mint`).
- **True Dark OLED Canvas (`#0B0B0E`)** — AMOLED-first interface designed for zero eye strain and minimal battery draw.
- **Interactive Waveform Scrubber** — smooth real-time audio waveform seeking with crisp progress feedback.
- **Weighted Cover Gestures** — natural horizontal swipe across the album art card to skip tracks.
- **Flush Gesture Bottom Sheets** — cohesive Dark OLED sheets for `Track Options`, `Song info`, queues, playlists, and multi-artist selection.
- **Audiophile Stream Pill & `Song info` Inspector** — live codec, bit depth, sample rate, and bitrate readout plus deep file path, channel, and Bluetooth codec stats.
- **Smart Queue & Sleep Timer** — swipe-to-remove `Playing Next` sheet, manual queue priority, shuffle/repeat modes, and built-in sleep timer.

</td>
</tr>
</table>

<div align="center">

# Screenshots

| Phone Speaker Output | Bluetooth AAC Headset | Bluetooth Volume Telemetry | External USB DAC Output |
| :---: | :---: | :---: | :---: |
| <img src="screenshots/usb_dac.png" width="195" height="406" /> | <img src="screenshots/bluetooth_ghajini.png" width="195" height="406" /> | <img src="screenshots/now_playing_delhi6.png" width="195" height="406" /> | <img src="screenshots/now_playing_diewithasmile.png" width="195" height="406" /> |

| Dynamic Artwork Theming | Track Options Sheet | Equalizer & Rotary Dials | Playing Next Queue |
| :---: | :---: | :---: | :---: |
| <img src="screenshots/now_playing_yuvvraaj.png" width="195" height="406" /> | <img src="screenshots/track-options.png" width="195" height="406" /> | <img src="screenshots/equalizer.png" width="195" height="406" /> | <img src="screenshots/queue.png" width="195" height="406" /> |

| Playlists & Library | Settings (Lavender) | Settings (Dynamic Rose) | Settings (Mint) |
| :---: | :---: | :---: | :---: |
| <img src="screenshots/library_artist.png" width="195" height="406" /> | <img src="screenshots/settings_lavender.png" width="195" height="406" /> | <img src="screenshots/settings_rose.png" width="195" height="406" /> | <img src="screenshots/settings_mint.png" width="195" height="406" /> |

# Download

<a href="https://github.com/thetanmaygupta/PulseT/releases/latest"><img src="badges/download.png" alt="Download for Android" /></a>

</div>

1. Grab **`PulseT-v1.0-Apricot.apk`** (~800 KB) from the [**Releases**](https://github.com/thetanmaygupta/PulseT/releases/latest) page.
2. Tap the APK on your Android device and allow **Install unknown apps** if prompted.
3. Grant local audio storage access to scan your local music library.

<div align="center">

# Technical Architecture

</div>

| Attribute | Specification |
| :--- | :--- |
| **Package ID** | `com.pulset.app` |
| **Release** | `v1.0` (`Apricot`) |
| **Language** | Pure Java |
| **Audio Capabilities** | Hi-Res `FLAC` / `WAV` / `OPUS` up to `24-bit / 192 kHz`, USB DAC & Bluetooth AAC / LDAC telemetry |
| **Android Support** | Android 8.0 (API 23+) · Target SDK 34 · Compile SDK 36 |
| **Binary Footprint** | **~800 KB** (`debuggable="false"`, `zipalign`, v1/v2/v3 signed) |

<div align="center">

# Privacy & Permissions

</div>

| Permission | Why It Is Needed |
| :--- | :--- |
| `READ_MEDIA_AUDIO` | Scans local music files on Android 13+. |
| `READ_EXTERNAL_STORAGE` | Scans local music storage on Android 8.0–12 (`maxSdkVersion="32"`). |
| `FOREGROUND_SERVICE` & `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Keeps audio playing smoothly in the background. |
| `POST_NOTIFICATIONS` | Renders lock-screen and shade playback controls. |
| `WAKE_LOCK` | Prevents audio stuttering when the screen turns off. |
| `MODIFY_AUDIO_SETTINGS` | Drives the built-in 5-band Equalizer, Bass Boost, and Limiter. |
| `BLUETOOTH` / `BLUETOOTH_CONNECT` | Optional runtime permission to show connected Bluetooth device name, sample rate, and battery percentage. |
| `INTERNET` | Used strictly on demand when checking for **In-App Updates** via GitHub Releases. |

<div align="center">

# Roadmap

</div>

- **`v1.0 ("Apricot")` — Initial Release**
  - True `#0B0B0E` Dark OLED interface with real-time dynamic album-art color extraction
  - Hi-Res `24-bit / 192 kHz` playback with live USB DAC (such as USB-C dongles) & Bluetooth (`POCO Buds X1`) output/volume telemetry
  - Interactive `WaveView` audio waveform scrubber and weighted cover-art swipe gestures
  - 5-band graphic equalizer with tactile `Bass` & `Treble` rotary dials, `Tone`, and `Limiter`
  - Gapless playback, crossfade, skip silence, `Song info` stats inspector, and **In-App OTA Updates** via GitHub Releases

- **`v1.1 ("Baklava")` — Planned**
  - Time-synced `.lrc` lyrics viewer directly on `Now Playing`
  - Interactive **Audio Signal Path** inspector (`Library -> Track -> Decoder -> DSP -> Output Device`)

- **`v1.2 ("Caramel")` — Planned**
  - Embedded ID3 / FLAC tag editor and custom album-art picker
  - Folder-hierarchy browser alongside `All songs`, `Albums`, `Artists`, and `Playlists`
  - Home-screen playback widgets and Quick Settings tile

- **`v1.3 ("Donut")` — Planned**
  - ReplayGain / loudness normalization and preamp profiles
  - Auto-switching EQ presets per connected Bluetooth or USB DAC device
  - Backup & restore for custom playlists, EQ presets, and app preferences

<div align="center">

# Contributing, Disclaimer & License

</div>

- **Contributing:** Feature suggestions, bug reports, and pull requests are welcome via [GitHub Issues](https://github.com/thetanmaygupta/PulseT/releases/latest).
- **Disclaimer & Legal Notice:**
  - **Local Media Only:** PulseT is an independent local audio player designed strictly for user-owned music files and does not host, stream, or distribute copyrighted media.
  - **Hardware & DAC Telemetry:** Hi-Res `24-bit / 192 kHz` USB DAC passthrough and Bluetooth codec/battery readouts depend on Android OS version, OEM audio drivers, and connected accessory support.
  - **No Warranty:** Distributed in the hope that it will be useful, but provided *"as is"* without warranty of any kind under the GNU General Public License v3.0.
- **License:** Designed and engineered by **[@thetanmaygupta](https://github.com/thetanmaygupta/PulseT/releases/latest)** under the **GNU General Public License v3.0 (GPLv3)** — see the [`LICENSE`](LICENSE) file for details.
