# PulseT — Features

Everything below runs **on-device**. PulseT declares no internet permission, so
there are no accounts, no streaming catalog and no cloud calls of any kind.

---

## Playback

| Feature | Details |
|---|---|
| **Library scan** | Indexes all audio via MediaStore; ringtone/notification/alarm folders are excluded and clips under **60 s** (configurable 30/45/60/90/120) are hidden by default |
| **Folder mode** | Pick any folder with the system picker; scanned recursively. Works even if media permission is denied |
| **Formats** | FLAC, ALAC, MP3, M4A/AAC, OGG/OPUS, PCM (WAV/AIFF) — anything the platform codecs support |
| **Background playback** | Foreground service with a proper media session; keeps playing when you leave the app |
| **Notification controls** | Prev / play-pause / next actions, lock-screen controls, swipe-to-stop |
| **Headset handling** | Pauses when headphones are unplugged; media buttons work through MediaSession |
| **Crossfade** | 0 / 3 / 5 / 8 / 12 seconds; the outgoing track fades while the next one fades in |
| **DJ mix button** | Manual crossfade to the next track at any moment |
| **Playback speed** | 0.5×, 0.75×, 1.0×, 1.25×, 1.5×, 1.75×, 2.0× — pitch-preserving, persisted |
| **Skip silence** | Detects silent stretches using real waveform data (audio Visualizer) and hops past them |
| **Shuffle** | True shuffle order; previous/next follow the shuffled sequence |
| **Repeat** | Off · All · One |
| **Seek** | Draggable bar with elapsed and remaining time |
| **Resume** | Remembers the last track, queue and per-song position across launches |
| **Audio focus** | Pauses for calls and other apps, ducks for notifications, resumes afterwards |

## Library browsing

| Feature | Details |
|---|---|
| **Albums · Artists · Genres** | One 2-column card grid for all three: 16dp-rounded cards, 1:1 rounded cover, 14sp bold title, "N tracks" subtitle. Albums group by album + album artist |
| **All songs** | Live search; long-press a row to file it into a playlist |
| **Playlists** | Liked Songs pinned first (rebuilt live from your hearts), then your own lists, then + New playlist |
| **Seekbar** | SoundCloud-style: 58 rounded bars, played in the accent, unplayed grey, 3dp playhead |
| **Fast reopen** | The last scan is cached on disk, so browsing works instantly |

## Settings

Everything lives in one screen, reachable from the gear in the player top bar.
The screen is grouped and searchable; no option is duplicated anywhere else.

| Group | Options |
|---|---|
| **General** | Library (rescan · choose folder), Hide clips under 30/45/60/90/120 s, Hide short clips switch |
| **Appearance** | Accent colour (applies live across the whole app), Marquee titles |
| **Player & audio** | Equalizer, Crossfade, Gapless, Skip silence, Sleep timer, Resume on launch, Pause when unplugged |
| **Lyrics** | Lyrics folder |
| **Data & privacy** | Permissions, Reset player state |
| **About** | Logo, "Apricot 1.0", made by thetanmaygupta |

## Sound

| Feature | Details |
|---|---|
| **Full-screen equalizer** | One vertical fader per band the device exposes (5 on most phones: 60 / 230 / 910 / 3.6K / 14K Hz), live response curve, Preamp capsule, Equ/Tone/Limit pills, presets, Bass and Treble knobs, docked mini player. Backed by `android.media.audiofx.Equalizer` |
| **EQ presets** | Flat, Bass, Vocal, Treble, Rock, Custom |
| **Bass boost** | 0–100 %, independent of the EQ curves |
| **Stats for nerds** | Format, duration, speed, output rate, crossfade length, EQ preset, shuffle state |

## Experience

| Feature | Details |
|---|---|
| **Coral-on-black UI** | Reference-matched palette: `#FF9E9E` accent on true black, rounded cards, big condensed headings, OLED-friendly |
| **Opening screens** | Three onboarding pages (Welcome → Permissions → Features) with animated dots and coral buttons; the credit **“made by thetanmaygupta”** with the app logo appears at the bottom of every page |
| **Album canvas** | Cover art performs a slow, breathing zoom while playing |
| **Dynamic theming** | The background tint is derived from the cover's average colour |
| **Synced lyrics** | Reads a `.lrc` file next to the song (same name) or lyrics embedded in tags; karaoke-style line highlight that follows the playhead, tap any line to seek, auto-scrolling |
| **Unsynchronised lyrics** | Plain-text lyrics render as a scrollable sheet |
| **Add lyrics in the app** | Lyrics tab → *Add lyrics*: paste plain text or LRC, saved to the track and used next time |
| **Lyrics sources** | Lyrics you added → sidecar `.lrc` → `.lrc` in your chosen lyrics folder (matched by title) → embedded tags → friendly empty state |
| **Marquee titles** | Long title, artist and album lines scroll instead of being cut off |

