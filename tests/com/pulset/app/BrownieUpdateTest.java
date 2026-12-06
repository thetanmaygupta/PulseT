package com.pulset.app;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Verifies the v1.2 ("Brownie") update:
 * <ul>
 *   <li>Dynamic (Album Art) default theme & live AccentListener across pages</li>
 *   <li>Round-trip JSON persistence of online liked songs & online playlists</li>
 *   <li>ReplayGain, BT/DAC auto-resume, Streaming quality, Cache clear, Backup/Restore</li>
 *   <li>v1.2 Brownie manifest, strings, Settings ABOUT & UpdateManager</li>
 * </ul>
 */
public class BrownieUpdateTest {

    private static final String ROOT = "/home/user/PulseT/";
    private static final String SRC = ROOT + "src/com/pulset/app/";

    private static String read(String p) throws IOException {
        return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
    }

    private static String code(String p) throws IOException {
        String s = read(p);
        s = s.replaceAll("(?s)/\\*.*?\\*/", "");
        return s.replaceAll("(?m)//.*$", "");
    }

    // ------------------------------------------------------------------ Req 1: Dynamic theme

    @Test public void dynamicAlbumArtIsDefaultAndListenersRegistered() throws Exception {
        String accent = code(SRC + "AccentManager.java");
        assertTrue("Default mode is MODE_ALBUM_ART",
                accent.contains("getInt(KEY_MODE, MODE_ALBUM_ART)"));
        assertTrue("Fallback amber is #F5A623",
                accent.contains("0xFFF5A623"));
        assertTrue("AccentListener API exists",
                accent.contains("interface AccentListener")
                        && accent.contains("addListener(")
                        && accent.contains("removeListener(")
                        && accent.contains("publishAlbumArtAccent(Context"));

        for (String page : new String[]{
                "BrowsePage.java", "AlbumPage.java", "ArtistPage.java",
                "SettingsPage.java", "MainActivity.java"}) {
            String c = code(SRC + page);
            assertTrue(page + " registers AccentManager listener",
                    c.contains("AccentManager.addListener("));
            assertTrue(page + " unregisters AccentManager listener",
                    c.contains("AccentManager.removeListener("));
        }

        String hub = code(SRC + "OnlineHubView.java");
        assertTrue("Updated search hint", hub.contains("Search songs, albums, artists..."));
        assertFalse("Old YouTube Music search hint removed",
                hub.contains("Search YouTube Music..."));

        String track = code(SRC + "Track.java");
        assertFalse("Track.fromUri no longer falls back to YouTube Music",
                track.contains("\"YouTube Music\""));

        String mini = code(SRC + "MiniPlayer.java");
        assertTrue("MiniPlayer guards against YouTube Music fallback title",
                mini.contains("safeTitle(") && mini.contains("\"Online Track\""));
        assertFalse("MiniPlayer loading tint uses AccentManager instead of hardcoded amber",
                mini.contains("0xFFF5A623"));

        String browse = code(SRC + "BrowsePage.java");
        assertTrue("BrowsePage stores online section headers and updates accent dynamically",
                browse.contains("onlineSectionHeaders")
                        && browse.contains("applyOnlineSectionHeaderAccent("));
        assertTrue("OnlineHubView stores all four section header TextViews",
                hub.contains("onlinePlaylistsHeader")
                        && hub.contains("topTrendingHeader")
                        && hub.contains("topAlbumsHeader")
                        && hub.contains("musicForYouHeader")
                        && hub.contains("sectionHeaders()"));
    }

    @Test public void dmcaSafeCleanupRemovesUnusedPremiumAndAdListsContracts() throws Exception {
        String settings = read(SRC + "SettingsPage.java");
        assertFalse("Removed unused YouTube Music Premium row and sign-in WebView dialog",
                settings.contains("YouTube Music Premium")
                        || settings.contains("showYtmPremiumDialog"));
        assertTrue("External Stream Source kept and defaulted to Off (Default)",
                settings.contains("External Stream Source")
                        && code(SRC + "Prefs.java").contains("\"Off (Default)\""));

        String eng = code(SRC + "WebAudioEngine.java");
        assertFalse("Removed hardcoded ad-domain filter lists from WebAudioEngine",
                eng.contains("isAdRequestUrl")
                        || eng.contains("doubleclick.net")
                        || eng.contains("googlesyndication.com")
                        || eng.contains("googleadservices.com"));

        String main = code(SRC + "MainActivity.java");
        assertFalse("MainActivity & SongInfoSheet omit YouTube brand strings",
                main.contains("YouTube Music") || main.contains("m.youtube.com"));

        String readme = read(ROOT + "README.md");
        assertTrue("README includes GPL-3.0, non-affiliation, and no-media-hosting disclaimer",
                readme.contains("GPL-3.0")
                        && readme.toLowerCase().contains("not** affiliated")
                        && readme.toLowerCase().contains("does **not** host"));
    }

