# Changelog

All notable changes to PulseT are recorded here.

PulseT ships as a signed APK built with the platform toolchain. Each release is
signed with the same key, so updates install over the top and keep your
preferences and playlists.

## v1.2 ("Brownie")

- **3-Tab DSP Equalizer:** Switched the `Equalizer` screen to a `ViewFlipper`
  with dedicated **Graphic EQ**, **Tone & Spatial** (`Virtualizer` stereo
  width + L/R channel balance), and **Output & Dynamics** (`LoudnessEnhancer`,
  live output headroom meter, ReplayGain pills, and active output device badge).
- **Zero-Pop Audio Startup & Rapid-Skip Debounce:** Reuses `MediaPlayer` across
  track switches via `reset()` with a 35ms DSP settle delay and 60ms fade-in;
  flushes `<video>` immediately on track changes, debounces rapid skips by 220ms,
  and ramps `WebAudioEngine` volume smoothly over 120ms once `currentTime >= 0.12`
  with a 30ms ramp-down on pause.
- **Media Notification Controls (Android 13+ / HyperOS):** Registers
  `ACTION_TOGGLE_LIKE` (left slot) and `ACTION_CLOSE_APP` (far-right slot) via
  `PlaybackState.CustomAction` alongside the legacy 4th `Notification.Action`.
- **Zero-Root Debug Log Export & Profile Polish:** Added `"Save debug logs"`
  under `Settings -> ABOUT` (`logcat` + device/audio header via SAF
  `ACTION_CREATE_DOCUMENT`), removed the `Email` row in `Profile -> CONNECT`,
  and tightened bottom scroll spacing.

## v1.1 ("Brownie")

- **Dynamic (Album Art) default theme:** Fresh installs default to
  `Dynamic (Album Art)` (falling back to `#F5A623` before the first cover art
  loads). `MainActivity`, `BrowsePage`, `AlbumPage`, `ArtistPage`,
  `OnlineHubView`, and `SettingsPage` subscribe to live `AccentManager` updates
  so toggles, headers, pills, hearts, and buttons shift seamlessly with the
  active track's album art.
- **Persistent Online Liked Songs & Playlists:** Online liked songs and custom
  online playlists serialize full track metadata (`videoId`, `title`, `artist`,
  `album`, `durationMs`, `artworkUrl`, `albumBrowseId`, `isOnline`) to
  `SharedPreferences` (`online_playlists` & `online_liked_songs`) with
  `commit()` and reconstruct directly from JSON on startup.
- **Audio & Storage Settings:** Added `ReplayGain` (`Off` / `Track` / `Album`),
  `Resume on Bluetooth / DAC connect` (`AudioDeviceCallback`),
  `ONLINE & STORAGE` (`Streaming quality` + `Clear lyrics & artwork cache`), and
  `BACKUP & RESTORE` (`Downloads/PulseT_backup.json` export & import).

## v1.0 ("Apricot") — First Release

The first public release. This is the point where the player, the library, the
DSP chain and the interface all do what they were meant to do, and the app is
small enough to install without thinking about it.

**Download:** `PulseT-v1.0-Apricot.apk` · **~710 KB** · **Android 8.0+**

### A Hi-Res player that reports honestly

- **Playback up to 24-bit / 192 kHz**, including FLAC, ALAC, WAV and every other
  container the platform decoder can open.
- **Live codec / bit-depth / sample-rate / bitrate badges** on Now Playing and in
  Song Info. The values come from the decoded stream and its container metadata,
  not from the file extension.
- **Song Info & Stats** is a full inspector: title, artist, album, codec, sample
  rate, depth, bitrate, channels, duration, output route, speed, crossfade, EQ
  and shuffle state, all in one panel.

### It knows what it is plugged into

- **Smart output device detection** across **Phone Speaker**, **Bluetooth**, and
  **External USB-C DAC**, labelled live and with per-route captions.
- **Volume-reactive output icon** — the glyph brightens and dims with the actual
  hardware volume.

### The DSP chain

