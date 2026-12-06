package com.pulset.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Persisted player state: folder, queue, position, flags, EQ/speed/sleep settings. */
final class Prefs {
    private static final String NAME = "pulset";
    private final SharedPreferences sp;
    private final Context ctx;

    /**
     * @param ctx any Context. Must already be attached — never pass `this` from
     *            an Activity's field initializer or constructor, because a
     *            Context's base is not attached until after super.onCreate().
     *            See the guard below, which turns that mistake into a clear
     *            message instead of an NPE from inside getApplicationContext().
     */
    Prefs(Context ctx) {
        if (ctx == null) {
            throw new IllegalArgumentException(
                    "Prefs(): context is null — construct Prefs in onCreate(), not a field initializer");
        }
        Context app = ctx.getApplicationContext();
        if (app == null) {
            // This is exactly the crash that shipped in 3.1: a field initializer
            // ran before attachBaseContext, so getApplicationContext() was null.
            throw new IllegalStateException(
                    "Prefs(): context is not attached yet — construct Prefs in onCreate() "
                            + "after super.onCreate(), never in a field initializer or constructor");
        }
        this.ctx = app;
        sp = app.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    String folderUri() { return sp.getString("folder_uri", null); }
    String folderName() { return sp.getString("folder_name", ""); }

    void setFolder(String uri, String name) {
        sp.edit().putString("folder_uri", uri).putString("folder_name", name).apply();
    }

    String queue() { return sp.getString("queue", ""); }
    int index() { return sp.getInt("index", 0); }
    long position() { return sp.getLong("position", 0); }
    boolean shuffle() { return sp.getBoolean("shuffle", false); }
    int repeat() { return sp.getInt("repeat", PlayerService.REPEAT_ALL); }

    void saveState(String queue, String titles, int index, long position,
                   boolean shuffle, int repeat) {
        sp.edit()
                .putString("queue", queue)
                .putInt("index", index)
                .putLong("position", position)
                .putBoolean("shuffle", shuffle)
                .putInt("repeat", repeat)
                .apply();
    }

    void saveFlags(boolean shuffle, int repeat) {
        sp.edit().putBoolean("shuffle", shuffle).putInt("repeat", repeat).apply();
    }

    long savedPositionFor(String key) {
        String k = sp.getString("pos_key", "");
        return k.equals(key) ? sp.getLong("pos_value", 0) : 0;
    }

    void savePosition(String key, long pos) {
        sp.edit().putString("pos_key", key).putLong("pos_value", pos).apply();
    }

    // ---- FX settings ----
    float speed() { return sp.getFloat("speed", 1f); }
    void setSpeed(float v) { sp.edit().putFloat("speed", v).apply(); }

    int crossfadeSec() { return sp.getInt("crossfade", 0); }
    void setCrossfade(int sec) { sp.edit().putInt("crossfade", sec).apply(); }

    boolean skipSilence() { return sp.getBoolean("skip_silence", false); }
    void setSkipSilence(boolean b) { sp.edit().putBoolean("skip_silence", b).apply(); }

    boolean audioCanvas() { return sp.getBoolean("audio_canvas", false); }
    void setAudioCanvas(boolean b) { sp.edit().putBoolean("audio_canvas", b).apply(); }

    /**
     * On by default: the cover tint is part of the look now, and the switch is
     * there for anyone who wants a flat black background instead.
     */
    boolean dynamicTheme() { return sp.getBoolean("dynamic_theme", true); }
    void setDynamicTheme(boolean b) { sp.edit().putBoolean("dynamic_theme", b).apply(); }

    // equalizer: "0,0,0,0,0" band levels in dB (-12..12)
    String eqLevels() { return sp.getString("eq_levels", "0,0,0,0,0"); }
    void setEqLevels(String v) { sp.edit().putString("eq_levels", v).apply(); }

    boolean eqEnabled() { return sp.getBoolean("eq_enabled", false); }
    void setEqEnabled(boolean b) { sp.edit().putBoolean("eq_enabled", b).apply(); }

    String eqPreset() { return sp.getString("eq_preset", "Off"); }
    void setEqPreset(String p) { sp.edit().putString("eq_preset", p).apply(); }

    int bassBoost() { return sp.getInt("bass_boost", 0); }
    void setBassBoost(int v) { sp.edit().putInt("bass_boost", v).apply(); }

    /** Preamp in dB, -12..+12, applied on top of the band curve. */
    float eqPreamp() { return sp.getFloat("eq_preamp", 0f); }
    void setEqPreamp(float db) { sp.edit().putFloat("eq_preamp", db).apply(); }

    /** Rotary knobs 0..100 %. Bass drives BassBoost strength, treble lifts the last bands. */
    int eqBass() { return sp.getInt("eq_bass", 0); }
    void setEqBass(int v) { sp.edit().putInt("eq_bass", v).apply(); }

    int eqTreble() { return sp.getInt("eq_treble", 0); }
    void setEqTreble(int v) { sp.edit().putInt("eq_treble", v).apply(); }

    /** Limiter / compressor stage. Off by default; it colours the sound heavily. */
    boolean eqLimit() { return sp.getBoolean("eq_limit", false); }
    void setEqLimit(boolean b) { sp.edit().putBoolean("eq_limit", b).apply(); }

    /** Which of the three EQ modes is showing: graphic · tone · limit. */
    String eqMode() { return sp.getString("eq_mode", "graphic"); }
    void setEqMode(String m) { sp.edit().putString("eq_mode", m).apply(); }

    /** Stereo width / Virtualizer strength, 0..100 %. */
    int eqVirtualizer() { return Math.max(0, Math.min(100, sp.getInt("eq_virtualizer", 0))); }
    void setEqVirtualizer(int v) {
        sp.edit().putInt("eq_virtualizer", Math.max(0, Math.min(100, v))).apply();
    }

    /** Left/right channel balance, -100 (full left) .. 0 (center) .. +100 (full right). */
    int eqBalance() { return Math.max(-100, Math.min(100, sp.getInt("eq_balance", 0))); }
    void setEqBalance(int v) {
        sp.edit().putInt("eq_balance", Math.max(-100, Math.min(100, v))).apply();
    }

    /** LoudnessEnhancer gain percentage, 0..100 % (maps to 0..+12 dB). */
    int eqLoudnessGain() { return Math.max(0, Math.min(100, sp.getInt("eq_loudness_gain", 0))); }
    void setEqLoudnessGain(int v) {
        sp.edit().putInt("eq_loudness_gain", Math.max(0, Math.min(100, v))).apply();
    }

    String sortMode() { return sp.getString("sort", "title"); }
    void setSortMode(String m) { sp.edit().putString("sort", m).apply(); }

    // ---- library filters ----
    boolean hideShortClips() { return sp.getBoolean("hide_short", true); }
    void setHideShortClips(boolean b) { sp.edit().putBoolean("hide_short", b).apply(); }

    /** Range and granularity of the "Hide short clips" slider. */
    static final int CLIP_MIN_SEC = 15;
    static final int CLIP_MAX_SEC = 320;
    static final int CLIP_STEP_SEC = 5;

    /**
     * Clips shorter than this are hidden. Anything stored outside the slider's
     * range is clamped on the way out, so a value written by an older build (or
     * by hand) can never produce a limit the picker cannot show.
     */
    int minClipSeconds() {
        int s = sp.getInt("min_clip_sec", 45);
        return Math.max(CLIP_MIN_SEC, Math.min(CLIP_MAX_SEC, s));
    }
    void setMinClipSeconds(int s) { sp.edit().putInt("min_clip_sec", s).apply(); }

    // hideVideo / skipVoiceFormats lived here. Both are now unconditional in
    // Scanner: the switches were removed from Settings, so a settable key would
    // be a value nothing that matters reads. Kept out deliberately rather than
    // left dead, so a future edit cannot quietly re-open the toggle path.

    // ---- scanner: voice / call recordings ----

    /** Default ON: Recordings, Call and WhatsApp Audio folders never reach the library. */
    boolean hideVoiceRecordings() { return sp.getBoolean("hide_voice", true); }
    void setHideVoiceRecordings(boolean b) { sp.edit().putBoolean("hide_voice", b).apply(); }

    // ---- appearance / behaviour ----
    /**
     * The accent now lives in {@link AccentManager}, which stores a real ARGB
     * int. These two remain as the thin surface the Settings screen uses.
     */
    int accentColor() { return AccentManager.getAccentColor(ctx); }
    String accentName() { return AccentManager.getAccentName(ctx); }
    void setAccent(int paletteIndex) { AccentManager.saveAccent(ctx, paletteIndex); }

    boolean marqueeTitles() { return sp.getBoolean("marquee", true); }
    void setMarqueeTitles(boolean b) { sp.edit().putBoolean("marquee", b).apply(); }

    boolean resumeOnLaunch() { return sp.getBoolean("resume_launch", false); }
    void setResumeOnLaunch(boolean b) { sp.edit().putBoolean("resume_launch", b).apply(); }

    boolean pauseOnUnplug() { return sp.getBoolean("pause_unplug", true); }
    void setPauseOnUnplug(boolean b) { sp.edit().putBoolean("pause_unplug", b).apply(); }

    boolean gapless() { return sp.getBoolean("gapless", true); }
    void setGapless(boolean b) { sp.edit().putBoolean("gapless", b).apply(); }

    // ---- ReplayGain ----
    static final String RG_OFF = "off";
    static final String RG_TRACK = "track";
    static final String RG_ALBUM = "album";

    String replayGainMode() {
        String m = sp.getString("replay_gain", RG_OFF);
        if (RG_TRACK.equals(m) || RG_ALBUM.equals(m)) return m;
        return RG_OFF;
    }

    void setReplayGainMode(String mode) {
        String clean = RG_TRACK.equals(mode) || RG_ALBUM.equals(mode) ? mode : RG_OFF;
        sp.edit().putString("replay_gain", clean).apply();
    }

    String replayGainLabel() {
        String m = replayGainMode();
        if (RG_TRACK.equals(m)) return "Track";
        if (RG_ALBUM.equals(m)) return "Album";
        return "Off";
    }

    // ---- Bluetooth / DAC auto-resume ----
    boolean resumeOnBtDac() { return sp.getBoolean("resume_bt_dac", false); }
    void setResumeOnBtDac(boolean b) { sp.edit().putBoolean("resume_bt_dac", b).apply(); }

    // ---- Streaming quality ----
    static final String QUALITY_AUTO = "auto";
    static final String QUALITY_HIGH = "high";
    static final String QUALITY_DATA_SAVER = "data_saver";

    String streamQuality() {
        String q = sp.getString("stream_quality", QUALITY_AUTO);
        if (QUALITY_HIGH.equals(q) || QUALITY_DATA_SAVER.equals(q)) return q;
        return QUALITY_AUTO;
    }

    void setStreamQuality(String quality) {
        String clean = (QUALITY_HIGH.equals(quality) || QUALITY_DATA_SAVER.equals(quality))
                ? quality : QUALITY_AUTO;
        sp.edit().putString("stream_quality", clean).apply();
    }

    String streamQualityLabel() {
        String q = streamQuality();
        if (QUALITY_HIGH.equals(q)) return "High";
        if (QUALITY_DATA_SAVER.equals(q)) return "Data Saver";
        return "Auto";
    }

    String externalStreamSource() {
        String s = sp.getString("external_stream_source", "");
        return s == null ? "" : s.trim();
    }

    void setExternalStreamSource(String url) {
        String clean = url == null ? "" : url.trim();
        sp.edit().putString("external_stream_source", clean).apply();
    }

    String externalStreamHost() {
        String raw = externalStreamSource();
        if (raw.isEmpty()) return "Off (Default)";
        try {
            String normalized = (raw.startsWith("http://") || raw.startsWith("https://"))
                    ? raw : "https://" + raw;
            String host = android.net.Uri.parse(normalized).getHost();
            if (host != null && !host.isEmpty()) return host;
        } catch (Exception ignored) { }
        return raw;
    }

    String catalogProviderUrl() {
        String s = sp.getString("catalog_provider_url", "");
        return s == null ? "" : s.trim();
    }

    void setCatalogProviderUrl(String url) {
        String clean = url == null ? "" : url.trim();
        sp.edit().putString("catalog_provider_url", clean).apply();
    }

    String catalogApiKey() {
        String s = sp.getString("catalog_api_key", "");
        return s == null ? "" : s.trim();
    }

    void setCatalogApiKey(String key) {
        String clean = key == null ? "" : key.trim();
        sp.edit().putString("catalog_api_key", clean).apply();
    }

    String catalogRequestHeaders() {
        String s = sp.getString("catalog_request_headers", "");
        return s == null ? "" : s.trim();
    }

    void setCatalogRequestHeaders(String headers) {
        String clean = headers == null ? "" : headers.trim();
        sp.edit().putString("catalog_request_headers", clean).apply();
    }

    String catalogProviderHost() {
        String raw = catalogProviderUrl();
        if (raw.isEmpty()) return "Built-in Open InnerTube (Unauthenticated)";
        try {
            String normalized = (raw.startsWith("http://") || raw.startsWith("https://"))
                    ? raw : "https://" + raw;
            String host = android.net.Uri.parse(normalized).getHost();
            if (host != null && !host.isEmpty()) return host;
        } catch (Exception ignored) { }
        return raw;
    }

    // ---- Auto-learned & pinned online language preferences ----
    static final String LANG_MODE_AUTO = "auto";
    static final String LANG_MODE_PINNED = "pinned";
    static final long LANG_LISTEN_THRESHOLD_MS = 15_000L;
    static final int LANG_LISTEN_WEIGHT = 10;
    static final int LANG_LIKE_WEIGHT = 15;
    static final int LANG_LEARNED_MIN_SCORE = 10;
    static final String DEFAULT_REGION_GL = "IN";
    static final String DEFAULT_UI_HL = "en";
    static final List<String> DEFAULT_REGIONAL_LANGUAGES =
            Collections.unmodifiableList(Arrays.asList("hi", "en"));

    static final String[] SUPPORTED_LANG_CODES = {
        "hi", "en", "pa", "ta", "te", "bn", "mr", "kn", "ml", "gu", "es", "ko", "ja"
    };

    static String languageDisplayName(String code) {
        if (code == null) return "";
        switch (code.trim().toLowerCase(Locale.US)) {
            case "hi": return "Hindi";
            case "en": return "English";
            case "pa": return "Punjabi";
            case "ta": return "Tamil";
            case "te": return "Telugu";
            case "bn": return "Bengali";
            case "mr": return "Marathi";
            case "kn": return "Kannada";
            case "ml": return "Malayalam";
            case "gu": return "Gujarati";
            case "es": return "Spanish";
            case "ko": return "Korean";
            case "ja": return "Japanese";
            default: return code.trim().toUpperCase(Locale.US);
        }
    }

    String languageMode() {
        String m = sp.getString("lang_pref_mode", LANG_MODE_AUTO);
        return LANG_MODE_PINNED.equals(m) ? LANG_MODE_PINNED : LANG_MODE_AUTO;
    }

    void setLanguageMode(String mode) {
        String clean = LANG_MODE_PINNED.equals(mode) ? LANG_MODE_PINNED : LANG_MODE_AUTO;
        sp.edit().putString("lang_pref_mode", clean).apply();
    }

    List<String> pinnedLanguages() {
        return parseLanguageList(sp.getString("pinned_languages", ""));
    }

    void setPinnedLanguages(List<String> codes) {
        List<String> clean = new ArrayList<>();
        if (codes != null) {
            for (String c : codes) {
                String norm = normalizeLangCode(c);
                if (!norm.isEmpty() && !clean.contains(norm)) clean.add(norm);
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < clean.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(clean.get(i));
        }
        sp.edit().putString("pinned_languages", sb.toString()).apply();
    }

    Map<String, Integer> languageAffinityScores() {
        return parseAffinityMap(sp.getString("lang_affinity_scores", ""));
    }

    int totalLanguageAffinityScore() {
        int sum = 0;
        for (Integer v : languageAffinityScores().values()) {
            if (v != null && v > 0) sum += v;
        }
        return sum;
    }

    boolean hasLearnedLanguages() {
        return totalLanguageAffinityScore() >= LANG_LEARNED_MIN_SCORE;
    }

    void recordLanguageAffinity(String langCode, int delta) {
        String norm = normalizeLangCode(langCode);
        if (norm.isEmpty() || delta <= 0) return;
        Map<String, Integer> scores = languageAffinityScores();
        int cur = scores.containsKey(norm) ? scores.get(norm) : 0;
        scores.put(norm, Math.min(100_000, cur + delta));
        sp.edit().putString("lang_affinity_scores", formatAffinityMap(scores)).apply();
    }

    void recordOnlineMetadataAffinity(String title, String artist, String album,
                                      String query, int weight) {
        if (weight <= 0) return;
        List<String> langs = detectLanguagesFromMetadata(title, artist, album, query);
        if (langs.isEmpty()) return;
        Map<String, Integer> scores = languageAffinityScores();
        for (String code : langs) {
            int cur = scores.containsKey(code) ? scores.get(code) : 0;
            scores.put(code, Math.min(100_000, cur + weight));
        }
        sp.edit().putString("lang_affinity_scores", formatAffinityMap(scores)).apply();
    }

    void recordOnlineTrackAffinity(Track t, int weight) {
        if (t == null || weight <= 0) return;
        recordOnlineMetadataAffinity(t.title, t.artist, t.album, "", weight);
    }

    void resetLanguageAffinity() {
        sp.edit().remove("lang_affinity_scores").apply();
    }

    List<String> detectedTopLanguages(int limit) {
        return computeTopLanguages(languageAffinityScores(), limit);
    }

    List<String> activePreferredLanguages() {
        return computeActivePreferredLanguages(
                languageMode(), pinnedLanguages(), languageAffinityScores());
    }

    String preferredLanguagesLabel() {
        if (LANG_MODE_PINNED.equals(languageMode())) {
            List<String> pinned = pinnedLanguages();
            if (!pinned.isEmpty()) {
                return "Pinned: " + joinLanguageNames(pinned);
            }
        }
        List<String> top = detectedTopLanguages(3);
        if (top.isEmpty()) {
            return "Auto (Learned from listening)";
        }
        return "Auto (Learned: " + joinLanguageNames(top) + ")";
    }

    static String joinLanguageNames(List<String> codes) {
        if (codes == null || codes.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String c : codes) {
            String name = languageDisplayName(c);
            if (name.isEmpty()) continue;
            if (sb.length() > 0) sb.append(", ");
            sb.append(name);
        }
        return sb.toString();
    }

    static List<String> computeTopLanguages(Map<String, Integer> scores, int limit) {
        if (scores == null || scores.isEmpty() || limit <= 0) return new ArrayList<>();
        int total = 0;
        for (Integer v : scores.values()) {
            if (v != null && v > 0) total += v;
        }
        if (total < LANG_LEARNED_MIN_SCORE) return new ArrayList<>();
        List<Map.Entry<String, Integer>> entries = new ArrayList<>();
        for (Map.Entry<String, Integer> e : scores.entrySet()) {
            if (e.getValue() != null && e.getValue() > 0) {
                entries.add(e);
            }
        }
        Collections.sort(entries, (a, b) -> {
            int cmp = Integer.compare(b.getValue(), a.getValue());
            return cmp != 0 ? cmp : a.getKey().compareTo(b.getKey());
        });
        List<String> out = new ArrayList<>();
        for (int i = 0; i < entries.size() && out.size() < limit; i++) {
            out.add(entries.get(i).getKey());
        }
        return out;
    }

    static List<String> computeActivePreferredLanguages(String mode,
                                                        List<String> pinned,
                                                        Map<String, Integer> scores) {
        if (LANG_MODE_PINNED.equals(mode) && pinned != null && !pinned.isEmpty()) {
            return new ArrayList<>(pinned);
        }
        List<String> learned = computeTopLanguages(scores, 3);
        if (!learned.isEmpty()) {
            return learned;
        }
        return new ArrayList<>(DEFAULT_REGIONAL_LANGUAGES);
    }

    static Map<String, Integer> parseAffinityMap(String raw) {
        Map<String, Integer> map = new LinkedHashMap<>();
        if (raw == null || raw.trim().isEmpty()) return map;
        for (String pair : raw.split(",")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String k = normalizeLangCode(pair.substring(0, eq));
            if (k.isEmpty()) continue;
            try {
                int v = Integer.parseInt(pair.substring(eq + 1).trim());
                if (v > 0) map.put(k, v);
            } catch (Exception ignored) { }
        }
        return map;
    }

    static String formatAffinityMap(Map<String, Integer> map) {
        if (map == null || map.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Integer> e : map.entrySet()) {
            String k = normalizeLangCode(e.getKey());
            Integer v = e.getValue();
            if (k.isEmpty() || v == null || v <= 0) continue;
            if (sb.length() > 0) sb.append(',');
            sb.append(k).append('=').append(v);
        }
        return sb.toString();
    }

    private static List<String> parseLanguageList(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return out;
        for (String part : raw.split(",")) {
            String norm = normalizeLangCode(part);
            if (!norm.isEmpty() && !out.contains(norm)) out.add(norm);
        }
        return out;
    }

    static String normalizeLangCode(String code) {
        if (code == null) return "";
        String c = code.trim().toLowerCase(Locale.US);
        for (String supported : SUPPORTED_LANG_CODES) {
            if (supported.equals(c)) return supported;
        }
        return "";
    }

    static List<String> detectLanguagesFromMetadata(String title, String artist,
                                                    String album, String query) {
        StringBuilder sb = new StringBuilder();
        if (title != null) sb.append(title).append(' ');
        if (artist != null) sb.append(artist).append(' ');
        if (album != null) sb.append(album).append(' ');
        if (query != null) sb.append(query);
        return detectLanguages(sb.toString());
    }

    /**
     * Detects language codes from Unicode script ranges and generic metadata keywords.
     */
    static List<String> detectLanguages(String text) {
        Set<String> found = new LinkedHashSet<>();
        if (text == null || text.trim().isEmpty()) return new ArrayList<>();

        boolean hasLatin = false;
        boolean hasDevanagari = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')) {
                hasLatin = true;
            } else if (ch >= '\u0900' && ch <= '\u097F') {
                hasDevanagari = true;
            } else if (ch >= '\u0A00' && ch <= '\u0A7F') {
                found.add("pa");
            } else if (ch >= '\u0B80' && ch <= '\u0BFF') {
                found.add("ta");
            } else if (ch >= '\u0C00' && ch <= '\u0C7F') {
                found.add("te");
            } else if (ch >= '\u0980' && ch <= '\u09FF') {
                found.add("bn");
            } else if (ch >= '\u0C80' && ch <= '\u0CFF') {
                found.add("kn");
            } else if (ch >= '\u0D00' && ch <= '\u0D7F') {
                found.add("ml");
            } else if (ch >= '\u0A80' && ch <= '\u0AFF') {
                found.add("gu");
            } else if ((ch >= '\uAC00' && ch <= '\uD7AF') || (ch >= '\u1100' && ch <= '\u11FF')) {
                found.add("ko");
            } else if (ch >= '\u3040' && ch <= '\u30FF') {
                found.add("ja");
            }
        }

        String lower = " " + text.toLowerCase(Locale.US).replaceAll("[^a-z0-9]+", " ") + " ";
        if (hasDevanagari) {
            if (lower.contains(" marathi ") || lower.contains(" lavani ")) found.add("mr");
            else found.add("hi");
        }
        if (containsAnyKeyword(lower, "hindi", "bollywood", "desi", "ghazal",
                "sufi", "qawwali", "bhajan", "ishq", "pyar", "dil", "yaar", "raat", "zindagi")) {
            found.add("hi");
        }
        if (containsAnyKeyword(lower, "punjabi", "bhangra", "gurbani", "patiala")) {
            found.add("pa");
        }
        if (containsAnyKeyword(lower, "tamil", "kollywood", "kuthu", "kadhal")) {
            found.add("ta");
        }
        if (containsAnyKeyword(lower, "telugu", "tollywood", "prema")) {
            found.add("te");
        }
        if (containsAnyKeyword(lower, "bengali", "bangla", "rabindra")) {
            found.add("bn");
        }
        if (containsAnyKeyword(lower, "marathi", "lavani")) {
            found.add("mr");
        }
        if (containsAnyKeyword(lower, "kannada", "sandalwood")) {
            found.add("kn");
        }
        if (containsAnyKeyword(lower, "malayalam", "mollywood")) {
            found.add("ml");
        }
        if (containsAnyKeyword(lower, "gujarati", "garba", "dandiya")) {
            found.add("gu");
        }
        if (containsAnyKeyword(lower, "spanish", "reggaeton", "flamenco", "latino")) {
            found.add("es");
        }
        if (containsAnyKeyword(lower, "korean", "kpop", "k pop")) {
            found.add("ko");
        }
        if (containsAnyKeyword(lower, "japanese", "jpop", "j pop", "anime")) {
            found.add("ja");
        }
        if (hasLatin && (found.isEmpty()
                || containsAnyKeyword(lower, "english", "global", "pop", "indie", "rock", "electronic"))) {
            found.add("en");
        }
        return new ArrayList<>(found);
    }