    @Test public void notificationCloseButtonAndStopAppContracts() throws Exception {
        String svc = code(SRC + "PlayerService.java");
        assertTrue("PlayerService adds Like (1st) + Close (2nd) CustomActions and stops app cleanly",
                svc.contains("ACTION_CLOSE")
                        && svc.contains("\"com.pulset.app.ACTION_TOGGLE_LIKE\"")
                        && svc.contains("\"com.pulset.app.ACTION_CLOSE_APP\"")
                        && svc.contains("PlaybackState.CustomAction.Builder(")
                        && svc.contains("stateBuilder.addCustomAction(likeAction)")
                        && svc.contains("stateBuilder.addCustomAction(closeAction)")
                        && svc.indexOf("stateBuilder.addCustomAction(likeAction)")
                                < svc.indexOf("stateBuilder.addCustomAction(closeAction)")
                        && svc.contains("onCustomAction(String action, Bundle extras)")
                        && svc.contains("toggleCurrentTrackLike()")
                        && svc.contains("CLOSE_FADE_MS = 30")
                        && svc.contains("session.setActive(false)")
                        && svc.contains("R.drawable.ic_close")
                        && svc.contains("R.drawable.ic_heart_filled")
                        && svc.contains("R.drawable.ic_heart_outline")
                        && svc.contains("\"Close\"")
                        && svc.contains("closeAppAndStopService()")
                        && svc.contains("WebAudioEngine.stop()")
                        && svc.contains("stopForeground(true)")
                        && svc.contains("stopSelf()")
                        && svc.contains("finishAndRemoveTask()"));

        String icClose = read(ROOT + "res/drawable/ic_close.xml");
        assertTrue("ic_close is a crisp 24dp white filled vector X",
                icClose.contains("android:width=\"24dp\"")
                        && icClose.contains("android:height=\"24dp\"")
                        && icClose.contains("android:fillColor=\"#FFFFFF\"")
                        && icClose.contains("M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z"));

        assertTrue("ic_heart_outline exists for unliked notification state",
                new java.io.File(ROOT + "res/drawable/ic_heart_outline.xml").isFile());
    }

    @Test public void webAudioEngineStartupRampAndPauseFadeContracts() throws Exception {
        String eng = code(SRC + "WebAudioEngine.java");
        assertTrue("WebAudioEngine keeps AAudioStream warm across skips, unmutes immediately on !v.paused without mute-hold, and ramps via 40-step quadratic ease-in",
                eng.contains("SKIP_DEBOUNCE_MS = 180L")
                        && eng.contains("skipHandler()")
                        && eng.contains("attachHost(ViewGroup host)")
                        && eng.contains("ENSURE_WARM_AUDIO_JS")
                        && eng.contains("__ptKeepAliveCtx")
                        && eng.contains("createConstantSource")
                        && eng.contains("0.00005")
                        && eng.contains("FADE_OUT_JS")
                        && eng.contains("final boolean wasPlaying = realVideoPlaying;")
                        && !eng.contains("createMediaElementSource")
                        && !eng.contains("didInitialRewindForReq")
                        && !eng.contains("posMs >= 50L")
                        && !eng.contains("v.currentTime>=0.05")
                        && !eng.contains("v.currentTime>=0.08")
                        && !eng.contains("if(isVideo(m))")
                        && !eng.contains("return noContentResponse()")
                        && eng.contains("LOG_TAG = \"PulseT-WebAudio\"")
                        && eng.contains("loadTrack")
                        && eng.contains("onPageFinished")
                        && eng.contains("videoPlaying")
                        && eng.contains("streamDetected")
                        && eng.contains("setWebViewAudioMuted(WebView wv, boolean muted)")
                        && eng.contains("WebView.class.getMethod(\"setAudioMuted\", boolean.class)")
                        && eng.contains("setWebViewAudioMuted(sharedWebView, true)")
                        && eng.contains("setWebViewAudioMuted(wv, true)")
                        && eng.contains("setWebViewAudioMuted(sharedWebView, false)")
                        && eng.contains("SKIP_FADE_MS = 50L")
                        && eng.contains("SKIP_TEARDOWN_DELAY_MS = 70L")
                        && eng.contains("pageLoadedForCurrentReq")
                        && eng.contains("isPlayingNow && !endedFired")
                        && eng.contains("onVisibilityChanged(View changedView, int visibility)")
                        && eng.contains("super.onVisibilityChanged(changedView, View.VISIBLE)")
                        && eng.contains("\"setAudioMuted=\" + muted")
                        && eng.contains("step/40.0")
                        && eng.contains("t*t*tgt")
                        && eng.contains("step>=40")
                        && eng.contains("},10);")
                        && eng.contains("getLinkDownstreamBandwidthKbps()")
                        && !WebAudioEngine.shouldFilterLowBitratePreChunk(
                                "https://media.example.com/videoplayback?itag=249",
                                Prefs.QUALITY_AUTO, 1200, false, true)
                        && !WebAudioEngine.shouldFilterLowBitratePreChunk(
                                "https://media.example.com/videoplayback?itag=250",
                                Prefs.QUALITY_AUTO, 0, true, false)
                        && !WebAudioEngine.shouldFilterLowBitratePreChunk(
                                "https://media.example.com/videoplayback?itag=139",
                                Prefs.QUALITY_HIGH, 5000, true, false)
                        && !WebAudioEngine.shouldFilterLowBitratePreChunk(
                                "https://media.example.com/videoplayback?itag=249",
                                Prefs.QUALITY_AUTO, 400, false, true)
                        && !WebAudioEngine.shouldFilterLowBitratePreChunk(
                                "https://media.example.com/videoplayback?itag=250",
                                Prefs.QUALITY_DATA_SAVER, 5000, true, false)
                        && !WebAudioEngine.shouldFilterLowBitratePreChunk(
                                "https://media.example.com/videoplayback?itag=251",
                                Prefs.QUALITY_AUTO, 5000, true, false)
                        && WebAudioEngine.computeLoadTimeoutMs(1200) == 12_000L
                        && WebAudioEngine.computeLoadTimeoutMs(400) == 22_000L
                        && eng.contains("class BackgroundWebView extends WebView")
                        && eng.contains("onWindowVisibilityChanged(int visibility)")
                        && eng.contains("super.onWindowVisibilityChanged(View.VISIBLE)")
                        && eng.contains("keepAliveOnBackground()")
                        && eng.contains("TYPE_APPLICATION_OVERLAY")
                        && eng.contains("setBackgroundColor(0x00000000)")
                        && eng.contains("v.duration>5&&v.currentTime>=v.duration-1.5")
                        && eng.contains("fonts.googleapis.com")
                        && WebAudioEngine.isBlockedAssetUrl("https://cdn.example.com/vi/abc/hqdefault.jpg")
                        && WebAudioEngine.isBlockedAssetUrl("https://fonts.googleapis.com/css2?family=Roboto")
                        && eng.contains("},250);")
                        && eng.contains("removeCallbacks(loadRunnable)"));

        String main = code(SRC + "MainActivity.java");
        assertTrue("MainActivity attaches WebAudioEngine host to R.id.webAudioHost and keeps it alive on pause/stop",
                main.contains("WebAudioEngine.attachHost(webHost)")
                        && main.contains("WebAudioEngine.keepAliveOnBackground()")
                        && main.contains("wv.onResume()")
                        && main.contains("wv.resumeTimers()"));
    }