## Audio info (real, per file)

| Feature | Details |
|---|---|
| **Output device** | Wired headset, USB DAC, Bluetooth TWS/headset/speaker, **Bluetooth LE Audio**, HDMI, or speaker — shown under the codec line and updated live |
| **Bluetooth link readout** | On a Bluetooth route the line reads `POCO Buds X1 · AAC 24-bit/48kHz · 88% · Vol 100%`: device, negotiated codec (SBC, AAC, aptX, aptX HD, LDAC, LHDC, LC3), the negotiated bit depth and sample rate, headset charge and volume. The **Playing through** sheet shows the same facts with labels: `Codec: AAC · 24-bit / 48 kHz · Battery: 100%`. Any field the platform cannot report is omitted rather than printed as `-1%`, `NONE` or `Unknown` |
| **Codec detection** | FLAC, MP3, AAC, ALAC, OPUS, OGG/Vorbis, PCM, AC3, EAC3, DTS and more, resolved from the file's MIME, extractor codec and container |
| **Bluetooth link sources** | The codec is read from the A2DP codec broadcast (public SDK types, no hidden API), then the sticky copy if the stack has one, then the profile proxy. If none of them describe the link, the audio route supplies the sample rate and — only where the platform's own encoding filter leaves it unambiguous — the codec name. LE Audio reports LC3, which is what LE Audio is. The fallback never guesses "SBC": a line with the rate alone is preferred to a confident wrong codec |
| **Sample rate** | e.g. `44.1 kHz`, `48 kHz`, `96 kHz` |
| **Bit depth** | `.bits-per-sample` when the container reports it; lossless files infer 16/24/32-bit from the stream. Lossy formats never show a fabricated depth |
| **Bitrate** | Reported by the extractor, or computed from file size ÷ duration when absent |
| **Channels** | mono / stereo / N-channel |
| **Where it shows** | Player time bar (`FLAC · 24-BIT · 48 KHZ · 1581 KBPS`), mini player, every library row plus a corner badge, and Stats for nerds |
| **Containers vs codecs** | A `.wav` or `.aiff` file reports **PCM**, an `.m4a` reports **AAC** or **ALAC**. Container names are never shown as if they were a codec |

## Library & navigation

| Feature | Details |
|---|---|
| **Search** | Live filter on title, artist and album |
| **Queue tab** | Search plus the track list, with a mini player pinned below |
| **Settings** | Searchable, grouped: library (rescan · pick a folder · scan all device audio), **hide voice & call recordings** (default on), **skip voice-note formats** (.amr .awb .3gp .opus), hide short clips with its 15/30/45 s picker directly beneath, hide video files, equalizer, crossfade, gapless, skip silence, sleep timer, resume on launch, pause when unplugged, accent colour, dynamic theme, lyrics folder, permissions, reset. Each option appears once, only here |
| **Now-playing row** | Current track highlighted with a cyan tint and an equalizer glyph |
| **Source switching** | Rescan the media library or pick a different folder at any time |

## Timer

| Feature | Details |
|---|---|
| **Sleep timer** | 5 / 10 / 15 / 30 / 45 / 60 / 90 minutes |
| **Stop after track** | Ends playback cleanly when the current song finishes |
| **Gentle fade-out** | The last ~2.5 seconds of a timed stop fade to silence instead of cutting |
| **Countdown** | Live countdown shown on the console while a timer is active |

---

## Deliberately not included

PulseT is a **local, offline** player. These need servers or third-party accounts and
are therefore not part of the app:

- Online catalog search / streaming of an online music service
- Account sign-in (Google, Spotify, etc.)
- Server-side lyrics providers (Genius, LRCLIB, etc.) — local `.lrc` and embedded
  lyrics are supported instead
- Discord Rich Presence, Last.fm / ListenBrainz scrobbling
- Pluggable remote "module" sources, hi-res lossless downloads, USB bit-perfect output

## Permissions

| Permission | Why |
|---|---|
| `READ_MEDIA_AUDIO` (Android 13+) / `READ_EXTERNAL_STORAGE` (≤ 12) | Find your music |
| `POST_NOTIFICATIONS` (Android 13+) | Show playback controls in the notification shade |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK` | Keep playing in the background |
| `MODIFY_AUDIO_SETTINGS` | Equalizer / bass boost |
| `WAKE_LOCK` | Keep the CPU awake during playback |
| `BLUETOOTH_CONNECT` (Android 12+) | Read the active codec and the headset's battery. Optional: asked once, only when a Bluetooth device is actually connected, and the app works fully if declined |

No `INTERNET` permission is declared.
