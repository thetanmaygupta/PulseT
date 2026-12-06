package com.pulset.app;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The Bluetooth link readout: codec, negotiated depth and rate.
 *
 * <h3>Why this round exists</h3>
 * The app printed {@code POCO Buds X1 · 100% · Vol 100%} with no codec, forever.
 * Three separate causes, all of them silent:
 *
 * <ol>
 *   <li>{@code readCodecFromProxy} read only the codec id, so even a successful
 *       read could not produce a bit depth or a sample rate.</li>
 *   <li>Nothing ever asked again. The proxy answers "connected" before the link
 *       negotiates, so the first read legitimately has no codec — and on a stack
 *       that sends no CONFIG_CHANGED broadcast, no later event ever arrives. The
 *       field stayed blank for the whole session.</li>
 *   <li>A failed publish was indistinguishable from a successful one, because
 *       {@code publish()} suppresses a reading identical to the last one it
 *       sent. A blank codec that stayed blank sent nothing, so nothing repainted.</li>
 * </ol>
 *
 * The pure formatting half is tested directly. The reflective half is tested by
 * giving {@link BluetoothTelemetry#codecName} and friends the exact inputs a
 * real handset produces, including the sentinels that must never be printed.
 */
public class BluetoothLinkTest {

    private static final String ROOT = "/home/user/PulseT/";
    private static final String SRC = ROOT + "src/com/pulset/app/";

    private static String read(String p) throws IOException {
        return new String(Files.readAllBytes(new File(p).toPath()), StandardCharsets.UTF_8);
    }

    /**
     * Production source with comments removed.
     *
     * Necessary because this file's own javadoc names the calls it forbids —
     * the comment explaining why {@code removeCallbacksAndMessages(null)} must
     * never be used would otherwise fail the assertion that forbids it.
     */
    private static String code(String p) throws IOException {
        String s = read(p);
        s = s.replaceAll("(?s)/\\*.*?\\*/", "");
        return s.replaceAll("(?m)//.*$", "");
    }

    // ================================================== 1 · the codec table

    /**
     * Every codec the brief names, at the id the brief gives it.
     *
     * LHDC occupies two ids on purpose: vendor stacks register it on both 5 and
     * 6, which is where AOSP put LC3 and Opus. Both must say LHDC.
     */
    @Test public void theCodecTableMatchesAosp() {
        // The authoritative ids, straight out of the public BluetoothCodecConfig
        // constants. An earlier revision guessed LHDC at 5/6 and LC3 at 7, which
        // mislabelled every LC3 link as LHDC.
        assertEquals("SBC",  BluetoothTelemetry.codecName(0));
        assertEquals("AAC",  BluetoothTelemetry.codecName(1));
        assertEquals("aptX", BluetoothTelemetry.codecName(2));
        assertEquals("aptX HD", BluetoothTelemetry.codecName(3));
        assertEquals("LDAC", BluetoothTelemetry.codecName(4));
        assertEquals("LC3",  BluetoothTelemetry.codecName(5));
        assertEquals("Opus", BluetoothTelemetry.codecName(6));
    }

    /**
     * The names line up with the SDK constants they claim to mirror.
     *
     * Guards the failure mode from before: a hand-copied table drifting from
     * the platform's own numbering without anyone noticing.
     */
    @Test public void theTableIsAnchoredToSdkConstants() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        assertTrue("SBC from the SDK constant",
                t.contains("CODEC_SBC = BluetoothCodecConfig.SOURCE_CODEC_TYPE_SBC"));
        assertTrue("AAC from the SDK constant",
                t.contains("CODEC_AAC = BluetoothCodecConfig.SOURCE_CODEC_TYPE_AAC"));
        assertTrue("LC3 from the SDK constant",
                t.contains("CODEC_LC3 = BluetoothCodecConfig.SOURCE_CODEC_TYPE_LC3"));
        assertTrue("Opus from the SDK constant",
                t.contains("CODEC_OPUS = BluetoothCodecConfig.SOURCE_CODEC_TYPE_OPUS"));
    }

    /** An id the stack invented is "say nothing", not "say something wrong". */
    @Test public void anUnknownCodecIdIsSilent() {
        assertNull(BluetoothTelemetry.codecName(-1));
        assertNull(BluetoothTelemetry.codecName(99));
    }

    /**
     * The stack's own name is normalised, because AOSP returns identifiers.
     *
     * {@code getCodecName()} returns {@code "APTX_HD"}, not "aptX HD" — without
     * this mapping the sheet would print a constant in a sentence.
     */
    @Test public void stackNamesAreNormalised() {
        assertEquals("aptX HD", BluetoothTelemetry.prettyCodecName("APTX_HD"));
        assertEquals("aptX HD", BluetoothTelemetry.prettyCodecName("APTXHD"));
        assertEquals("aptX", BluetoothTelemetry.prettyCodecName("CODEC_APTX"));
        assertEquals("AAC", BluetoothTelemetry.prettyCodecName("aac"));
        assertEquals("LDAC", BluetoothTelemetry.prettyCodecName("LDAC"));
        assertNull("NONE is a sentinel, not a name",
                BluetoothTelemetry.prettyCodecName("NONE"));
        assertNull(BluetoothTelemetry.prettyCodecName(null));
    }

    // =========================================== 2 · the quality mapping

    /** Sample-rate masks, exactly as {@code BluetoothCodecConfig} reports them. */
    @Test public void sampleRateMasksMapToLabels() {
        assertEquals("44.1 kHz", BluetoothTelemetry.sampleRateLabel(0x01));
        assertEquals("48 kHz",   BluetoothTelemetry.sampleRateLabel(0x02));
        assertEquals("88.2 kHz", BluetoothTelemetry.sampleRateLabel(0x04));
        assertEquals("96 kHz",   BluetoothTelemetry.sampleRateLabel(0x08));
        assertEquals("176.4 kHz", BluetoothTelemetry.sampleRateLabel(0x10));
        assertEquals("192 kHz",  BluetoothTelemetry.sampleRateLabel(0x20));
    }

    /** Bit-depth masks. */
    @Test public void bitDepthMasksMapToLabels() {
        assertEquals("16-bit", BluetoothTelemetry.bitsLabel(0x01));
        assertEquals("24-bit", BluetoothTelemetry.bitsLabel(0x02));
        assertEquals("32-bit", BluetoothTelemetry.bitsLabel(0x04));
    }

    /**
     * Zero is "not reported", and so is a combination of bits.
     *
     * An active config carries exactly one bit; a capabilities object carries the
     * OR of everything supported. Printing a capabilities mask as if it were the
     * negotiated rate would claim the link is doing something it is not.
     */
    @Test public void zeroAndCombinedMasksAreNotLabels() {
        assertNull(BluetoothTelemetry.sampleRateLabel(0));
        assertNull(BluetoothTelemetry.bitsLabel(0));
        assertNull("a support mask is not a negotiated rate",
                BluetoothTelemetry.sampleRateLabel(0x03));
        assertNull(BluetoothTelemetry.bitsLabel(0x07));
    }

    /** The two renderings of one quality clause. */
    @Test public void qualityHasCompactAndFullForms() {
        assertEquals("24-bit/48kHz",
                BluetoothTelemetry.quality(0x02, 0x02, false));
        assertEquals("24-bit / 48 kHz",
                BluetoothTelemetry.quality(0x02, 0x02, true));
        assertEquals("48kHz", BluetoothTelemetry.quality(0, 0x02, false));
        assertEquals("24-bit", BluetoothTelemetry.quality(0x02, 0, false));
        assertEquals("", BluetoothTelemetry.quality(0, 0, false));
        assertEquals("", BluetoothTelemetry.quality(0, 0, true));
    }

    // ========================================== 3 · the Now Playing line

    /** The exact line the brief asks for. */
    @Test public void nowPlayingLineMatchesTheBrief() {
        BluetoothTelemetry.Reading r =
                new BluetoothTelemetry.Reading("POCO Buds X1", "AAC", 0x02, 0x02, 100);
        assertEquals("POCO Buds X1 \u00B7 AAC 24-bit/48kHz \u00B7 100% \u00B7 Vol 100%",
                BluetoothTelemetry.format(r, 100));
    }

    /**
     * The regression that was actually on screen: no quality, no codec.
     *
     * This is the screenshot — a connected, charged headset with the codec field
     * absent. It must still degrade to a clean line rather than a line with a
     * hole in it.
     */
    @Test public void theScreenshotCaseStillReadsCleanly() {
        BluetoothTelemetry.Reading r =
                new BluetoothTelemetry.Reading("POCO Buds X1", null, 0, 0, 100);
        assertEquals("POCO Buds X1 \u00B7 100% \u00B7 Vol 100%",
                BluetoothTelemetry.format(r, 100));
    }

    /** Quality without a codec name: the known fact survives. */
    @Test public void qualitySurvivesAMissingCodecName() {
        BluetoothTelemetry.Reading r =
                new BluetoothTelemetry.Reading("Buds", null, 0x01, 0x02, -1);
        assertEquals("Buds \u00B7 16-bit/48kHz", BluetoothTelemetry.format(r, -1));
    }

    /** NONE must never appear in either surface. */
    @Test public void noneIsNeverPrinted() {
        for (BluetoothTelemetry.Reading r : new BluetoothTelemetry.Reading[]{
                BluetoothTelemetry.Reading.NONE,
                new BluetoothTelemetry.Reading("Buds", null, 0, 0, -1)}) {
            assertFalse("now playing", BluetoothTelemetry.format(r, 100).contains("NONE"));
            assertFalse("now playing", BluetoothTelemetry.format(r, 100).contains("null"));
            assertFalse("sheet", BluetoothTelemetry.formatLink(r).contains("NONE"));
            assertFalse("sheet", BluetoothTelemetry.formatLink(r).contains("null"));
            assertFalse("sheet", BluetoothTelemetry.formatLink(r).contains("-1%"));
        }
    }

    // ============================================== 4 · the sheet caption

    /** The exact caption the brief asks for. */
    @Test public void sheetCaptionMatchesTheBrief() {
        BluetoothTelemetry.Reading r =
                new BluetoothTelemetry.Reading("POCO Buds X1", "AAC", 0x02, 0x02, 100);
        // Superseded caption. It used to label the codec and leave the rate
        // floating beside it; the rate is one of the codec's negotiated
        // parameters, so both now sit under a single "Link:" label and the
        // battery stays outside it.
        assertEquals("Link: AAC \u00B7 24-bit / 48 kHz \u00B7 Battery: 100%",
                BluetoothTelemetry.formatLink(r));
    }

    /** A caption with fields missing drops the labels too. */
    @Test public void sheetCaptionDropsWholeClauses() {
        assertEquals("Link: LDAC",
                BluetoothTelemetry.formatLink(
                        new BluetoothTelemetry.Reading("Buds", "LDAC", 0, 0, -1)));
        assertEquals("Battery: 64%",
                BluetoothTelemetry.formatLink(
                        new BluetoothTelemetry.Reading("Buds", null, 0, 0, 64)));
        assertEquals("Link: 48 kHz",
                BluetoothTelemetry.formatLink(new BluetoothTelemetry.Reading(
                        "Buds", null, 0, BluetoothTelemetry.RATE_48000, -1)));
        assertEquals("", BluetoothTelemetry.formatLink(BluetoothTelemetry.Reading.NONE));
    }

    // ======================================== 5 · the refresh that was missing

    /**
     * The retry exists, is bounded, and cancels precisely.
     *
     * The blank codec had a cause that no formatting test could reach: nothing
     * asked the proxy a second time. These assertions pin the fix's shape —
     * a bounded backoff, a single pending runnable, and cancellation that
     * removes only that runnable and not every callback on the shared UI handler.
     */
    @Test public void aBoundedRetryAsksAgainWhileTheCodecIsUnknown() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        assertTrue("a retry is scheduled when the codec is unknown",
                t.contains("if (r.codecUnknown()) scheduleCodecRetry();"));
        assertTrue("the budget is bounded", t.contains("CODEC_RETRY_MAX"));
        assertTrue("with a delay", t.contains("handler.postDelayed(ask, CODEC_RETRY_MS)"));
        assertTrue("only one is ever pending", t.contains("pendingRetry != null"));
        // The destructive form would strip the host's animations off the UI
        // thread's queue, so it must not appear in production code.
        assertFalse("cancels exactly its own runnable, never the whole queue",
                t.contains("removeCallbacksAndMessages"));
        assertTrue("and it removes the one it scheduled",
                t.contains("handler.removeCallbacks(pendingRetry)"));
    }

    /** A new link starts a fresh negotiation, so it gets a fresh budget. */
    @Test public void aNewConnectionRefillsTheRetryBudget() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        int i = t.indexOf("BluetoothDevice.ACTION_ACL_CONNECTED.equals(a)");
        assertTrue("the ACL branch exists", i > 0);
        String branch = t.substring(i, i + 400);
        assertTrue("budget is refilled on connect", branch.contains("retryCount = 0"));
    }

    /**
     * The codec reader now pulls all three facts, not just the id.
     *
     * This is the first of the three causes: the old reader invoked
     * {@code getCodecType()} and stopped, so a depth and a rate were never even
     * requested from the platform.
     */
    @Test public void theReaderAsksForAllThreeFacts() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        int i = t.indexOf("private void readCodecFromProxy()");
        String body = t.substring(i, i + 2200);
        assertTrue("codec id", body.contains("getCodecType"));
        assertTrue("stack's own name, preferred over the table",
                body.contains("getCodecName"));
        assertTrue("bit depth", body.contains("getBitsPerSample"));
        assertTrue("sample rate", body.contains("getSampleRate"));
    }

    /** Everything is reached reflectively: none of it is in android.jar. */
    @Test public void everyHiddenCallIsReflective() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        assertTrue(t.contains("getMethod(\"getCodecStatus\", BluetoothDevice.class)"));
        assertTrue(t.contains("getMethod(\"getCodecConfig\")"));
        assertTrue(t.contains("getMethod(\"getCodecType\")"));
        // passed by name to intFrom(), so the literal is what matters
        assertTrue(t.contains("\"getBitsPerSample\""));
        assertTrue(t.contains("\"getSampleRate\""));
        // BluetoothCodecStatus / BluetoothCodecConfig / BluetoothCodecType ARE
        // public SDK, so they are used directly — that is the whole point of the
        // broadcast path. What must never appear as a direct call is
        // getCodecStatus(), which is @UnsupportedAppUsage and absent from
        // android.jar (verified with javap: zero occurrences).
        assertFalse("getCodecStatus is never called directly",
                t.contains(".getCodecStatus("));
    }

    // ========================================== 5b · the string that broke it

    /**
     * The broadcast action must be the exact AOSP string.
     *
     * <h3>This is the test that should have existed first</h3>
     * The receiver filtered on
     * {@code "android.bluetooth.action.CODEC_CONFIG_CHANGED"} — missing the
     * {@code .a2dp.profile} segment. IntentFilter matching is exact string
     * equality, so the receiver was never invoked, the codec was never set, and
     * no error was raised anywhere. Asserting the literal against AOSP's own
     * declaration is cheap and would have caught it immediately.
     */
    @Test public void theCodecBroadcastActionIsTheAospString() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        assertTrue("exact AOSP action for the codec broadcast",
                t.contains("\"android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED\""));
        // Checked against comment-free source: the javadoc above the constant
        // quotes the broken string to explain what went wrong, and that quote
        // must not fail the assertion that the broken string is gone.
        assertFalse("the truncated form that silently never matched",
                code(SRC + "BluetoothTelemetry.java")
                        .contains("\"android.bluetooth.action.CODEC_CONFIG_CHANGED\""));
    }

    /** The battery broadcast strings, likewise taken from AOSP. */
    @Test public void theBatteryBroadcastStringsAreAospStrings() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        assertTrue(t.contains("\"android.bluetooth.device.action.BATTERY_LEVEL_CHANGED\""));
        assertTrue(t.contains("\"android.bluetooth.device.extra.BATTERY_LEVEL\""));
    }

    /**
     * The broadcast's own codec status is preferred over reflection.
     *
     * Both classes are public SDK, so the extra needs no hidden API at all.
     */
    @Test public void theBroadcastCarriesTheCodecAndIsUsedFirst() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        assertTrue("the public extra is declared",
                t.contains("\"android.bluetooth.extra.CODEC_STATUS\""));
        assertTrue("read straight off the intent",
                t.contains("intent.getParcelableExtra(EXTRA_CODEC_STATUS)"));
        assertTrue("and the reflective proxy path is only the fallback",
                t.contains("if (!fromIntent) readCodecFromProxy();"));
        // These types are public SDK; importing them is correct and intended.
        assertTrue(t.contains("import android.bluetooth.BluetoothCodecStatus;"));
        assertTrue(t.contains("import android.bluetooth.BluetoothCodecConfig;"));
    }

    /**
     * A pushed battery figure outranks a polled one.
     *
     * The two sources disagree in practice: getBatteryLevel() can return a
     * cached GATT value while the broadcast carries the number the system UI is
     * showing. Letting the poll overwrite the push is how a readout sticks at a
     * stale 100%.
     */
    @Test public void aPushedBatteryIsNotClobberedByAPoll() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        assertTrue("provenance is tracked", t.contains("batteryPushed = true"));
        assertTrue("and a poll defers to it", t.contains("if (batteryPushed) return;"));
    }

    /** The active-device signal is listened to as well as the codec one. */
    @Test public void theActiveDeviceChangeIsWatched() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        assertTrue(t.contains("\"android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED\""));
        assertTrue("and registered", t.contains("f.addAction(ACTION_ACTIVE_DEVICE_CHANGED)"));
    }

    // ==================================== 5c · the route fallback (public API)

    /**
     * Only the encodings that survive the platform's own filter are read.
     *
     * <h3>Why this is narrower than it looks</h3>
     * {@code AudioDeviceInfo.getEncodings()} returns
     * {@code AudioFormat.filterPublicFormats(...)}, and that filter keeps only
     * {@code isPublicEncoding()} values. Checked against AOSP, the kept
     * Bluetooth-relevant ones are the AAC family and Opus — SBC, LDAC, aptX and
     * LC3 are filtered out before the app ever sees them, and
     * {@code AudioProfile} exposes no public encoding accessor at all.
     *
     * So the honest ceiling of this fallback is AAC or Opus plus a sample rate.
     */
    @Test public void onlyUnfilteredEncodingsNameACodec() {
        assertEquals("AAC", BluetoothTelemetry.codecFromEncodings(
                new int[]{android.media.AudioFormat.ENCODING_AAC_LC}));
        assertEquals("AAC", BluetoothTelemetry.codecFromEncodings(
                new int[]{android.media.AudioFormat.ENCODING_AAC_HE_V1,
                          android.media.AudioFormat.ENCODING_AAC_HE_V2,
                          android.media.AudioFormat.ENCODING_AAC_ELD,
                          android.media.AudioFormat.ENCODING_AAC_XHE}));
        assertEquals("Opus", BluetoothTelemetry.codecFromEncodings(
                new int[]{android.media.AudioFormat.ENCODING_OPUS}));
        assertNull("PCM says nothing about the Bluetooth codec",
                BluetoothTelemetry.codecFromEncodings(
                        new int[]{android.media.AudioFormat.ENCODING_PCM_16BIT}));
        assertNull(BluetoothTelemetry.codecFromEncodings(null));
        assertNull(BluetoothTelemetry.codecFromEncodings(new int[0]));
    }

    /** The highest advertised rate wins, and anything odd is 0. */
    @Test public void theHighestSampleRateIsTaken() {
        assertEquals(96000, BluetoothTelemetry.highestRate(new int[]{44100, 48000, 96000}));
        assertEquals(48000, BluetoothTelemetry.highestRate(new int[]{48000, 44100}));
        assertEquals(0, BluetoothTelemetry.highestRate(null));
        assertEquals(0, BluetoothTelemetry.highestRate(new int[0]));
    }

    /** The three labels the brief asks for, plus the two it does not. */
    @Test public void routeRatesMapToLabels() {
        assertEquals("44.1kHz", BluetoothTelemetry.routeRateLabel(44100));
        assertEquals("48kHz", BluetoothTelemetry.routeRateLabel(48000));
        assertEquals("96kHz", BluetoothTelemetry.routeRateLabel(96000));
        assertNull(BluetoothTelemetry.routeRateLabel(12345));
        assertNull(BluetoothTelemetry.routeRateLabel(0));
    }

    /** A route hint and a broadcast must speak the same mask language. */
    @Test public void hzRoundTripsThroughTheConfigMask() {
        assertEquals(BluetoothTelemetry.RATE_44100, BluetoothTelemetry.rateFromHz(44100));
        assertEquals(BluetoothTelemetry.RATE_96000, BluetoothTelemetry.rateFromHz(96000));
        assertEquals(0, BluetoothTelemetry.rateFromHz(12345));
        for (int hz : new int[]{44100, 48000, 88200, 96000, 176400, 192000}) {
            // routeRateLabel is the compact form ("48kHz"); sampleRateLabel is
            // the spaced one the sheet uses ("48 kHz"). Same rate, two spacings.
            assertEquals(hz + " round-trips",
                    BluetoothTelemetry.sampleRateLabel(BluetoothTelemetry.rateFromHz(hz)),
                    BluetoothTelemetry.routeRateLabel(hz).replace("kHz", " kHz"));
        }
    }

    /**
     * The brief's own example line.
     *
     * `Stone 190 · SBC 44.1kHz · 80% · Vol 100%`
     */
    @Test public void theBriefExampleRenders() {
        BluetoothTelemetry.Reading r =
                // bits = 0: a route hint knows the rate but never the depth.
                new BluetoothTelemetry.Reading("Stone 190", "SBC",
                        0, BluetoothTelemetry.RATE_44100, 80);
        // No bit depth is reported for this route, so the clause is the rate
        // alone — the brief's line, with only 0x02 (bits) set to 0.
        assertEquals("Stone 190 \u00B7 SBC 44.1kHz \u00B7 80% \u00B7 Vol 100%",
                BluetoothTelemetry.format(r, 100));
    }

    // ============================================ 5d · LE Audio (a route at all)

    /**
     * An LE Audio headset is a Bluetooth route, not the phone speaker.
     *
     * Before this, {@code TYPE_BLE_HEADSET} matched no case and fell through to
     * {@code default}, so the app reported the built-in speaker while the user
     * was listening on their earbuds.
     */
    @Test public void leAudioIsARecognisedRoute() throws IOException {
        String o = read(SRC + "OutputDevices.java");
        assertTrue("it outranks SCO", o.contains("TYPE_BLE_HEADSET: return 88;"));
        assertTrue("and is described as Bluetooth",
                o.contains("return new OutputDevices(BLUETOOTH, leName, \"Bluetooth LE\", sr);"));
        assertFalse("it no longer falls through to the speaker",
                o.contains("case AudioDeviceInfo.TYPE_BLE_HEADSET:\n            default:"));
    }

    /** LE Audio is LC3 by definition — reported as such, not guessed. */
    @Test public void leAudioReportsLc3() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        int i = t.indexOf("if (d.getType() == AudioDeviceInfo.TYPE_BLE_HEADSET");
        assertTrue("the LE branch exists", i > 0);
        assertTrue("and says LC3", t.substring(i, i + 260).contains("LC3"));
    }

    /** LE earbuds often are not in A2DP's list, so a second proxy is opened. */
    @Test public void theHeadsetProxyIsAlsoOpenedAndReleased() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        assertTrue("HEADSET proxy opened",
                t.contains("BluetoothProfile.HEADSET, headset"));
        assertTrue("and closed",
                t.contains("closeProfileProxy(BluetoothProfile.HEADSET, headset)"));
    }

    /** The routed sink is reachable with no proxy at all. */
    @Test public void theRouteAddressGivesADeviceObject() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        assertTrue("address read from the route", t.contains("d.getAddress()"));
        assertTrue("turned back into a device", t.contains("adapter.getRemoteDevice(addr)"));
        assertTrue("the placeholder address is rejected",
                t.contains("\"02:00:00:00:00:00\""));
    }

    // ================================= 5e · the sticky read and the typed extra

    /** The typed parcelable overload is used from API 33, with a fallback. */
    @Test public void theCodecStatusIsReadTypeSafely() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        assertTrue("typed overload on 33+",
                t.contains("intent.getParcelableExtra(EXTRA_CODEC_STATUS,\n                        BluetoothCodecStatus.class)"));
        assertTrue("gated on Build.VERSION.SDK_INT >= 33",
                t.contains("Build.VERSION.SDK_INT >= 33"));
        assertTrue("sticky attempt is guarded for the API 34 receiver flags",
                t.contains("ctx.registerReceiver(null, f, Context.RECEIVER_EXPORTED)"));
    }

    /**
     * The sticky path is attempted, but the code does not depend on it.
     *
     * A2dpService does not send this broadcast sticky — verified in AOSP, which
     * has no "sticky" anywhere in the service — so a null result is the normal
     * case and must not be treated as an error or as "no codec".
     */
    @Test public void theStickyReadIsAttemptedButNotReliedUpon() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        assertTrue("attempted", t.contains("private boolean readStickyCodecStatus()"));
        assertTrue("and falls back to the proxy",
                t.contains("if (!readStickyCodecStatus()) readCodecFromProxy();"));
        // It must be permitted-gated like every other read.
        int i = t.indexOf("private boolean readStickyCodecStatus()");
        assertTrue("permission gated", t.substring(i, i + 200).contains("permitted(ctx)"));
    }

    // ============================== 5f · double reflection, and its real limits

    /**
     * The bypass is the textbook form: getDeclaredMethod obtained *through*
     * getDeclaredMethod, then a normal {@code Class} lookup made to look
     * system-originated.
     */
    @Test public void theBypassIsRealDoubleReflection() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        assertTrue("Class.class.getDeclaredMethod is itself the entry point",
                t.contains("Class.class.getDeclaredMethod(\n                    \"getDeclaredMethod\", String.class, Class[].class)"));
        assertTrue("and it resolves the hidden method on BluetoothA2dp",
                t.contains("getDeclaredMethod.invoke(\n                    BluetoothA2dp.class, \"getCodecStatus\""));
        assertTrue("then invokes it on the proxy",
                t.contains("getCodecStatus.invoke(a2dp, device)"));
    }

    /**
     * Once the object has leaked through, it is read with public types only.
     *
     * No second layer of reflection is needed: BluetoothCodecStatus and
     * BluetoothCodecConfig are public SDK, so the cast succeeds and the normal
     * getters work.
     */
    @Test public void theResultIsReadWithPublicTypes() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        int i = t.indexOf("private boolean readCodecViaMetaReflection()");
        String body = t.substring(i, i + 2200);
        assertTrue("status cast to the public type",
                body.contains("status instanceof BluetoothCodecStatus"));
        assertTrue("and read through its real getter",
                body.contains(".getCodecConfig()"));
        assertTrue("reusing the same applyConfig as the broadcast path",
                body.contains("applyConfig(config)"));
    }

    /**
     * The bypass is gated to the releases where it actually works.
     *
     * This is the assertion that matters. The caller-frame walk that made
     * double reflection work on Android 9 and 10 was hardened in Android 11,
     * and from 12 the interface is blocked outright for an app targeting 31+.
     * Attempting it above 30 would throw on every retry and walk the stack
     * doing it — so the guard is part of the feature, not a pessimism.
     */
    @Test public void theBypassIsGuardedToTheReleasesItWorksOn() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        int i = t.indexOf("private boolean readCodecViaMetaReflection()");
        String body = t.substring(i, i + 900);
        assertTrue("a version guard comes first",
                body.contains("if (Build.VERSION.SDK_INT >= 30) return false;"));
        assertTrue("before any reflection is attempted",
                body.indexOf("SDK_INT >= 30") < body.indexOf("getDeclaredMethod"));
    }

    /**
     * The bypass is a last resort, never the primary path.
     *
     * The public broadcast carries the whole configuration; this exists only for
     * a release where the broadcast is missing.
     */
    @Test public void theBypassRunsOnlyAfterTheOrdinaryCallFails() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        assertTrue("guarded on the failure of the plain read",
                t.contains("if (!readOk && a2dp != null && device != null) readCodecViaMetaReflection();"));
        // and the public path is still tried first, further up the chain
        assertTrue("broadcast preferred", t.contains("if (!fromIntent) readCodecFromProxy();"));
    }

    /** The sheet caption groups the rate with the codec under one label. */
    @Test public void theSheetCaptionGroupsTheLinkUnderOneLabel() throws IOException {
        String t = read(SRC + "BluetoothTelemetry.java");
        int i = t.indexOf("static String formatLink(Reading r)");
        String body = t.substring(i, i + 1600);
        assertTrue("one Link: label", body.contains("sb.append(\"Link: \")"));
        assertFalse("no per-field Codec: label any more", body.contains("\"Codec: \""));
        assertTrue("battery stays outside the link clause", body.contains("sb.append(\"Battery: \")"));
    }

    // ================================= 5g · the non-privileged probe chain

    /** The HAL blob parser, including the trap it must not fall into. */
    @Test public void theHalProbeParsesVendorBlobs() {
        assertEquals("aptX HD", BluetoothTelemetry.codecFromHalParameters("APTX_HD").codec);
        // The ordering bug this guards: the aptX token is a prefix of aptX HD,
        // so a loose contains() check reports plain aptX for an HD link.
        assertEquals("aptX HD",
                BluetoothTelemetry.codecFromHalParameters("A2DP=aptx_hd;SR=48000").codec);
        assertEquals("aptX", BluetoothTelemetry.codecFromHalParameters("aptx").codec);
        assertEquals("LDAC", BluetoothTelemetry.codecFromHalParameters("codec=LDAC").codec);
        assertEquals("AAC", BluetoothTelemetry.codecFromHalParameters("AAC 48k").codec);
        assertEquals("SBC", BluetoothTelemetry.codecFromHalParameters("sbc").codec);
        assertEquals("LHDC", BluetoothTelemetry.codecFromHalParameters("lhdc").codec);
        assertNull("an empty HAL answer must not invent a codec",
                BluetoothTelemetry.codecFromHalParameters(""));
        assertNull(BluetoothTelemetry.codecFromHalParameters(null));
    }

    /**
     * The settings probe distinguishes a codec id from a codec name.
     *
     * And it maps ids through the same table the broadcast uses, so a stored
     * "1" and a broadcast SOURCE_CODEC_TYPE_AAC cannot disagree.
     */
    @Test public void theSettingsProbeReadsIdsAndNames() {
        assertEquals("AAC", BluetoothTelemetry.codecFromStoredValue("1"));
        assertEquals("SBC", BluetoothTelemetry.codecFromStoredValue("0"));
        assertEquals("LDAC", BluetoothTelemetry.codecFromStoredValue("ldac"));
        assertEquals("aptX HD", BluetoothTelemetry.codecFromStoredValue("APTX_HD"));
        assertNull(BluetoothTelemetry.codecFromStoredValue(""));
        assertNull(BluetoothTelemetry.codecFromStoredValue(null));
        assertNull("an id outside the table is not a codec",
                BluetoothTelemetry.codecFromStoredValue("999"));
    }

    /**
     * The rate probe names a FAMILY, never a specific codec.
     *
     * SBC and AAC top out at 48 kHz, so a 96 kHz link is provably not them — but
     * LDAC, aptX HD, aptX Adaptive and LHDC all reach 96 kHz, so picking one
     * would be a guess. This crate has already shipped one wrong codec table by
     * guessing; the deduction stops at what it can prove.
     */
    @Test public void theRateProbeStopsAtWhatItCanProve() {
        assertEquals("Hi-Res", BluetoothTelemetry.inferFromRate(96000).codec);
        assertEquals("Hi-Res", BluetoothTelemetry.inferFromRate(88200).codec);
        assertNull("48 kHz is consistent with every codec, so it proves nothing",
                BluetoothTelemetry.inferFromRate(48000));
        assertNull(BluetoothTelemetry.inferFromRate(44100));
        assertNull(BluetoothTelemetry.inferFromRate(0));
    }

    /** Each probe declares where it stands, because the UI prints the label. */
    @Test public void provenanceIsCarriedAndLabelled() {
        BluetoothTelemetry.Probe link =
                new BluetoothTelemetry.Probe("AAC", BluetoothTelemetry.Origin.LINK);
        BluetoothTelemetry.Probe stored =
                new BluetoothTelemetry.Probe("LDAC", BluetoothTelemetry.Origin.STORED);
        BluetoothTelemetry.Probe inf =
                new BluetoothTelemetry.Probe("Hi-Res", BluetoothTelemetry.Origin.INFERRED);
        assertEquals("negotiated", link.label());
        assertTrue("a stored value says it may not be active",
                stored.label().contains("may not be active"));
        assertTrue("an inference says it is an inference",
                inf.label().contains("inferred"));
    }

    /**
     * Only the link and the HAL may name the codec on the one-line readout.
     *
     * This is the whole point of the provenance split: "LDAC" from a saved
     * preference is not a fact about what is playing, and printing it next to
     * the battery would present a guess as a measurement.
     */
    @Test public void onlyLiveSourcesReachTheNowPlayingLine() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        int i = t.indexOf("private void publish()");
        String body = t.substring(i, i + 1800);
        assertTrue("the HAL may supply the name", body.contains("Probe hal = probeAudioHal();"));
        assertFalse("stored preferences are never consulted for the line",
                body.contains("probeSettings()"));
        assertFalse("and neither is the rate inference",
                body.contains("inferFromRate"));
    }

    /**
     * The probe uses public API only.
     *
     * AudioManager.getParameters is ordinary SDK; SystemProperties is not in
     * android.jar at all, so the property probe stays out.
     */
    @Test public void theProbesUseOnlyPublicApi() throws IOException {
        String t = code(SRC + "BluetoothTelemetry.java");
        assertTrue("the HAL read is the public call", t.contains("am.getParameters("));
        assertFalse("SystemProperties is not public SDK and is not touched",
                t.contains("android.os.SystemProperties"));
    }

    /** Deep Info is where the provenance is visible. */
    @Test public void deepInfoShowsWhichProbeAnswered() throws IOException {
        String m = read(SRC + "MainActivity.java");
        // RENAMED: "BT link" -> "BT codec". The value is the negotiated codec, and
        // "link" promised more than the probe delivers (rate, bit depth and the
        // active profile were never part of it).
        assertTrue("a BT codec row exists",
                m.contains("sb.append(\"BT codec   \")"));
        assertTrue("and it names the source", m.contains("probe.label()"));
        assertTrue("with an honest fallback", m.contains("not supported by device"));
        assertFalse("the old label is gone",
                code(SRC + "MainActivity.java").contains("\"BT link    \""));
        assertFalse("and so is the old wording",
                code(SRC + "MainActivity.java").contains("not reported by this device"));
    }

    // ================================================ 6 · the two surfaces

    /** Now Playing gets the compact form; the sheet gets the labelled one. */
    @Test public void theTwoSurfacesUseDifferentRenderingOfOneTruth() throws IOException {
        String o = read(SRC + "OutputDevices.java");
        assertTrue("Now Playing folds the compact quality in",
                o.contains("quality(r)"));
        assertTrue("the compact flag", o.contains("BluetoothTelemetry.quality(r.bits, r.rate, false)"));
        assertTrue("the sheet asks for the labelled form",
                o.contains("BluetoothTelemetry.formatLink(bluetoothReading)"));

        String m = read(SRC + "MainActivity.java");
        assertTrue("the sheet prefers the labelled link detail",
                m.contains("String link = output.linkDetail();"));
        assertTrue("and falls back for every other route",
                m.contains("return output.outputFacts(this);"));
    }

    /**
     * The caption is repainted when the codec arrives, not just rewritten.
     *
     * If the sheet was opened before the link negotiated, the caption was added
     * empty. Filling it later requires making it visible again, which is why the
     * repaint sets visibility and not only text.
     */
    @Test public void theSheetCaptionReturnsWhenTheCodecArrives() throws IOException {
        String m = read(SRC + "MainActivity.java");
        assertTrue("made visible on arrival",
                m.contains("outputSheetCaption.setVisibility(View.VISIBLE)"));
        assertTrue("added hidden when there is nothing yet",
                m.contains("View.GONE : View.VISIBLE"));
    }
}