    @Test public void softStartAndOnboardingNpeGuardContracts() throws Exception {
        String svc = code(SRC + "PlayerService.java");
        assertTrue("PlayerService protects 60ms soft-start ramp with isSoftStarting and targetVolume",
                svc.contains("private volatile boolean isSoftStarting = false;")
                        && svc.contains("private volatile float targetVolume = 1.0f;")
                        && svc.contains("if (isSoftStarting) return;"));

        String onb = code(SRC + "OnboardingActivity.java");
        assertTrue("OnboardingActivity guards permission and activity result callbacks against null Intent/extras",
                onb.contains("if (p == null || res == null")
                        && onb.contains("if (data != null && data.getExtras() != null)")
                        && onb.contains("if (btnMediaPerm == null || btnNotifPerm == null) return;"));

        String main = code(SRC + "MainActivity.java");
        assertTrue("MainActivity.onActivityResult guards against null Intent/extras",
                main.contains("if (data != null && data.getExtras() != null)"));
    }

    @Test public void saveDebugLogsAndProfileSpacingContracts() throws Exception {
        String settings = code(SRC + "SettingsPage.java");
        String main = code(SRC + "MainActivity.java");
        String profileXml = read(ROOT + "res/layout/activity_profile.xml");
        String profileJava = code(SRC + "ProfilePage.java");

        assertTrue("Settings ABOUT has Save debug logs row and logcat ProcessBuilder",
                settings.contains("\"Save debug logs\"")
                        && settings.contains("\"Export diagnostic playback & network logs\"")
                        && settings.contains("accentSub && \"Updates\".equals(title)")
                        && settings.contains("new ProcessBuilder(\"logcat\", \"-d\", \"-v\", \"time\").start()")
                        && settings.contains("R.drawable.ic_st_logs"));
        assertFalse("Settings Catalog Provider modal no longer mentions Audius",
                settings.toLowerCase().contains("audius"));
        assertTrue("Settings Catalog Provider modal describes built-in open catalog",
                settings.contains("Leave blank to use the built-in open catalog (or enter a custom JSON/REST endpoint)"));

        assertTrue("MainActivity launches ACTION_CREATE_DOCUMENT for PulseT_debug_log.txt and writes via ContentResolver",
                main.contains("Intent.ACTION_CREATE_DOCUMENT")
                        && main.contains("\"text/plain\"")
                        && main.contains("\"PulseT_debug_log.txt\"")
                        && main.contains("getContentResolver().openOutputStream("));

        assertFalse("Email row removed from activity_profile.xml",
                profileXml.contains("rowEmail") || profileXml.contains("\"Email\""));
        assertFalse("Email row removed from ProfilePage.java",
                profileJava.contains("rowEmail") || profileJava.contains("MAIL_TO"));
        assertTrue("Profile bottom padding tightened",
                profileXml.contains("android:paddingBottom=\"24dp\""));
    }

    @Test public void equalizerViewFlipperAndAntiPopMediaPlayerContracts() throws Exception {
        String eqLayout = read(ROOT + "res/layout/activity_equalizer.xml");
        assertTrue("Equalizer layout uses ViewFlipper with Graphic, Tone & Output panels",
                eqLayout.contains("<ViewFlipper")
                        && eqLayout.contains("@+id/eqViewFlipper")
                        && eqLayout.contains("@+id/eqPanelGraphic")
                        && eqLayout.contains("@+id/eqPanelTone")
                        && eqLayout.contains("@+id/eqPanelOutput")
                        && eqLayout.contains("@+id/seekVirtualizer")
                        && eqLayout.contains("@+id/seekBalance")
                        && eqLayout.contains("@+id/knobLoudness")
                        && eqLayout.contains("@+id/eqHeadroomMeter")
                        && eqLayout.contains("@+id/pillRgOff")
                        && eqLayout.contains("@+id/pillRgTrack")
                        && eqLayout.contains("@+id/pillRgAlbum")
                        && eqLayout.contains("@+id/outputDeviceBadge"));

        String eq = code(SRC + "EqualizerPage.java");
        assertTrue("EqualizerPage switches ViewFlipper and wires Virtualizer/Balance/Loudness/ReplayGain",
                eq.contains("viewFlipper.setDisplayedChild(")
                        && eq.contains("\"Bass Boost\"")
                        && eq.contains("\"Treble Boost\"")
                        && eq.contains("\"Electronic\"")
                        && eq.contains("setEqVirtualizer(")
                        && eq.contains("setEqBalance(")
                        && eq.contains("setEqLoudnessGain(")
                        && eq.contains("OutputDevices.current(host)"));

        String svc = code(SRC + "PlayerService.java");
        assertTrue("PlayerService reuses MediaPlayer via reset(), attaches Virtualizer/LoudnessEnhancer, waits 35ms, and fades in 60ms",
                svc.contains("player.reset()")
                        && svc.contains("new Virtualizer(")
                        && svc.contains("new LoudnessEnhancer(")
                        && svc.contains("mp.setVolume(0.0f, 0.0f)")
                        && svc.contains("attachFx(mp.getAudioSessionId())")
                        && svc.contains("DSP_SETTLE_DELAY_MS = 35L")
                        && svc.contains("START_FADE_IN_MS = 60L")
                        && svc.contains("fadeInPlayerAfterStart(mp, requestId)"));
    }