    private static boolean containsAnyKeyword(String paddedLower, String... keywords) {
        for (String kw : keywords) {
            if (paddedLower.contains(" " + kw + " ")) return true;
        }
        return false;
    }

    /**
     * Returns false when {@code text} contains a non-Latin script outside {@code activeLangs}
     * (e.g. Cyrillic, CJK, Arabic, Thai, or an Indian regional script not in active preferences).
     */
    static boolean isScriptCompatibleWithLanguages(String text, List<String> activeLangs) {
        if (text == null || text.isEmpty() || activeLangs == null || activeLangs.isEmpty()) {
            return true;
        }
        Set<String> active = new LinkedHashSet<>();
        for (String l : activeLangs) {
            String n = normalizeLangCode(l);
            if (!n.isEmpty()) active.add(n);
        }
        if (active.isEmpty()) return true;

        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= '\u0900' && ch <= '\u097F') {
                if (!active.contains("hi") && !active.contains("mr")) return false;
            } else if (ch >= '\u0A00' && ch <= '\u0A7F') {
                if (!active.contains("pa")) return false;
            } else if (ch >= '\u0B80' && ch <= '\u0BFF') {
                if (!active.contains("ta")) return false;
            } else if (ch >= '\u0C00' && ch <= '\u0C7F') {
                if (!active.contains("te")) return false;
            } else if (ch >= '\u0980' && ch <= '\u09FF') {
                if (!active.contains("bn")) return false;
            } else if (ch >= '\u0C80' && ch <= '\u0CFF') {
                if (!active.contains("kn")) return false;
            } else if (ch >= '\u0D00' && ch <= '\u0D7F') {
                if (!active.contains("ml")) return false;
            } else if (ch >= '\u0A80' && ch <= '\u0AFF') {
                if (!active.contains("gu")) return false;
            } else if ((ch >= '\uAC00' && ch <= '\uD7AF') || (ch >= '\u1100' && ch <= '\u11FF')) {
                if (!active.contains("ko")) return false;
            } else if (ch >= '\u3040' && ch <= '\u30FF') {
                if (!active.contains("ja")) return false;
            } else if (ch >= '\u4E00' && ch <= '\u9FFF') {
                if (!active.contains("ja")) return false;
            } else if (ch >= '\u0400' && ch <= '\u04FF') {
                return false; // Cyrillic
            } else if (ch >= '\u0600' && ch <= '\u06FF') {
                return false; // Arabic script
            } else if (ch >= '\u0E00' && ch <= '\u0E7F') {
                return false; // Thai script
            }
        }
        return true;
    }

    java.util.List<String> recentOnlineSearches() {
        String raw = sp.getString("online_recent_searches", "");
        java.util.ArrayList<String> out = new java.util.ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (!t.isEmpty() && !out.contains(t)) out.add(t);
        }
        return out;
    }

    void addOnlineSearch(String query) {
        if (query == null) return;
        String q = query.trim();
        if (q.isEmpty()) return;
        java.util.List<String> cur = recentOnlineSearches();
        java.util.ArrayList<String> next = new java.util.ArrayList<>();
        next.add(q);
        for (String s : cur) {
            if (!s.equalsIgnoreCase(q) && next.size() < 5) next.add(s);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < next.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(next.get(i));
        }
        sp.edit().putString("online_recent_searches", sb.toString()).apply();
    }

}
