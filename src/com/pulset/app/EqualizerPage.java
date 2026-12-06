package com.pulset.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ViewFlipper;

import java.util.ArrayList;

/**
 * Full-screen equalizer page (tab 1 of four). Switches cleanly across three
 * dedicated Dark OLED DSP views via ViewFlipper:
 *   1. Graphic EQ (Preamp, 5-band faders, response curve, Equ & presets)
 *   2. Tone & Spatial (Bass & Treble rotary dials, Virtualizer width, L/R balance)
 *   3. Output & Dynamics (Limiter & LoudnessEnhancer gain, Headroom meter, ReplayGain, device badge)
 */
public class EqualizerPage extends Page {

    EqualizerPage() {
        super(MainActivity.TAB_EQUALIZER);
    }

    private Prefs prefs;
    private PlayerService service;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private ViewFlipper viewFlipper;
    private BandSlider preamp;
    private BandSlider[] bands = new BandSlider[0];
    private TextView[] bandValues = new TextView[0];
    private TextView txtPreamp, txtBass, txtTreble, txtPreset;
    private TextView txtVirtualizer, txtBalance, txtLoudness, txtHeadroom, txtOutputDevice;
    private ImageView icOutputDevice;
    private View outputDeviceBadge;
    /** The one-line state of the chain at the foot of the page. */
    private TextView txtSummary;
    private Knob knobBass, knobTreble, knobLoudness;
    private HorizontalDspSlider seekVirtualizer, seekBalance;
    private HeadroomMeterView headroomMeter;
    private EqCurveView curve;

    private TextView pillEqu, pillTone, pillLimit;
    private TextView pillRgOff, pillRgTrack, pillRgAlbum;
    private View modeGraphic, modeTone, modeLimit;
    private ImageView icModeGraphic, icModeTone, icModeLimit;

    private int bandCount = 5;
    private int rangeMin = -15, rangeMax = 15;   // dB, from the effect
    private int[] freqs = {60, 230, 910, 3600, 14000};
    private boolean suppress = false;            // guards writes while we render

    @Override
    void onCreate(Activity host) {
        this.host = host;
        prefs = new Prefs(host);
        view = inflate(R.layout.activity_equalizer);

        service = PlayerService.peek();
        bindViews();
        buildBands();
        wireModes();
        wirePills();
        wireKnobs();
        wireSpatialAndOutput();
        renderFromPrefs();
        renderMode();
        applyAccentToViews();
        String preset = q(prefs.eqPreset());
        if (txtPreset != null) txtPreset.setText(eqEnabled() ? preset : "Flat");
    }

    @Override
    void onHide() {
        if (curve != null) curve.setLayerType(View.LAYER_TYPE_NONE, null);
        super.onHide();
    }

    @Override
    void onShow() {
        if (curve != null) curve.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        renderOutputDevice();
        renderHeadroomMeter();
        super.onShow();
    }

    @Override
    void applyTopInset(int px) {
        super.applyTopInset(px);
        if (view == null) return;
        View header = view.findViewById(R.id.eqHeaderRow);
        if (header == null) return;
        header.setPadding(header.getPaddingLeft(), px,
                header.getPaddingRight(), header.getPaddingBottom());
    }

    @Override
    void onResume() {
        service = PlayerService.peek();
        applyAccentToViews();
        renderOutputDevice();
        renderHeadroomMeter();
        renderReplayGainPills();
    }

    private void applyAccentToViews() {
        int a = accentOf();
        if (preamp != null) preamp.setAccent(a);
        if (bands != null) for (BandSlider b : bands) if (b != null) b.setAccent(a);
        if (knobBass != null) knobBass.setAccent(a);
        if (knobTreble != null) knobTreble.setAccent(a);
        if (knobLoudness != null) knobLoudness.setAccent(a);
        if (seekVirtualizer != null) seekVirtualizer.setAccent(a);
        if (seekBalance != null) seekBalance.setAccent(a);
        if (headroomMeter != null) headroomMeter.setAccent(a);
        if (curve != null) curve.setAccent(a);
        renderReplayGainPills();
        renderOutputDevice();
    }

