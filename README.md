<div align="center">

<img src="brand/pulset_logo.png" alt="PulseT Logo" width="108" height="108" />

# PulseT

### Minimalist Dark OLED Audiophile Music Player

<p>
<a href="#technical-architecture"><img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android 8.0+"/></a>
  <a href="https://github.com/thetanmaygupta/PulseT/releases/latest"><img src="https://img.shields.io/badge/APK_Size-~800_KB-2B6CB0?style=for-the-badge" alt="APK Size ~800 KB"/></a>
  <a href="#features"><img src="https://img.shields.io/badge/Audio-24--bit_%2F_192_kHz-E53E3E?style=for-the-badge" alt="Audio 24-bit / 192 kHz"/></a>
</p>

[**Overview**](#overview) · [**Features**](#features) · [**Screenshots**](#screenshots) · [**Download**](#download) · [**Architecture**](#technical-architecture)

<br />

<img src="brand/banner.png" alt="PulseT Music Player UI Showcase" width="100%" />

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
- **True Dark OLED Canvas** — AMOLED-first interface designed for zero eye strain and minimal battery draw.
- **Interactive Waveform Scrubber** — smooth real-time audio waveform seeking with crisp progress feedback.
- **Weighted Cover Gestures** — natural horizontal swipe across the album art card to skip tracks.
- **Flush Gesture Bottom Sheets** — cohesive Dark OLED sheets for `Track Options`, `Song info`, queues, playlists, and multi-artist selection.
- **Audiophile Stream Pill & `Song info` Inspector** — live codec, bit depth, sample rate, and bitrate readout plus deep file path, channel, and Bluetooth codec stats.
- **Smart Queue & Sleep Timer** — swipe-to-remove `Playing Next` sheet, manual queue priority, shuffle/repeat modes, and built-in sleep timer.

</td>
</tr>
</table>

<div align="center">

## Screenshots

<table>
  <tr>
    <td width="33%" align="center"><b>Violet Theme</b></td>
    <td width="33%" align="center"><b>Hindi Lyrics</b></td>
    <td width="33%" align="center"><b>Bluetooth Info</b></td>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="screenshots/screen_01.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_02.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_03.png" width="100%"/></td>
  </tr>
  <tr>
    <td width="33%" align="center"><b>Rose Theme</b></td>
    <td width="33%" align="center"><b>English Lyrics</b></td>
    <td width="33%" align="center"><b>Codec & Battery</b></td>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="screenshots/screen_04.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_05.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_06.png" width="100%"/></td>
  </tr>
  <tr>
    <td width="33%" align="center"><b>Sleep Timer</b></td>
    <td width="33%" align="center"><b>EQ & ReplayGain</b></td>
    <td width="33%" align="center"><b>Local Library</b></td>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="screenshots/screen_07.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_08.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_09.png" width="100%"/></td>
  </tr>
  <tr>
    <td width="33%" align="center"><b>Online Library</b></td>
    <td width="33%" align="center"><b>Audio Settings</b></td>
    <td width="33%" align="center"><b>Backup & Online</b></td>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="screenshots/screen_10.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_11.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_12.png" width="100%"/></td>
  </tr>
  <tr>
    <td width="33%" align="center"><b>Playback Speed</b></td>
    <td width="33%" align="center"><b>Track Actions</b></td>
    <td width="33%" align="center"><b>Blue Theme</b></td>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="screenshots/screen_13.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_14.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_15.png" width="100%"/></td>
  </tr>
  <tr>
    <td width="33%" align="center"><b>Crimson Theme</b></td>
    <td width="33%" align="center"><b>192 kHz DAC</b></td>
    <td width="33%" align="center"><b>48 kHz DAC</b></td>
  </tr>
  <tr>
    <td width="33%" align="center"><img src="screenshots/screen_16.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_17.png" width="100%"/></td>
    <td width="33%" align="center"><img src="screenshots/screen_18.png" width="100%"/></td>
  </tr>
</table>


# Download

<a href="https://github.com/thetanmaygupta/PulseT/releases/latest"><img src="https://img.shields.io/badge/Download_APK-Android_8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Download for Android"/></a>

</div>

1. Grab **`PulseT_v1.2_Brownie.apk`** (~800 KB) from the [**Releases**](https://github.com/thetanmaygupta/PulseT/releases/latest) page.
2. Tap the APK on your Android device and allow **Install unknown apps** if prompted.
3. Grant audio storage access to scan your local music library, or browse the **Online** tab right away.

<div align="center">

# Technical Architecture

</div>

| Attribute | Specification |
| :--- | :--- |
| **Package ID** | `com.pulset.app` |
| **Release** | `v1.2` (`Brownie`) |
| **Language** | Pure Java |
| **Audio Capabilities** | Hi-Res `FLAC` / `WAV` / `OPUS` up to `24-bit / 192 kHz`, USB DAC & Bluetooth AAC / LDAC telemetry |
| **Android Support** | Android 8.0 (API 26+) · Target SDK 34 · Compile SDK 36 |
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
| `INTERNET` & `ACCESS_NETWORK_STATE` | Used on demand for online catalog discovery, synced `.lrc` lyrics, and checking **In-App Updates** via GitHub Releases. |
| `REQUEST_INSTALL_PACKAGES` | Allows the built-in OTA updater to launch the Android package installer after downloading a verified GitHub Release APK. |

<div align="center">

# Contributing & License

- **Contributing:** Bug reports, feature ideas, and pull requests are welcome via [GitHub Issues](https://github.com/thetanmaygupta/PulseT/issues).
- **License:** Open-source under the **GNU General Public License v3.0 (GPLv3)** — see [LICENSE](LICENSE) for details.

# Disclaimer

- **Client-Side Only:** PulseT is an independent, non-commercial media player that does not host, store, or distribute copyrighted audio or metadata files.
- **No DRM Circumvention:** PulseT does not decrypt DRM-protected streams or decipher proprietary signatures, and is unaffiliated with any streaming platform or music label.
- **Hardware Telemetry:** `24-bit / 192 kHz` USB DAC passthrough and Bluetooth codec/battery readouts depend on your Android OS version, OEM audio stack, and connected hardware.