- **5-band graphic EQ** at 60 Hz, 230 Hz, 910 Hz, 3.6 kHz and 14 kHz.
- **Preamp**, plus **Bass** and **Treble** rotary dials in Tone mode.
- **Limiter** to keep boosted bands from clipping.
- **Preset picker** with named curves.
- **Gapless playback**, **crossfade** with a configurable window, and **skip
  silence** — each toggleable on its own.
- **Playback speed 0.5×–2.0×** with pitch preservation.

### The interface

- **True dark OLED UI** on `#0B0B0E`.
- **Real-time dynamic cover-art colour extraction** — accent, waveform fill and
  the now-playing glow all follow the current artwork.
- **Five accent themes** plus album-art-driven and system-driven modes.
- **Edge-to-edge 1:1 album covers** via a purpose-built `SquareFrameLayout`.
- **SoundCloud-style interactive waveform** (`WaveView`), tap to seek.
- **Silent hold-to-scrub** — hold previous/next and the player drops to silence
  while the waveform and timestamps track your finger, then resumes exactly where
  you released. No seek chatter, no half-words.
- **Floating capsule mini-player** (`MiniProgressView`) with live progress that
  slides away on Now Playing.
- **Flush swipe-to-dismiss bottom sheets** (`SheetKit`). Every sheet meets the
  bottom edge, covers the dock, and shares one gesture: a 48dp grab target, live
  backdrop fade, 1:1 tracking, and a 72dp / 600 px/s commit threshold with a
  180 ms exit and a 160 ms return.
- **Live rotating speed gauge** (`SpeedGaugeView`). The Playback speed row is an
  instrument, not an icon: a 270° dial with a needle that tracks 0.5×–2.0× and
  takes the accent colour whenever speed is off 1.0×.

### The library

- Automatic device scan, or **scope the app to a single folder**.
- **Folder filtering** to exclude folders you never want in rotation.
- **Hide short clips** below a threshold you set.
- **Hide video files** that carry an audio track.
- Album, artist, playlist and track views on shared row primitives.
- **Liked Songs** and user-created playlists.
- **Sleep timer** from 5 to 90 minutes, or "stop after this track".

### Silence by default

There are **no action toasts anywhere in the app**. Every action confirms itself
through its own visual state — a filled heart, a highlighted chip, a moved
needle, a pill that already reads the new value. The only remaining popups report
real failures: no file manager installed, a folder with no audio in it, nothing
currently playing.

### Privacy, enforced by the OS

- **No `android.permission.INTERNET`.** The app cannot open a socket. This is not
  a policy — the system sandbox refuses the call.
- No analytics, no crash reporting, no ads, no tracking, no account, no cloud.
- Permissions are audio READ, notifications, foreground service, wake lock, and
  modify-audio-settings. Nothing else.
- `android:debuggable="false"`, release-signed with v1, v2 and v3 schemes.

### Engineering notes

- **Pure Java against the standard Android SDK.** No third-party libraries.
- **~710 KB APK** — smaller than a single average album cover.
- Single-activity architecture: `MainActivity` plus overlay pages.
- Built with `aapt2`, `javac`, `d8`, `zipalign` and `apksigner`. Nothing is
  fetched at build time.

### Installation

1. Download **`PulseT-v1.0-Apricot.apk`**.
2. Open it on the device; allow installs from this source if asked.
3. Grant **Music and audio** access. Notification access is optional.
4. Choose a folder or scan the whole library on the Welcome screen.

Updating with **Obtainium**: add the repository URL, filter release assets to
`PulseT-v*-Apricot.apk`, and updates will install in place.

---

## Earlier builds

PulseT went through a long series of internal builds before this first public
release — the sheet presenter, the waveform, the accent system, the output
detection and the DSP chain were each reworked several times, and the release
APK roughly halved in size along the way.

Those builds were never published. v1.0 ("Apricot") is the first one that is.
The version number starts at 1.0 rather than continuing the internal sequence
because it is the first release anyone outside the project can install.