    @Override
    void onPause() {
        saveAll();
    }

    private static String q(String s) {
        return s == null || s.isEmpty() ? "Flat" : s;
    }

    private boolean eqEnabled() { return prefs.eqEnabled(); }

    // ------------------------------------------------------------------ binding

    private void bindViews() {
        viewFlipper = view.findViewById(R.id.eqViewFlipper);
        preamp = view.findViewById(R.id.preampSlider);
        txtPreamp = view.findViewById(R.id.txtPreamp);
        curve = view.findViewById(R.id.eqCurve);
        txtPreset = view.findViewById(R.id.pillPreset);
        knobBass = view.findViewById(R.id.knobBass);
        knobTreble = view.findViewById(R.id.knobTreble);
        knobLoudness = view.findViewById(R.id.knobLoudness);
        txtBass = view.findViewById(R.id.txtBass);
        txtTreble = view.findViewById(R.id.txtTreble);
        txtVirtualizer = view.findViewById(R.id.txtVirtualizer);
        txtBalance = view.findViewById(R.id.txtBalance);
        txtLoudness = view.findViewById(R.id.txtLoudness);
        txtHeadroom = view.findViewById(R.id.txtHeadroom);
        txtOutputDevice = view.findViewById(R.id.txtOutputDevice);
        icOutputDevice = view.findViewById(R.id.icOutputDevice);
        outputDeviceBadge = view.findViewById(R.id.outputDeviceBadge);

        seekVirtualizer = view.findViewById(R.id.seekVirtualizer);
        seekBalance = view.findViewById(R.id.seekBalance);
        headroomMeter = view.findViewById(R.id.eqHeadroomMeter);

        pillEqu = view.findViewById(R.id.pillEqu);
        pillTone = view.findViewById(R.id.pillTone);
        pillLimit = view.findViewById(R.id.pillLimit);
        pillRgOff = view.findViewById(R.id.pillRgOff);
        pillRgTrack = view.findViewById(R.id.pillRgTrack);
        pillRgAlbum = view.findViewById(R.id.pillRgAlbum);

        modeGraphic = view.findViewById(R.id.eqModeGraphic);
        modeTone = view.findViewById(R.id.eqModeTone);
        modeLimit = view.findViewById(R.id.eqModeLimit);
        icModeGraphic = view.findViewById(R.id.icEqModeGraphic);
        icModeTone = view.findViewById(R.id.icEqModeTone);
        icModeLimit = view.findViewById(R.id.icEqModeLimit);

        txtSummary = view.findViewById(R.id.txtEqSummary);
        bindResetPill();

        view.findViewById(R.id.btnEqMore).setOnClickListener(v -> showMoreDialog());
        for (int id : new int[]{R.id.eqModeGraphic, R.id.eqModeTone, R.id.eqModeLimit,
                R.id.btnEqMore, R.id.pillRgOff, R.id.pillRgTrack, R.id.pillRgAlbum}) {
            View v = view.findViewById(id);
            if (v != null) AnimHelper.attachPressScale(v);
        }
    }