    // ------------------------------------------------------------------ Req 2: Persistence

    @Test public void onlineLikedSongsAndPlaylistsRoundTripJsonPersistence() throws Exception {
        Track t1 = Track.online("brownieVid1", "Test Track One", "Test Artist One",
                "Test Album One", 200040L, "https://lh3.googleusercontent.com/cover1=w544",
                "MPREb_test_one");
        Track t2 = Track.online("brownieVid2", "Test Track Two", "Test Artist One",
                "Test Album Two", 230000L, "https://lh3.googleusercontent.com/cover2=w544",
                "MPREb_test_two");

        // 1. Round-trip online_liked_songs JSONArray
        ArrayList<Track> likedIn = new ArrayList<>();
        likedIn.add(t1);
        likedIn.add(t2);
        String likedJson = Playlists.onlineTracksToJson(likedIn);
        assertTrue(likedJson.contains("\"isOnline\":true"));
        assertTrue(likedJson.contains("\"videoId\":\"brownieVid1\""));
        assertTrue(likedJson.contains("\"albumBrowseId\":\"MPREb_test_one\""));

        ArrayList<Track> likedOut = Playlists.onlineTracksFromJson(likedJson);
        assertEquals(2, likedOut.size());
        assertEquals("brownieVid1", likedOut.get(0).videoId);
        assertEquals("Test Track One", likedOut.get(0).title);
        assertEquals("Test Artist One", likedOut.get(0).artist);
        assertEquals("Test Album One", likedOut.get(0).album);
        assertEquals(200040L, likedOut.get(0).durationMs);
        assertEquals("https://lh3.googleusercontent.com/cover1=w544", likedOut.get(0).artworkUrl);
        assertEquals("MPREb_test_one", likedOut.get(0).albumBrowseId);
        assertTrue(likedOut.get(0).isOnline);
        assertNotNull(Track.cachedByKey("yt:brownieVid1"));

        // 2. Round-trip online_playlists JSON (Online Liked Songs + custom online playlist)
        Playlists.Playlist likedPl = new Playlists.Playlist(Playlists.ONLINE_LIKED_NAME, true);
        likedPl.keys.add(t1.key());
        likedPl.onlineTracks.put(t1.key(), t1);

        Playlists.Playlist customPl = new Playlists.Playlist("Night Drive", true);
        customPl.keys.add(t2.key());
        customPl.onlineTracks.put(t2.key(), t2);

        ArrayList<Playlists.Playlist> listsIn = new ArrayList<>();
        listsIn.add(likedPl);
        listsIn.add(customPl);

        String playlistsJson = Playlists.toJson(listsIn);
        ArrayList<Playlists.Playlist> listsOut = Playlists.fromJson(playlistsJson, true);
        assertEquals(2, listsOut.size());
        assertEquals(Playlists.ONLINE_LIKED_NAME, listsOut.get(0).name);
        assertTrue(listsOut.get(0).isOnline);
        assertEquals(1, listsOut.get(0).onlineTracks.size());
        assertEquals("Test Track One", listsOut.get(0).onlineTracks.get(t1.key()).title);

        assertEquals("Night Drive", listsOut.get(1).name);
        assertTrue(listsOut.get(1).isOnline);
        assertEquals(1, listsOut.get(1).onlineTracks.size());
        Track restoredCustom = listsOut.get(1).onlineTracks.get(t2.key());
        assertNotNull(restoredCustom);
        assertEquals("Test Track Two", restoredCustom.title);
        assertEquals("MPREb_test_two", restoredCustom.albumBrowseId);
        assertTrue(restoredCustom.isOnline);

        // 3. Verify Playlists persists both keys with commit() and warmOnlineCache on startup
        String plCode = code(SRC + "Playlists.java");
        assertTrue("Persists KEY_ONLINE", plCode.contains("KEY_ONLINE = \"online_playlists\""));
        assertTrue("Persists KEY_ONLINE_LIKED",
                plCode.contains("KEY_ONLINE_LIKED = \"online_liked_songs\""));
        assertTrue("Commits online state synchronously", plCode.contains(".commit()"));
        assertTrue("MainActivity warms online cache at startup",
                code(SRC + "MainActivity.java").contains("Playlists.warmOnlineCache(this)"));
    }

    // ------------------------------------------------------------------ Req 3: Settings & Audio

    @Test public void replayGainParsingAndScalingWorkInPureJava() {
        assertEquals(-6.42f, ReplayGain.parseDb("-6.42 dB"), 0.001f);
        assertEquals(1.5f, ReplayGain.parseDb("+1.5 dB"), 0.001f);

        String vorbisHeader = "REPLAYGAIN_TRACK_GAIN=-5.25 dB\nREPLAYGAIN_ALBUM_GAIN=-3.10 dB";
        ReplayGain.GainTags tags = ReplayGain.parseFromHeaderBytes(
                vorbisHeader.getBytes(StandardCharsets.ISO_8859_1));
        assertTrue(tags.hasTrack);
        assertTrue(tags.hasAlbum);
        assertEquals(-5.25f, tags.trackGainDb, 0.001f);
        assertEquals(-3.10f, tags.albumGainDb, 0.001f);

        assertEquals(1.0f, ReplayGain.linearScale(0f), 0.001f);
        assertEquals(0.501f, ReplayGain.linearScale(-6.0f), 0.01f);
    }

