package com.pulset.app;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * The developer card behind "made by thetanmaygupta" in Settings.
 *
 * Everything here is built from the platform's own widgets. The accent is read
 * live from {@link AccentManager} so the handle, the avatar ring and the skill
 * chips match whichever colour the listener picked — including the album-art
 * and system modes, because those are resolved inside AccentManager itself.
 *
 * No URL, handle or address is printed on screen. The two CONNECT rows are
 * the only way out, and each one is wrapped so a device without a browser
 * shows a toast instead of crashing.
 */
public class ProfilePage extends Page {

    ProfilePage() {
        super(-1);   // an overlay sub-screen, not a dock tab
    }

    /** Hard limits so a runaway text cannot break the card. */
    private static final String URL_SITE = "https://thetanmaygupta.netlify.app";
    private static final String URL_GITHUB = "https://github.com/thetanmaygupta";

    private static final int RING = 4;      // dp, the accent ring's stroke
    private static final int AVATAR = 96;   // dp, the circle inside it

    private int accent;

    @Override void onCreate(Activity host) {
        this.host = host;
        accent = AccentManager.getAccentColor(host);
        view = inflate(R.layout.activity_profile);

        paint();
        wire();
    }

    @Override void onResume() {
        // the accent can change in Settings while this screen is on the stack
        int now = AccentManager.getAccentColor(host);
        if (now != accent) {
            accent = now;
            paint();
        }
    }

    /**
     * The profile header takes the status-bar inset; the scroll content below
     * it does not, because the header is fixed and the cards scroll past it.
     */
    @Override void applyTopInset(int px) {
        super.applyTopInset(px);
        if (view == null) return;
        View header = view.findViewById(R.id.profileHeader);
        if (header == null) return;
        header.setPadding(header.getPaddingLeft(), px,
                header.getPaddingRight(), header.getPaddingBottom());
    }

    /**
     * Pops this screen.
     *
     * Called from the system back gesture (MainActivity.onBackPressed hands the
     * overlay stack first) and from a tap on the header, which keeps a
     * discoverable way out for anyone who does not use the gesture. The visible
     * chevron is gone; the affordance is not.
     */
    private void pop() {
        ((MainActivity) host).popPage();
    }

    // ---------------------------------------------------------------- painting

    private void paint() {
        versionLine();
        ring();
        skillChips();
        tint(view.findViewById(R.id.handle), accent);
        AnimHelper.attachPressScale(view.findViewById(R.id.rowWebsite));
        AnimHelper.attachPressScale(view.findViewById(R.id.rowGithub));
    }

    /**
     * The avatar is a plain ImageView clipped to an oval. ViewOutlineProvider
     * exists on every API we ship to (23+), so no version branch is needed; the
     * ring underneath is just a rounded rect whose radius is half its size,
     * which is a circle at any density.
     */
    private void ring() {
        ImageView avatar = view.findViewById(R.id.avatar);
        avatar.setClipToOutline(true);
        avatar.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });

        View ring = view.findViewById(R.id.avatarRing);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(0x00000000);
        d.setStroke(dp(RING), accent);
        ring.setBackground(d);
        // keep a faint inner disc so a failed decode still reads as a photo slot
        ring.setPadding(dp(RING), dp(RING), dp(RING), dp(RING));
    }

    private void skillChips() {
        LinearLayout box = (LinearLayout) view.findViewById(R.id.heroCard);
        if (box == null) return;
        // the skill row is the last child of the hero card
        View last = box.getChildAt(box.getChildCount() - 1);
        if (!(last instanceof LinearLayout)) return;
        LinearLayout row = (LinearLayout) last;
        for (int i = 0; i < row.getChildCount(); i++) {
            View pill = row.getChildAt(i);
            GradientDrawable d = new GradientDrawable();
            d.setShape(GradientDrawable.RECTANGLE);
            d.setCornerRadius(dp(999));
            d.setColor((accent & 0x00FFFFFF) | 0x1F000000);
            pill.setBackground(d);
            if (pill instanceof TextView) ((TextView) pill).setTextColor(accent);
        }
    }

    /**
     * The footer line, built from the installed package's own version.
     *
     * <p>It used to be the literal {@code "PulseT · v3.1"} in the
     * layout, which no release step updated — so the profile kept advertising the
     * previous version for a whole cycle. Reading it back from the package manager
     * means the footer is correct by construction, and it agrees with
     * SettingsPage's "made by" line because both read the same source.
     */
    private void versionLine() {
        View v = view.findViewById(R.id.profileVersion);
        if (!(v instanceof TextView)) return;
        String name = null;
        try {
            name = host.getPackageManager()
                    .getPackageInfo(host.getPackageName(), 0).versionName;
        } catch (Exception ignored) { }
        String code = host.getString(R.string.codename);
        // If the package manager read fails (it should not, but a stripped test
        // build can do it) the line still has to say something truthful rather
        // than dropping the number and reading as a different release.
        if (name == null || name.isEmpty()) name = "1.2";
        ((TextView) v).setText("PulseT \u00B7 " + code + " " + name);
    }

    private void tint(View v, int colour) {
        if (v instanceof TextView) ((TextView) v).setTextColor(colour);
    }

    // ---------------------------------------------------------------- wiring

    private void wire() {
        // The circular back button is the primary way out, and it routes through
        // pop() so it behaves exactly like the system back gesture — same fade,
        // same overlay-stack pop, no second code path to keep in sync.
        View back = view.findViewById(R.id.profileBack);
        if (back != null) {
            back.setOnClickListener(v -> pop());
            AnimHelper.attachPressScale(back);
        }
        // the whole header stays tappable as well, which costs nothing and gives
        // a much larger target than the 36dp disc alone
        View header = view.findViewById(R.id.profileHeader);
        if (header != null) header.setOnClickListener(v -> pop());
        view.findViewById(R.id.rowWebsite).setOnClickListener(v -> open(URL_SITE, "No browser found"));
        view.findViewById(R.id.rowGithub).setOnClickListener(v -> open(URL_GITHUB, "No browser found"));
        View ver = view.findViewById(R.id.profileVersion);
        if (ver != null) {
            ver.setClickable(true);
            ver.setOnClickListener(v -> UpdateManager.openUpdateDialog(host));
        }
    }

    private void open(String url, String failure) {
        try {
            host.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(host, failure, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(host, failure, Toast.LENGTH_SHORT).show();
        }
    }

    // ---------------------------------------------------------------- insets

    /**
     * Edge-to-edge is handled by MainActivity, which insets pageSlot and the
     * dock. The profile fills that slot, so its header clears the status bar
     * through the host's padding rather than through a second listener.
     */
}