    /** Reads the device band map once, then builds one fader per real band. */
    private void buildBands() {
        if (service != null) {
            bandCount = service.eqBandCount();
            freqs = service.eqBandFreqs();
            int[] r = service.eqLevelRangeMb();
            rangeMin = Math.round(r[0] / 100f);
            rangeMax = Math.round(r[1] / 100f);
        }
        if (bandCount <= 0) bandCount = 1;
        if (freqs == null || freqs.length < bandCount) {
            int[] fb = {60, 230, 910, 3600, 14000};
            int[] copy = new int[bandCount];
            for (int i = 0; i < bandCount; i++) copy[i] = i < fb.length ? fb[i] : 16000;
            freqs = copy;
        }

        LinearLayout box = view.findViewById(R.id.bandBox);
        box.removeAllViews();
        bands = new BandSlider[bandCount];
        bandValues = new TextView[bandCount];

        String[] levels = prefs.eqLevels().split(",");

        for (int i = 0; i < bandCount; i++) {
            final int idx = i;

            LinearLayout col = new LinearLayout(host);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            box.addView(col, clp);

            BandSlider bs = new BandSlider(host);
            bs.config(rangeMin, rangeMax, 0, true);
            col.addView(bs, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

            TextView f = new TextView(host);
            f.setText(shortFreq(freqs[i]));
            f.setTextColor(ThemeManager.text2(host));
            f.setTextSize(10.5f);
            f.setGravity(Gravity.CENTER);
            f.setSingleLine(true);
            f.setTypeface(Utils.font(host, Utils.JOST_MEDIUM));
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.topMargin = dp(6);
            col.addView(f, flp);

            TextView v = new TextView(host);
            v.setText("0.0");
            v.setTextColor(ThemeManager.text3(host));
            v.setTextSize(9.5f);
            v.setGravity(Gravity.CENTER);
            v.setSingleLine(true);
            LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vlp.topMargin = dp(1);
            col.addView(v, vlp);

            int start = 0;
            if (idx < levels.length) {
                try { start = Math.round(Float.parseFloat(levels[idx].trim())); }
                catch (Exception ignored) { }
            }
            bs.setValue(start);
            v.setText(fmtDb(start));

            bs.setListener((value, fromUser) -> {
                bandValues[idx].setText(fmtDb(value));
                if (!fromUser || suppress) return;
                prefs.setEqEnabled(true);
                prefs.setEqPreset("Custom");
                txtPreset.setText("Custom");
                pushLevels();
                paintCurve();
                renderSummary();
                renderHeadroomMeter();
            });

            bands[i] = bs;
            bandValues[i] = v;
        }

        // preamp
        preamp.config(-12, 12, Math.round(prefs.eqPreamp()), true);
        txtPreamp.setText(String.format(java.util.Locale.US, "%.1f", prefs.eqPreamp()));
        preamp.setListener((value, fromUser) -> {
            txtPreamp.setText(String.format(java.util.Locale.US, "%.1f", (float) value));
            if (!fromUser || suppress) return;
            prefs.setEqPreamp(value);
            applyEngine();
            paintCurve();
            renderHeadroomMeter();
        });

        paintCurve();
    }

    private void wireModes() {
        modeGraphic.setOnClickListener(v -> { prefs.setEqMode("graphic"); renderMode(); });
        modeTone.setOnClickListener(v -> { prefs.setEqMode("tone"); renderMode(); });
        modeLimit.setOnClickListener(v -> { prefs.setEqMode("limit"); renderMode(); });
    }

    private void wirePills() {
        pillEqu.setOnClickListener(v -> {
            boolean on = !prefs.eqEnabled();
            prefs.setEqEnabled(on);
            applyEngine();
            txtPreset.setText(on ? q(prefs.eqPreset()) : "Flat");
            renderMode();
        });
        pillTone.setOnClickListener(v -> {
            boolean wasTone = "tone".equals(prefs.eqMode());
            if (wasTone && (prefs.eqBass() > 0 || prefs.eqTreble() > 0)) {
                prefs.setEqBass(0);
                prefs.setEqTreble(0);
                renderFromPrefs();
                applyEngine();
            } else {
                prefs.setEqEnabled(true);
                prefs.setEqMode("tone");
            }
            renderMode();
            showToneHint();
        });
        pillLimit.setOnClickListener(v -> {
            boolean on = !prefs.eqLimit();
            prefs.setEqLimit(on);
            prefs.setEqMode("limit");
            renderMode();
            applyEngine();
        });
        txtPreset.setOnClickListener(v -> showPresetDialog());
        prefs.setEqMode(prefs.eqMode());
    }

    private void showToneHint() {
        // deliberately empty: the highlighted pill and the labelled knobs are
        // the whole message
    }

    private void wireKnobs() {
        knobBass.setValue(prefs.eqBass());
        knobTreble.setValue(prefs.eqTreble());
        txtBass.setText(prefs.eqBass() + "%");
        txtTreble.setText(prefs.eqTreble() + "%");

        knobBass.setListener(new Knob.Listener() {
            @Override public void onValueChanged(int value, boolean fromUser) {
                txtBass.setText(value + "%");
                if (!fromUser || suppress) return;
                prefs.setEqBass(value);
                enableToneFor(value);
                applyEngine();
                paintCurve();
                renderHeadroomMeter();
                renderSummary();
            }
            @Override public void onStart(int value) {
                enableToneFor(value);
                renderSummary();
            }
        });
        knobTreble.setListener(new Knob.Listener() {
            @Override public void onValueChanged(int value, boolean fromUser) {
                txtTreble.setText(value + "%");
                if (!fromUser || suppress) return;
                prefs.setEqTreble(value);
                enableToneFor(value);
                applyEngine();
                paintCurve();
                renderHeadroomMeter();
                renderSummary();
            }
            @Override public void onStart(int value) {
                enableToneFor(value);
                renderSummary();
            }
        });
    }

    private void wireSpatialAndOutput() {
        if (seekVirtualizer != null) {
            seekVirtualizer.config(0, 100, prefs.eqVirtualizer(), false);
            seekVirtualizer.setListener((value, fromUser) -> {
                if (txtVirtualizer != null) {
                    txtVirtualizer.setText(value + "%");
                    txtVirtualizer.setTextColor(value > 0 ? accentOf() : ThemeManager.text2(host));
                }
                if (!fromUser || suppress) return;
                prefs.setEqVirtualizer(value);
                applyEngine();
                renderSummary();
            });
        }

        if (seekBalance != null) {
            seekBalance.config(-100, 100, prefs.eqBalance(), true);
            seekBalance.setListener((value, fromUser) -> {
                updateBalanceLabel(value);
                if (!fromUser || suppress) return;
                prefs.setEqBalance(value);
                applyEngine();
            });
        }

        if (knobLoudness != null) {
            knobLoudness.setValue(prefs.eqLoudnessGain());
            updateLoudnessLabel(prefs.eqLoudnessGain());
            knobLoudness.setListener(new Knob.Listener() {
                @Override public void onValueChanged(int value, boolean fromUser) {
                    updateLoudnessLabel(value);
                    if (!fromUser || suppress) return;
                    prefs.setEqLoudnessGain(value);
                    if (value > 0 && !prefs.eqLimit()) {
                        prefs.setEqLimit(true);
                        paintPill(pillLimit, true);
                    }
                    applyEngine();
                    renderHeadroomMeter();
                    renderSummary();
                }
                @Override public void onStart(int value) {
                    if (value > 0 && !prefs.eqLimit()) {
                        prefs.setEqLimit(true);
                        paintPill(pillLimit, true);
                    }
                    renderSummary();
                }
            });
        }

        if (pillRgOff != null) {
            pillRgOff.setOnClickListener(v -> selectReplayGain(Prefs.RG_OFF));
        }
        if (pillRgTrack != null) {
            pillRgTrack.setOnClickListener(v -> selectReplayGain(Prefs.RG_TRACK));
        }
        if (pillRgAlbum != null) {
            pillRgAlbum.setOnClickListener(v -> selectReplayGain(Prefs.RG_ALBUM));
        }
    }

    private void selectReplayGain(String mode) {
        prefs.setReplayGainMode(mode);
        PlayerService s = PlayerService.peek();
        if (s != null) {
            service = s;
            s.setReplayGainMode(mode);
        }
        renderReplayGainPills();
        renderHeadroomMeter();
        renderSummary();
    }

    private void enableToneFor(int value) {
        if (value <= 0) return;
        prefs.setEqEnabled(true);
        if (!"tone".equals(prefs.eqMode())) {
            prefs.setEqMode("tone");
        }
        renderMode();
    }

    // ------------------------------------------------------------------ rendering

    private void renderFromPrefs() {
        suppress = true;
        try {
            String[] levels = prefs.eqLevels().split(",");
            for (int i = 0; i < bands.length; i++) {
                int db = 0;
                if (i < levels.length) {
                    try { db = Math.round(Float.parseFloat(levels[i].trim())); }
                    catch (Exception ignored) { }
                }
                bands[i].setValue(db);
                bandValues[i].setText(fmtDb(db));
            }
            preamp.setValue(Math.round(prefs.eqPreamp()));
            txtPreamp.setText(String.format(java.util.Locale.US, "%.1f", prefs.eqPreamp()));
            knobBass.setValue(prefs.eqBass());
            knobTreble.setValue(prefs.eqTreble());
            txtBass.setText(prefs.eqBass() + "%");
            txtTreble.setText(prefs.eqTreble() + "%");
            if (seekVirtualizer != null) {
                int virt = prefs.eqVirtualizer();
                seekVirtualizer.setValue(virt);
                if (txtVirtualizer != null) {
                    txtVirtualizer.setText(virt + "%");
                    txtVirtualizer.setTextColor(virt > 0 ? accentOf() : ThemeManager.text2(host));
                }
            }
            if (seekBalance != null) {
                int bal = prefs.eqBalance();
                seekBalance.setValue(bal);
                updateBalanceLabel(bal);
            }
            if (knobLoudness != null) {
                int loud = prefs.eqLoudnessGain();
                knobLoudness.setValue(loud);
                updateLoudnessLabel(loud);
            }
            renderReplayGainPills();
            renderOutputDevice();
            renderHeadroomMeter();
        } finally {
            suppress = false;
        }
        paintCurve();
    }

    private void renderMode() {
        String mode = prefs.eqMode();
        boolean graphic = "graphic".equals(mode);
        boolean tone = "tone".equals(mode);
        boolean limit = "limit".equals(mode);

        paintMode(modeGraphic, icModeGraphic, graphic);
        paintMode(modeTone, icModeTone, tone);
        paintMode(modeLimit, icModeLimit, limit);

        if (viewFlipper != null) {
            int targetChild = tone ? 1 : (limit ? 2 : 0);
            if (viewFlipper.getDisplayedChild() != targetChild) {
                viewFlipper.setDisplayedChild(targetChild);
            }
        }

        paintPill(pillEqu, prefs.eqEnabled());
        paintPill(pillTone, tone);
        paintPill(pillLimit, prefs.eqLimit());

        setRackAlpha(view.findViewById(R.id.bandBox), prefs.eqEnabled());
        setRackAlpha(view.findViewById(R.id.toneRack), tone);
        setRackAlpha(view.findViewById(R.id.limitRack), prefs.eqLimit() || prefs.eqLoudnessGain() > 0);

        if (limit) {
            renderOutputDevice();
            renderHeadroomMeter();
            renderReplayGainPills();
        }

        renderSummary();
    }

    private void updateBalanceLabel(int bal) {
        if (txtBalance == null) return;
        if (bal == 0) {
            txtBalance.setText("Center");
            txtBalance.setTextColor(ThemeManager.text2(host));
        } else if (bal < 0) {
            txtBalance.setText("L " + Math.abs(bal) + "%");
            txtBalance.setTextColor(accentOf());
        } else {
            txtBalance.setText("R " + bal + "%");
            txtBalance.setTextColor(accentOf());
        }
    }

    private void updateLoudnessLabel(int pct) {
        if (txtLoudness == null) return;
        float db = (pct / 100f) * 12f;
        txtLoudness.setText(String.format(java.util.Locale.US, "%d%% \u00B7 +%.1f dB", pct, db));
    }

    private void renderReplayGainPills() {
        if (pillRgOff == null || pillRgTrack == null || pillRgAlbum == null) return;
        String rg = prefs.replayGainMode();
        paintPill(pillRgOff, Prefs.RG_OFF.equals(rg));
        paintPill(pillRgTrack, Prefs.RG_TRACK.equals(rg));
        paintPill(pillRgAlbum, Prefs.RG_ALBUM.equals(rg));
    }

    private void renderOutputDevice() {
        if (txtOutputDevice == null || host == null) return;
        OutputDevices out = OutputDevices.current(host);
        String label = out.formatOutputLine(host);
        if (label == null || label.isEmpty()) label = out.name;
        txtOutputDevice.setText(label);
        if (icOutputDevice != null) {
            int iconRes;
            switch (out.kind) {
                case OutputDevices.USB: iconRes = R.drawable.ic_usb_dac; break;
                case OutputDevices.BLUETOOTH: iconRes = R.drawable.ic_bluetooth; break;
                case OutputDevices.WIRED: iconRes = R.drawable.ic_headphones_out; break;
                default: iconRes = R.drawable.ic_speaker; break;
            }
            icOutputDevice.setImageResource(iconRes);
            icOutputDevice.setColorFilter(out.isExternal() ? accentOf() : ThemeManager.text2(host));
        }
        if (outputDeviceBadge != null) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.RECTANGLE);
            g.setCornerRadius(dp(12));
            g.setColor(0xFF141418);
            if (out.isExternal()) {
                g.setStroke(Math.max(1, dp(1)), ThemeManager.alpha(accentOf(), 0x55));
            }
            outputDeviceBadge.setBackground(g);
        }
    }

    private void renderHeadroomMeter() {
        if (headroomMeter == null || txtHeadroom == null) return;
        float maxBandBoost = 0f;
        if (prefs.eqEnabled()) {
            for (BandSlider b : bands) {
                if (b != null) maxBandBoost = Math.max(maxBandBoost, b.value());
            }
            maxBandBoost += prefs.eqPreamp();
        }
        float toneBoost = Math.max(prefs.eqBass(), prefs.eqTreble()) / 100f * 6f;
        float loudnessDb = (prefs.eqLimit() || prefs.eqLoudnessGain() > 0)
                ? Math.max(prefs.eqLimit() ? 2.5f : 0f, prefs.eqLoudnessGain() / 100f * 12f)
                : 0f;
        float rgTrimDb = 0f;
        String rg = prefs.replayGainMode();
        if (Prefs.RG_TRACK.equals(rg)) rgTrimDb = ReplayGain.DEFAULT_TRACK_LEVEL_DB;
        else if (Prefs.RG_ALBUM.equals(rg)) rgTrimDb = ReplayGain.DEFAULT_ALBUM_LEVEL_DB;

        float estimatedPeakDb = -6.0f + Math.max(0f, maxBandBoost) + toneBoost * 0.5f
                + loudnessDb * 0.65f + rgTrimDb;
        headroomMeter.setPeakDb(estimatedPeakDb);

        float headroomLeft = -estimatedPeakDb;
        if (estimatedPeakDb > 0.3f) {
            txtHeadroom.setText(String.format(java.util.Locale.US,
                    "+%.1f dB \u00B7 Clipping Risk", estimatedPeakDb));
            txtHeadroom.setTextColor(0xFFEF5350);
        } else if (estimatedPeakDb > -2.5f) {
            txtHeadroom.setText(String.format(java.util.Locale.US,
                    "%.1f dB \u00B7 Hot", estimatedPeakDb));
            txtHeadroom.setTextColor(0xFFF5A623);
        } else {
            txtHeadroom.setText(String.format(java.util.Locale.US,
                    "+%.1f dB headroom \u00B7 Clean", Math.max(0f, headroomLeft)));
            txtHeadroom.setTextColor(accentOf());
        }
    }

    private void paintMode(View box, ImageView icon, boolean on) {
        if (!on) {
            box.setBackgroundResource(0);
            icon.setColorFilter(ThemeManager.text2(host));
            return;
        }
        int accent = accentOf();
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(16));
        g.setColor(ThemeManager.alpha(accent, 0x33));
        box.setBackground(g);
        icon.setColorFilter(accent);
    }

    private void paintPill(TextView pill, boolean on) {
        if (pill == null) return;
        if (!on) {
            pill.setBackgroundResource(R.drawable.bg_eq_pill);
            pill.setTextColor(ThemeManager.text(host));
            return;
        }
        int accent = accentOf();
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.RECTANGLE);
        g.setCornerRadius(dp(17));
        g.setColor(ThemeManager.alpha(accent, 0x26));
        g.setStroke(Math.max(1, (int) dp(1)), accent);
        pill.setBackground(g);
        pill.setTextColor(accent);
    }

    private int accentOf() { return AccentManager.getAccentColor(host); }

    private void setRackAlpha(View rack, boolean active) {
        if (rack == null) return;
        rack.animate().cancel();
        rack.animate().alpha(active ? 1f : 0.42f).setDuration(160).start();
    }

    private void paintCurve() {
        float[] g = new float[bands.length];
        float preampDb = prefs.eqPreamp();
        int bass = prefs.eqBass(), treble = prefs.eqTreble();
        for (int i = 0; i < bands.length; i++) {
            float pos = bands.length > 1 ? (float) i / (bands.length - 1) : 0f;
            float tilt = (bass / 100f * 6f) * (1f - pos) + (treble / 100f * 6f) * pos;
            g[i] = bands[i].value() + preampDb + tilt;
        }
        curve.setGains(g, rangeMin, rangeMax);
    }

    // ------------------------------------------------------------------ persistence

    private void pushLevels() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bands.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(bands[i].value());
        }
        prefs.setEqLevels(sb.toString());
        applyEngine();
    }

    private void saveAll() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bands.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(bands[i].value());
        }
        prefs.setEqLevels(sb.toString());
        prefs.setEqPreamp(preamp.value());
        prefs.setEqBass(knobBass.value());
        prefs.setEqTreble(knobTreble.value());
        if (seekVirtualizer != null) prefs.setEqVirtualizer(seekVirtualizer.value());
        if (seekBalance != null) prefs.setEqBalance(seekBalance.value());
        if (knobLoudness != null) prefs.setEqLoudnessGain(knobLoudness.value());
        applyEngine();
    }

    private void applyEngine() {
        PlayerService s = PlayerService.peek();
        if (s != null) {
            service = s;
            s.applyEqSettings();
        }
    }

    // ------------------------------------------------------------------ dialogs

    private static final String[][] PRESETS = {
            {"Flat", "0,0,0,0,0"},
            {"Bass Boost", "8,5,0,-2,1"},
            {"Treble Boost", "-2,0,2,6,8"},
            {"Vocal", "-2,1,6,4,0"},
            {"Rock", "5,3,-1,3,6"},
            {"Electronic", "6,4,-1,4,7"},
    };

    private void showPresetDialog() {
        final String[] labels = new String[PRESETS.length + 1];
        for (int i = 0; i < PRESETS.length; i++) labels[i] = PRESETS[i][0];
        labels[PRESETS.length] = "Custom (current)";

        new AlertDialog.Builder(host)
                .setTitle("Preset")
                .setItems(labels, (d, which) -> {
                    if (which >= PRESETS.length) {
                        prefs.setEqPreset("Custom");
                        txtPreset.setText("Custom");
                        return;
                    }
                    String[] pr = PRESETS[which];
                    prefs.setEqLevels(pr[1]);
                    prefs.setEqPreset(pr[0]);
                    prefs.setEqEnabled(true);
                    txtPreset.setText(pr[0]);
                    renderFromPrefs();
                    applyEngine();
                    paintPill(pillEqu, true);
                    renderSummary();
                })
                .show();
    }

    private void showMoreDialog() {
        ArrayList<String> items = new ArrayList<>();
        items.add(prefs.eqEnabled() ? "Turn equalizer off" : "Turn equalizer on");
        items.add(prefs.eqLimit() ? "Turn limiter off" : "Turn limiter on");
        items.add("Reset to flat");
        items.add("Reset preamp and knobs");
        final String[] arr = items.toArray(new String[0]);

        new AlertDialog.Builder(host)
                .setTitle("Equalizer")
                .setItems(arr, (d, which) -> {
                    switch (which) {
                        case 0:
                            prefs.setEqEnabled(!prefs.eqEnabled());
                            applyEngine();
                            paintPill(pillEqu, prefs.eqEnabled());
                            txtPreset.setText(prefs.eqEnabled() ? q(prefs.eqPreset()) : "Flat");
                            renderSummary();
                            renderHeadroomMeter();
                            break;
                        case 1:
                            prefs.setEqLimit(!prefs.eqLimit());
                            applyEngine();
                            renderMode();
                            renderHeadroomMeter();
                            break;
                        case 2:
                            prefs.setEqLevels("0,0,0,0,0");
                            prefs.setEqPreset("Flat");
                            prefs.setEqEnabled(true);
                            txtPreset.setText("Flat");
                            renderFromPrefs();
                            applyEngine();
                            renderSummary();
                            break;
                        default:
                            prefs.setEqPreamp(0f);
                            prefs.setEqBass(0);
                            prefs.setEqTreble(0);
                            prefs.setEqVirtualizer(0);
                            prefs.setEqBalance(0);
                            prefs.setEqLoudnessGain(0);
                            renderFromPrefs();
                            applyEngine();
                            renderSummary();
                            break;
                    }
                })
                .show();
    }

    private void bindResetPill() {
        TextView reset = view.findViewById(R.id.btnResetEq);
        if (reset == null) return;
        AnimHelper.attachPressScale(reset);
        reset.setOnClickListener(v -> resetEq());
    }

    private void resetEq() {
        prefs.setEqLevels("0,0,0,0,0");
        prefs.setEqPreamp(0f);
        prefs.setEqBass(0);
        prefs.setEqTreble(0);
        prefs.setEqVirtualizer(0);
        prefs.setEqBalance(0);
        prefs.setEqLoudnessGain(0);
        prefs.setEqPreset("Flat");
        prefs.setEqEnabled(true);
        txtPreset.setText("Flat");
        renderFromPrefs();
        applyEngine();
        paintCurve();
        renderMode();
    }

    private void renderSummary() {
        if (txtSummary == null) return;
        StringBuilder sb = new StringBuilder();
        boolean on = prefs.eqEnabled();
        sb.append(on ? "Equ on" : "Equ off");

        String mode = prefs.eqMode();
        if ("tone".equals(mode)) {
            sb.append(" \u00B7 Tone ").append(prefs.eqBass()).append("%/")
              .append(prefs.eqTreble()).append("%");
            if (prefs.eqVirtualizer() > 0) {
                sb.append(" \u00B7 Width ").append(prefs.eqVirtualizer()).append("%");
            }
        } else if ("limit".equals(mode)) {
            sb.append(" \u00B7 Loud ").append(prefs.eqLoudnessGain()).append("%");
        } else {
            sb.append(" \u00B7 Graphic");
        }
        sb.append(" \u00B7 Limiter ").append(prefs.eqLimit() ? "on" : "off");

        txtSummary.setText(sb.toString());
        txtSummary.setTextColor(on ? accentOf() : ThemeManager.text2(host));
    }

    // ------------------------------------------------------------------ helpers

    private static String fmtDb(int db) {
        if (db == 0) return "0.0";
        return (db > 0 ? "+" : "") + String.format(java.util.Locale.US, "%.1f", (float) db);
    }

    private static String shortFreq(int hz) {
        if (hz >= 1000) {
            float k = hz / 1000f;
            return (k == Math.round(k) ? String.valueOf((int) k) : String.format(
                    java.util.Locale.US, "%.1f", k)) + "K";
        }
        return String.valueOf(hz);
    }

    private void toast(String msg) { Toast.makeText(host, msg, Toast.LENGTH_SHORT).show(); }

    @Override void onThemeChanged() {
        applyAccentToViews();
        ((MainActivity) host).repaintSurfaces(view);
        renderMode();
    }
}