    @Test public void settingsAndServiceIncludeNewFeatures() throws Exception {
        String settings = code(SRC + "SettingsPage.java");
        assertTrue(settings.contains("\"ReplayGain\""));
        assertTrue(settings.contains("\"Resume on Bluetooth / DAC connect\""));
        assertTrue(settings.contains("\"ONLINE & STORAGE\""));
        assertTrue(settings.contains("\"Streaming quality\""));
        assertTrue(settings.contains("\"Clear lyrics & artwork cache\""));
        assertTrue(settings.contains("getCacheDir()"));
        assertTrue(settings.contains("\"BACKUP & RESTORE\""));
        assertTrue(settings.contains("\"Export backup (.json)\""));
        assertTrue(settings.contains("\"Import backup (.json)\""));

        assertEquals("0 KB", SettingsPage.formatCacheSize(0));
        assertEquals("42 KB", SettingsPage.formatCacheSize(42 * 1024L));
        assertEquals("2.5 MB", SettingsPage.formatCacheSize((long) (2.5 * 1024 * 1024)));

        String svc = code(SRC + "PlayerService.java");
        assertTrue(svc.contains("AudioDeviceCallback"));
        assertTrue(svc.contains("resumeOnBtDac()"));
        assertTrue(svc.contains("setReplayGainMode("));
        assertTrue(svc.contains("WebAudioEngine.setStreamQuality("));

        String backup = code(SRC + "BackupManager.java");
        assertTrue(backup.contains("PulseT_backup.json"));
        assertTrue(backup.contains("\"local_playlists\""));
        assertTrue(backup.contains("\"online_playlists\""));
        assertTrue(backup.contains("\"online_liked_songs\""));
        assertTrue(backup.contains("\"eq\""));
        assertTrue(backup.contains("\"settings\""));
    }

    // ------------------------------------------------------------------ Req 4: Version v1.2 Brownie

    @Test public void versionIsBumpedToV12Brownie() throws Exception {
        String man = read(ROOT + "AndroidManifest.xml");
        assertTrue(man.contains("android:versionCode=\"23\""));
        assertTrue(man.contains("android:versionName=\"1.2\""));

        String strings = read(ROOT + "res/values/strings.xml");
        assertTrue(strings.contains("<string name=\"edition\">Brownie</string>"));
        assertTrue(strings.contains("<string name=\"codename\">Brownie</string>"));
        
        assertTrue("badges/release.png exists",
                new java.io.File(ROOT + "badges/release.png").isFile());

        assertFalse("v1.2 is not newer than v1.2",
                UpdateManager.isNewerVersion("v1.2", "1.2"));
        assertFalse("v1.1 is not newer than 1.2",
                UpdateManager.isNewerVersion("v1.1", "1.2"));
        assertTrue("v1.3 is newer than 1.2",
                UpdateManager.isNewerVersion("v1.3", "1.2"));
    }

    // ------------------------------------------------------------------ Req 5: Opus 128, Sleep, Lyrics, Online Playlists, Swipe

    @Test public void opus128PreferredTelemetryAndCodecHint() throws Exception {
        WebAudioEngine.FormatInfo opus = WebAudioEngine.detectMediaFormat(
                "https://media.example.com/videoplayback?expire=1&itag=251&mime=audio%2Fwebm");
        assertNotNull(opus);
        assertEquals("OPUS", opus.codec);
        assertEquals(48000, opus.sampleRateHz);
        assertEquals(128, opus.bitrateKbps);

        Track t = Track.online("opus251", "Test Track One", "Test Artist One", "Test Album",
                243000L, "", "");
        t.streamCodec = opus.codec;
        t.streamSampleRateHz = opus.sampleRateHz;
        t.streamBitrateKbps = opus.bitrateKbps;
        AudioInfo info = AudioInfo.fromOnlineTrack(t);
        assertEquals("OPUS \u00B7 48 KHZ \u00B7 128 KBPS", info.onlineQualityLine());
        assertEquals("OPUS", info.formatLabel());
        assertEquals("48 kHz", info.sampleRateLabel());
        assertEquals("128 kbps", info.bitrateLabel());

        String eng = code(SRC + "WebAudioEngine.java");
        assertTrue("WebAudioEngine injects MediaSource.isTypeSupported Opus preference hint",
                eng.contains("OPUS_PREFERENCE_HINT_JS")
                        && eng.contains("MediaSource")
                        && eng.contains("isTypeSupported"));
    }

    @Test public void sleepTimerManagerAndFiveSecondFadeContracts() throws Exception {
        assertEquals(5000L, SleepTimerManager.FADE_WINDOW_MS);
        assertEquals("End of current track", SleepTimerManager.formatCountdown(-1L));
        assertEquals("Off", SleepTimerManager.formatCountdown(0L));
        assertTrue(SleepTimerManager.isActive(-1L));
        assertFalse(SleepTimerManager.isActive(0L));

        String svc = code(SRC + "PlayerService.java");
        assertTrue("PlayerService uses 5000ms sleep fade",
                svc.contains("SLEEP_FADE_MS = 5000"));

        String mgr = code(SRC + "SleepTimerManager.java");
        assertTrue("Dark OLED #141419 sheet with 15/30/45/60/End of current track/Off",
                mgr.contains("0xFF141419")
                        && mgr.contains("15, 30, 45, 60")
                        && mgr.contains("\"End of current track\"")
                        && mgr.contains("\"Off\""));

        String main = code(SRC + "MainActivity.java");
        assertTrue("MainActivity wires btnSleep and SleepTimerManager",
                main.contains("btnSleep") && main.contains("SleepTimerManager."));
    }

    @Test public void timeSyncedLyricsParsingSeekingAndCacheContracts() throws Exception {
        String sampleLrc = "[ti:Test]\n[00:10.50]First line\n[00:22.00][01:05.25]Chorus line\n";
        java.util.List<LyricsManager.Line> lines = LyricsManager.parseLrc(sampleLrc);
        assertEquals(3, lines.size());
        assertEquals(10_500L, lines.get(0).timeMs);
        assertEquals("First line", lines.get(0).text);
        assertEquals(22_000L, lines.get(1).timeMs);
        assertEquals(65_250L, lines.get(2).timeMs);

        assertEquals(0, LyricsManager.findActiveIndex(lines, 12_000L));
        assertEquals(1, LyricsManager.findActiveIndex(lines, 25_000L));
        assertEquals(2, LyricsManager.findActiveIndex(lines, 66_000L));

        String url = LyricsManager.buildLrclibUrl("Test Track One", "Test Artist One", 200040L);
        assertTrue(url.startsWith("https://lrclib.net/api/get?track_name="));
        assertTrue(url.contains("&artist_name="));
        assertTrue(url.contains("&duration=200"));

        String lyr = read(SRC + "LyricsManager.java");
        assertTrue("LyricsManager uses PulseT/1.2 UA and getCacheDir/lyrics cache",
                lyr.contains("\"PulseT/1.2\"")
                        && lyr.contains("\"lyrics\"")
                        && lyr.contains("getCacheDir()")
                        && lyr.contains("readSidecarLrc("));

        String main = code(SRC + "MainActivity.java");
        assertTrue("Now Playing toggles lyrics crossfade and seek-on-line-tap",
                main.contains("toggleLyricsMode()")
                        && main.contains("lyricsPanel")
                        && main.contains("seekToAndSave(line.timeMs)"));
    }

    @Test public void onlinePlaylistsRenameDeleteAndProtectedLikedContracts() throws Exception {
        String pl = code(SRC + "Playlists.java");
        assertTrue("Playlists exposes renameOnline, deleteOnline, clearOnlineLiked",
                pl.contains("renameOnline(Context ctx, String from, String to)")
                        && pl.contains("deleteOnline(Context ctx, String playlistName)")
                        && pl.contains("clearOnlineLiked(Context ctx)"));

        String hub = code(SRC + "OnlineHubView.java");
        assertTrue("OnlineHubView cards expose ... menu and long-press for rename/delete/clear",
                hub.contains("setOnLongClickListener")
                        && hub.contains("R.drawable.ic_more_vert")
                        && hub.contains("\"Rename playlist\"")
                        && hub.contains("\"Delete playlist\"")
                        && hub.contains("\"Clear liked songs\""));

        String album = code(SRC + "AlbumPage.java");
        assertTrue("AlbumPage exposes top-right menu on online playlists",
                album.contains("showOnlinePlaylistOptionsSheet(")
                        && album.contains("R.drawable.ic_more_vert"));
    }

    @Test public void swipeLagEliminationHardwareLayerAndAsyncPaletteContracts() throws Exception {
        String g = code(SRC + "ArtGestures.java");
        assertTrue("Enables LAYER_TYPE_HARDWARE during horizontal drag and clears on springBack",
                g.contains("card.setLayerType(View.LAYER_TYPE_HARDWARE, null)")
                        && g.contains("card.setLayerType(View.LAYER_TYPE_NONE, null)"));

        String cce = code(SRC + "CoverColorExtractor.java");
        assertTrue("CoverColorExtractor creates a temporary 128x128 copy and caches in LruCache on ExecutorService",
                cce.contains("PALETTE_SIZE = 128")
                        && cce.contains("createScaledBitmap(art, PALETTE_SIZE, PALETTE_SIZE, true)")
                        && cce.contains("LruCache<String, Integer>")
                        && cce.contains("ExecutorService"));

        String main = code(SRC + "MainActivity.java");
        assertTrue("MainActivity decodes and extracts palette off UI thread and prewarms neighbours",
                main.contains("CoverColorExtractor.submit(")
                        && main.contains("prewarmAdjacentArtwork("));
    }

    @Test public void crispFullResolutionLocalArtworkContracts() throws Exception {
        String helper = code(SRC + "AlbumArtHelper.java");
        assertTrue("full() extracts embedded art at inSampleSize = 1 and falls back to 1024x1024 loadThumbnail",
                helper.contains("decodeBytes(data, 1)")
                        && helper.contains("Size(1024, 1024)")
                        && helper.contains("loadThumbnail")
                        && helper.contains("LruCache<String, Bitmap> FULL"));

        String album = code(SRC + "AlbumPage.java");
        assertTrue("AlbumPage loads crisp full-res local cover art via AlbumArtHelper.full",
                album.contains("AlbumArtHelper.full(host, t)"));
    }

    @Test public void opusJsShimAndMetadataContracts() throws Exception {
        String web = code(SRC + "WebAudioEngine.java");
        assertTrue("JS shim wraps both MediaSource.isTypeSupported and HTMLMediaElement.prototype.canPlayType",
                web.contains("MediaSource")
                        && web.contains("isTypeSupported")
                        && web.contains("HTMLMediaElement.prototype.canPlayType")
                        && web.contains("audio/mp4")
                        && web.contains("mp4a")
                        && web.contains("audio/webm")
                        && web.contains("opus")
                        && web.contains("probably"));
    }

    @Test public void nowPlayingShuffleButtonContracts() throws Exception {
        String xml = read(ROOT + "res/layout/activity_main.xml");
        assertTrue("activity_main.xml places btnShuffle/imgShuffle with ic_shuffle between btnNext and btnRepeat",
                xml.contains("@+id/btnShuffle")
                        && xml.contains("@+id/imgShuffle")
                        && xml.contains("@drawable/ic_shuffle")
                        && xml.indexOf("@+id/btnNext") < xml.indexOf("@+id/btnShuffle")
                        && xml.indexOf("@+id/btnShuffle") < xml.indexOf("@+id/btnRepeat"));

        String main = code(SRC + "MainActivity.java");
        assertTrue("MainActivity toggles shuffleRemaining and tints imgShuffle with live accent in renderFlags",
                main.contains("R.id.btnShuffle")
                        && main.contains("R.id.imgShuffle")
                        && main.contains("service.shuffleRemaining(!service.isShuffle())")
                        && main.contains("imgShuffle.setColorFilter(shuf ? accent : ThemeManager.text2(this))"));
    }

    @Test public void lrclibCleanTitlePrimaryArtistAndThreeStepFallbackContracts() {
        assertEquals("Test Track One",
                LyricsManager.cleanTitle("Test Track One (From \"Test Movie\") (Official Video) [4K]"));
        assertEquals("Test Track Two",
                LyricsManager.cleanTitle("Test Track Two - From \"Test Soundtrack\" (Lyrical)"));
        assertEquals("Test Track Three",
                LyricsManager.cleanTitle("Test Track Three (Remix) [Slowed + Reverb]"));
        assertEquals("Test Artist One",
                LyricsManager.primaryArtist("Test Artist One, Test Artist Two & Test Artist Three"));
        assertEquals("Test Singer A",
                LyricsManager.primaryArtist("Test Singer A feat. Test Singer B"));
        assertEquals("Test Singer C",
                LyricsManager.primaryArtist("Test Singer C ft. Test Singer D"));

        String getUrl = LyricsManager.buildLrclibUrl("Test Track One", "Test Artist One", 268000L);
        String trackSearchUrl = LyricsManager.buildLrclibSearchTrackUrl("Test Track One", "Test Artist One");
        String broadSearchUrl = LyricsManager.buildLrclibSearchQueryUrl("Test Track One Test Artist One");
        assertTrue(getUrl.contains("/api/get?track_name=Test+Track+One&artist_name=Test+Artist+One&duration=268"));
        assertTrue(trackSearchUrl.contains("/api/search?track_name=Test+Track+One&artist_name=Test+Artist+One"));
        assertTrue(broadSearchUrl.contains("/api/search?q=Test+Track+One+Test+Artist+One"));

        String sampleArr = "["
                + "{\"trackName\":\"Test Track One\",\"duration\":260,\"plainLyrics\":\"Plain only\"},"
                + "{\"trackName\":\"Test Track One\",\"duration\":268,\"syncedLyrics\":\"[00:10.00] First synced line\"}"
                + "]";
        org.json.JSONObject best = LyricsManager.pickBestSearchMatch(sampleArr, 268000L);
        assertNotNull(best);
        assertTrue(best.optString("syncedLyrics").contains("First synced line"));
    }

    @Test public void material3UpdateCardAndWavyDownloaderContracts() throws Exception {
        String rawRelease = "{"
                + "\"tag_name\":\"v1.2\","
                + "\"name\":\"PulseT v1.2\","
                + "\"html_url\":\"https://github.com/thetanmaygupta/PulseT/releases/tag/v1.2\","
                + "\"body\":\"### What's New\\n- Crisp artwork\\n- Opus 48 kHz\\n\\n| File | Size |\\n|---|---|\\n| PulseT.apk | 750 KB |\\n\\n### Installation\\n- Download APK\","
                + "\"assets\":[{\"name\":\"PulseT_v1.2.apk\",\"size\":768000,"
                + "\"browser_download_url\":\"https://github.com/thetanmaygupta/PulseT/releases/download/v1.2/PulseT_v1.2.apk\"}]"
                + "}";
        UpdateManager.ReleaseInfo parsed = UpdateManager.parseReleaseJson(rawRelease);
        assertEquals("v1.2", parsed.tagName);
        assertEquals(768000L, parsed.apkSize);
        assertTrue(parsed.apkUrl.endsWith("PulseT_v1.2.apk"));

        String notes = UpdateManager.formatReleaseNotes(parsed.body);
        assertTrue(notes.contains("\u2022 Crisp artwork"));
        assertTrue(notes.contains("\u2022 Opus 48 kHz"));
        assertFalse("markdown table rows are filtered", notes.contains("PulseT.apk"));
        assertFalse("installation section is filtered", notes.contains("Download APK"));

        String um = code(SRC + "UpdateManager.java");
        assertTrue("Material 3 card geometry, wavy progress view, and Brownie up-to-date state",
                um.contains("dp(activity, 28)")
                        && um.contains("0xFF1B1C22")
                        && um.contains("0xFF131419")
                        && um.contains("0xFF282932")
                        && um.contains("dp(activity, 180)")
                        && um.contains("WavyProgressView")
                        && um.contains("Downloading...")
                        && um.contains("Don't remind")
                        && um.contains("KEY_DISMISSED_TAG")
                        && um.contains("PulseT v1.2 (Brownie)")
                        && um.contains("primaryBtn.setVisibility(updateAvailable ? View.VISIBLE : View.GONE)")
                        && !um.contains("Reinstall "));

        String prof = code(SRC + "ProfilePage.java");
        assertTrue("ProfilePage version footer opens update dialog",
                prof.contains("UpdateManager.openUpdateDialog(host)"));
    }

    @Test public void onboardingPermissionGateAndBrownieFeaturesContracts() throws Exception {
        String onb = code(SRC + "OnboardingActivity.java");
        assertTrue("Page 2 gates Next and forward swipes on both permissions",
                onb.contains("canProceedFromPermissions()")
                        && onb.contains("btnNext.setEnabled(enabled)")
                        && onb.contains("0.38f")
                        && onb.contains("dispatchTouchEvent")
                        && onb.contains("hasMedia() && hasNotif()"));
    }

    @Test public void defaultRepeatAllAndSafBackupAndExpandedYtmContracts() throws Exception {
        String prefs = code(SRC + "Prefs.java");
        String svc = code(SRC + "PlayerService.java");
        String main = code(SRC + "MainActivity.java");
        assertTrue("Default repeat mode is REPEAT_ALL (1)",
                prefs.contains("sp.getInt(\"repeat\", PlayerService.REPEAT_ALL)")
                        && svc.contains("REPEAT_ALL = 1")
                        && svc.contains("repeat = REPEAT_ALL")
                        && main.contains("new Prefs(this).repeat()"));

        String backup = code(SRC + "BackupManager.java");
        String settings = code(SRC + "SettingsPage.java");
        assertTrue("SAF CREATE_DOCUMENT / OPEN_DOCUMENT wired for backup export/import",
                main.contains("Intent.ACTION_CREATE_DOCUMENT")
                        && main.contains("Intent.ACTION_OPEN_DOCUMENT")
                        && backup.contains("exportToUri(Context ctx, Uri uri)")
                        && backup.contains("importFromUri(Context ctx, Uri uri)")
                        && settings.contains("launchExportBackupPicker()")
                        && settings.contains("launchImportBackupPicker()"));

        String catalog = code(SRC + "OnlineCatalogClient.java");
        assertTrue("TOP TRENDING uses unauthenticated WEB_REMIX InnerTube + learned/regional languages up to 50 tracks",
                catalog.contains("INNERTUBE_CLIENT_NAME = \"WEB_REMIX\"")
                        && catalog.contains("DEFAULT_HL = \"en\"")
                        && catalog.contains("DEFAULT_GL = \"IN\"")
                        && catalog.contains("fetchVisitorDataIfNeeded()")
                        && catalog.contains("MUSIC_VIDEO_TYPE_ATV")
                        && catalog.contains("out.size() < 50"));
        assertTrue("MUSIC FOR YOU fetches 40 seeded from up to 3 distinct artists",
                catalog.contains("clean.size() >= 3")
                        && catalog.contains("merged.size() < 40")
                        && catalog.contains("seeds.size() >= 3"));
        assertTrue("Settings exposes Preferred Languages (Auto default) and Catalog Provider URL / Config row",
                settings.contains("\"Preferred Languages\"")
                        && settings.contains("showPreferredLanguagesDialog()")
                        && prefs.contains("Auto (Learned from listening)")
                        && prefs.contains("LANG_LISTEN_THRESHOLD_MS = 15_000L")
                        && settings.contains("\"Catalog Provider URL / Config\"")
                        && settings.contains("showCatalogProviderDialog()")
                        && prefs.contains("catalog_provider_url"));
        assertTrue("PlayerService tracks 15,000ms online listen & like language affinity",
                svc.contains("shouldRecordOnlineListenAffinity(")
                        && svc.contains("recordOnlineTrackAffinity(")
                        && svc.contains("LANG_LIKE_WEIGHT"));
        String gitignore = read(ROOT + ".gitignore");
        assertTrue(".gitignore excludes local personal provider config files",
                gitignore.contains("catalog-provider.local.json")
                        && gitignore.contains("*.local.json"));
    }

    @Test public void shortTeaserFilteringAndDurationMismatchGuardContracts() throws Exception {
        Track teaser19 = Track.online("t19", "Song Teaser", "Artist", "Album", 19_000L, "");
        Track teaser44 = Track.online("t44", "Song Promo", "Artist", "Album", 44_000L, "");
        Track farFull = Track.online("f260", "Song Live", "Artist", "Album", 260_000L, "");
        Track nearTol = Track.online("f198", "Song Radio", "Artist", "Album", 198_000L, "");
        Track exactTol = Track.online("f212", "Song Official", "Artist", "Album", 212_000L, "");

        List<Track> mixed = Arrays.asList(teaser19, farFull, teaser44, nearTol, exactTol);
        List<Track> filtered = OnlineCatalogClient.filterTeasers(mixed);
        assertEquals("short teasers under 75s excluded when full tracks (>120s) exist", 3, filtered.size());
        assertFalse(filtered.contains(teaser19));
        assertFalse(filtered.contains(teaser44));

        List<Track> ranked = OnlineCatalogClient.rankByExpectedDuration(mixed, 210_000L);
        assertEquals("closest match within +/-15s ranked first", exactTol, ranked.get(0));
        assertEquals("second closest within +/-15s ranked second", nearTol, ranked.get(1));
        assertEquals("farther full track ranked after +/-15s matches", farFull, ranked.get(2));
        assertEquals(exactTol, BrowsePage.selectBestOnlineTrack(mixed, 210_000L));
        assertEquals(3, BrowsePage.filterOnlineTeasers(mixed).size());

        List<Track> onlyShorts = Arrays.asList(teaser19, teaser44);
        assertEquals("does not drop all results if no full-length track exists",
                2, OnlineCatalogClient.filterTeasers(onlyShorts).size());

        assertTrue(PlayerService.isDurationMismatch(210_000L, 19_000L));
        assertTrue(PlayerService.isDurationMismatch(210_000L, 44_000L));
        assertTrue(PlayerService.isDurationMismatch(100_000L, 45_000L));
        assertFalse(PlayerService.isDurationMismatch(210_000L, 205_000L));
        assertFalse(PlayerService.isDurationMismatch(210_000L, 0L));
        assertFalse(PlayerService.isDurationMismatch(0L, 30_000L));

        assertTrue(PlayerService.canAutoAdvanceOnMismatch(0, 5));
        assertTrue(PlayerService.canAutoAdvanceOnMismatch(1, 5));
        assertTrue(PlayerService.canAutoAdvanceOnMismatch(2, 5));
        assertFalse("loop guard caps consecutive auto-advances at 3",
                PlayerService.canAutoAdvanceOnMismatch(3, 5));
        assertFalse("single-track queue does not loop",
                PlayerService.canAutoAdvanceOnMismatch(0, 1));

        String svc = code(SRC + "PlayerService.java");
        assertTrue("PlayerService checks expectedDurationMs vs actual durMs in webListener.onState",
                svc.contains("expectedDurationMs")
                        && svc.contains("consecutiveMismatchSkips")
                        && svc.contains("MAX_CONSECUTIVE_MISMATCH_SKIPS = 3")
                        && svc.contains("isDurationMismatch(expectedDurationMs, durMs)")
                        && svc.contains("advanceNextFromMismatch()"));

        String eng = code(SRC + "WebAudioEngine.java");
        assertFalse("WebAudioEngine does not inject ad-skip or fast-forward JS",
                eng.contains("ytp-ad-skip-button")
                        || eng.contains("ytp-skip-ad-button")
                        || eng.contains("ad-showing"));
    }
}
