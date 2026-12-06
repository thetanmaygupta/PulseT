package com.pulset.app;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.view.View;
import android.widget.ImageView;
import android.widget.SeekBar;
import android.widget.TextView;

/**
 * The docked mini player, wired against a PlayerService.
 *
 * <p>One implementation for every screen that docks it: the library pages in
 * MainActivity, all of BrowseActivity's grids and detail lists, and the
 * Equalizer. The layout it binds to is {@code res/layout/mini_player.xml}.
 *
 * <h3>What it keeps in sync</h3>
 * <ul>
 *   <li>Title, artist/specs line and cover thumbnail on every track change</li>
 *   <li>Play/pause glyph on every state change</li>
 *   <li>The accent-tinted progress bar, advanced by the screen's own ticker</li>
 * </ul>
 *
 * <h3>Why the ticker lives with the screen</h3>
 * The progress bar has to move continuously, and Android has no free
 * "position changed" callback for MediaPlayer. Rather than start a Handler here
 * (which would need its own lifecycle management, and would be a second timer on
 * screens that already have one), the screen calls {@link #syncProgress()} from
 * the ticker it already runs. MainActivity calls it from updateProgress();
 * BrowseActivity and EqualizerActivity call it from their own.
 */
final class MiniPlayer {

    /** The host's live service, or null. Hoisted above its users. */
    interface ServiceLookup { PlayerService get(); }

    /** Accent colour applied to the progress bar and the play circle. */
    private int accent = AccentManager.DEFAULT;

    private final Activity host;
    private final View card;
    private final ImageView thumb;
    private final TextView title;
    private final TextView format;
    private final View playBtn;
    private final ImageView playIcon;
    /**
     * The progress line. Round AC replaced the thumbless SeekBar with this: a
     * View that draws its own 3.5dp track and fill, so the appearance no longer
     * depends on ProgressBar's LayerDrawable plumbing (see MiniProgressView).
     */
    private final MiniProgressView seek;

    /** The two 10sp timestamps flanking the bar. */
    private final TextView elapsed;
    private final TextView remain;

    /**
     * Prev/next, borderless. They take the same tap-vs-hold gesture the main
     * transport does, so a hold scrubs here too rather than skipping repeatedly.
     */
    private final View prevBtn;
    private final View nextBtn;

    private String shownKey;     // which track's artwork is currently loaded
    private boolean goneWhenIdle = true;

    /**
     * When false, {@link #bind} never touches the card's visibility.
     *
     * This is the fix for the mini player reappearing on Now Playing: that page
     * hides it with selectTab(), but bind() used to force VISIBLE on every
     * track change, so one song transition brought it back and it ate the height
     * the speaker line needed. A host that owns the visibility sets this and
     * calls {@link #setShown(boolean)} itself.
     */
    private boolean ownsVisibility = true;

    /**
     * Binds to an inflated mini player.
     *
     * Every lookup is null-guarded. A host might pass a card that is missing a
     * view (a variant layout, an <include> that failed to expand, a future edit)
     * and no single missing child should crash an entire screen — the mini
     * player is decoration on top of the content, and a partially-drawn card is
     * always better than a NullPointerException on tap.
     */
    MiniPlayer(Activity host, View card) {
        this.host = host;
        this.card = card;
        if (card == null) {
            this.thumb = null;
            this.title = null;
            this.format = null;
            this.playBtn = null;
            this.playIcon = null;
            this.seek = null;
            this.elapsed = null;
            this.remain = null;
            this.prevBtn = null;
            this.nextBtn = null;
            return;
        }
        applyTheme();
        this.thumb = card.findViewById(R.id.miniThumb);
        this.title = card.findViewById(R.id.miniTitle);
        // Round V item 5: the docked track title is bold, matching the list
        if (this.title != null) {
            this.title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        }
        this.format = card.findViewById(R.id.miniFormat);
        this.playBtn = card.findViewById(R.id.miniPlayBtn);
        this.playIcon = card.findViewById(R.id.miniPlay);
        this.seek = card.findViewById(R.id.miniSeek);
        this.elapsed = card.findViewById(R.id.miniElapsed);
        this.remain = card.findViewById(R.id.miniRemain);
        this.prevBtn = card.findViewById(R.id.miniPrevBtn);
        this.nextBtn = card.findViewById(R.id.miniNextBtn);
        // The view paints its own track and starts on the default accent, so
        // there is no window where the bar is invisible while waiting for the
        // host's first theme pass.
    }

    /**
     * Rebuilds the card's two bands for the current theme.
     *
     * bg_mini_top.xml and bg_mini_bottom.xml are concrete dark fills: a drawable
     * <solid> cannot hold a theme attribute without risking the same
     * getColor() failure that crashed startup (see colors.xml). The bands are
     * therefore built in code, which also keeps the card a single continuous
     * 20dp pill — the top band owns the top corners and the bottom band the
     * bottom corners, exactly as the two XML files did.
     */
    void applyTheme() {
        // One body now. The old card was two stacked bands with the corners
        // split between them, so the theme had to paint each band separately;
        // this is a single rounded rect and takes one background.
        if (card != null) card.setBackground(ThemeManager.miniCapsule(host));
    }

    /** True when this MiniPlayer is attached to a real, usable card. */
    boolean isUsable() { return card != null; }

    /** Hides the whole card when nothing is loaded, as the library page does. */
    MiniPlayer hideWhenIdle(boolean hide) { this.goneWhenIdle = hide; return this; }

    /** Hands visibility control to the host; bind() will then never override it. */
    MiniPlayer hostOwnsVisibility() { this.ownsVisibility = false; return this; }

    /** Show or hide the card. Only meaningful after hostOwnsVisibility(). */
    void setShown(boolean shown) {
        if (card != null) card.setVisibility(shown ? View.VISIBLE : View.GONE);
    }

    boolean isShown() {
        return card != null && card.getVisibility() == View.VISIBLE;
    }

    /** Applies the user's accent to the progress line and the play circle. */
    MiniPlayer accent(int color) {
        this.accent = color;
        if (seek != null) seek.setAccent(color);
        // No accent disc behind the play glyph. The capsule is already a card;
        // a filled circle inside it would be the third nested rounded box on
        // the screen once the dock capsule below it is counted.
        return this;
    }

    MiniPlayer onClick(Runnable openPlayer) {
        if (card != null) card.setOnClickListener(v -> openPlayer.run());
        return this;
    }

    MiniPlayer onPlayToggle(Runnable toggle) {
        if (playBtn != null) playBtn.setOnClickListener(v -> toggle.run());
        return this;
    }

    /**
     * The two borderless skip buttons.
     *
     * A tap skips; a hold scrubs. Same gesture as the main transport, so the
     * capsule is not a place where the same two arrows behave differently.
     * The hold moves the line and both timestamps live and only commits the
     * seek on release — see {@link #wireHold}.
     */
    MiniPlayer onSkip(Runnable prev, Runnable next, ServiceLookup lookup) {
        wireHold(prevBtn, prev, -1, lookup);
        wireHold(nextBtn, next, +1, lookup);
        return this;
    }

    /**
     * Dragging the bar.
     *
     * The bar is thumbless but it is not inert: a drag across the 3dp line moves
     * the playhead, both timestamps follow the finger live, and the seek is
     * committed once on release. This is the gesture that was lost when the bar
     * became a ProgressBar, and it matters more here than on Now Playing — the
     * capsule is on screen while the user is browsing, which is exactly when
     * they want to nudge a track forward without leaving the list.
     *
     * <h3>Why the seek is committed on release, not per move</h3>
     * A MediaPlayer seek per pixel is what makes a scrub stutter. The labels and
     * the line follow the finger; the audio jumps once, when the finger lifts.
     *
     * <h3>Why requestDisallowInterceptTouchEvent</h3>
     * The card sits inside list-bearing layouts, and without it the parent takes
     * the horizontal drag and turns it into a scroll — the same failure the main
     * WaveView had.
     */
    private void wireScrub(final ServiceLookup lookup) {
        if (seek == null) return;
        seek.setOnScrubListener(new MiniProgressView.OnScrubListener() {
            @Override public void onScrub(MiniProgressView v, float fraction) {
                // Live labels while the finger is down. The capsule owns its own
                // clocks, so there is nothing for the host to update here.
                PlayerService s = lookup == null ? null : lookup.get();
                if (s == null) return;
                long dur = durationOf(s);
                if (dur <= 0) return;
                long pos = (long) (dur * fraction);
                if (elapsed != null) elapsed.setText(clock(pos));
                if (remain != null) remain.setText("-" + clock(Math.max(0, dur - pos)));
            }

            @Override public void onCommit(MiniProgressView v, float fraction) {
                PlayerService s = lookup == null ? null : lookup.get();
                if (s == null) return;
                long dur = durationOf(s);
                if (dur <= 0) return;
                s.seekToAndSave((long) (dur * fraction));
                syncProgress(s);
            }
        });
    }

    /** Turns the bar into a draggable control. Call once, after construction. */
    MiniPlayer scrubbable(ServiceLookup lookup) {
        wireScrub(lookup);
        return this;
    }

    /**
     * Tap-to-skip, hold-to-scrub.
     *
     * Press-and-hold on either arrow winds the track back or forward in
     * {@link #HOLD_STEP_MS} steps while the finger stays down, updating the bar
     * and both clocks with every step. Release commits one seek — seeking on
     * every tick is what makes a hold stutter — and then fires the skip only if
     * the hold never triggered, so a press does not both wind and skip.
     *
     * A long-press listener is enough here: unlike the main transport there is
     * no drift-cancel to implement, because the capsule's arrows are 40dp of
     * flat background with nothing to drag away from.
     */
    private void wireHold(final View btn, final Runnable skip, final int direction,
                          final ServiceLookup lookup) {
        if (btn == null) return;
        final boolean[] wound = { false };
        btn.setOnLongClickListener(v -> {
            PlayerService s = lookup == null ? null : lookup.get();
            if (s == null) return false;             // nothing to wind; treat as a plain tap
            wound[0] = true;
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            startWinding(s, direction);
            return true;
        });
        // the fingertip lifting ends the wind before the click is dispatched.
        //
        // This listener also carries the press scale, which AnimHelper applies
        // to the other transport buttons through its own touch listener. Two
        // setOnTouchListener calls on one view means the second replaces the
        // first, so the scale is folded in here rather than attached twice.
        btn.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    AnimHelper.animateScale(v, 0.93f, 120L);
                    break;
                case android.view.MotionEvent.ACTION_CANCEL:
                    AnimHelper.animateScale(v, 1f, 120L);
                    if (wound[0]) {
                        wound[0] = false;
                        PlayerService s0 = lookup == null ? null : lookup.get();
                        endWinding(s0);
                        return true;
                    }
                    break;
                case android.view.MotionEvent.ACTION_UP:
                    AnimHelper.animateScale(v, 1f, 120L);
                    if (wound[0]) {
                        wound[0] = false;
                        PlayerService s = lookup == null ? null : lookup.get();
                        endWinding(s);
                        return true;                  // swallow: no skip after a wind
                    }
                    break;
            }
            return false;
        });
        btn.setOnClickListener(v -> { if (skip != null) skip.run(); });
    }

    /** Step size for a hold: 5s per tick, honest enough next to a 3-second song. */
    private static final long HOLD_STEP_MS = 5000L;
    private static final long HOLD_TICK_MS = 250L;
    private android.os.Handler winder;
    private Runnable windRun;
    /** Where the hold has wound to; -1 means no hold is in progress. */
    private long windTarget = -1;
    /** True once a hold has actually moved the playhead, so release knows to seek. */
    private boolean woundOnce;

    private void startWinding(final PlayerService s, final int direction) {
        stopWinder();
        long dur = durationOf(s);
        if (dur <= 0) return;
        woundOnce = false;
        windTarget = s.positionMs();
        winder = new android.os.Handler(android.os.Looper.getMainLooper());
        windRun = new Runnable() {
            @Override public void run() {
                long dur2 = durationOf(s);
                if (dur2 <= 0) return;
                windTarget = Math.max(0, Math.min(dur2, windTarget + direction * HOLD_STEP_MS));
                woundOnce = true;
                if (seek != null) seek.setFraction(dur2 <= 0 ? 0f : (float) windTarget / dur2);
                setTimes(windTarget, dur2);
                winder.postDelayed(this, HOLD_TICK_MS);
            }
        };
        winder.post(windRun);
    }

    /**
     * Stops the winder and commits whatever position the finger wound to.
     *
     * The commit is gated on woundOnce, not on windTarget: a hold that began and
     * ended inside HALF a tick never moved the playhead, and seeking to its
     * starting position would be a no-op seek on an unprepared player — which
     * MediaPlayer answers with a stutter, not with silence.
     */
    private void endWinding(PlayerService s) {
        stopWinder();
        if (s == null || !woundOnce) { woundOnce = false; windTarget = -1; return; }
        woundOnce = false;
        long target = windTarget;
        windTarget = -1;
        s.seekToAndSave(target);
        syncProgress(s);
    }

    private void stopWinder() {
        if (winder != null && windRun != null) winder.removeCallbacks(windRun);
        winder = null;
        windRun = null;
    }


    /**
     * Puts the title marquee back at character zero.
     *
     * mini_player.xml's title is ellipsize=marquee. A marquee that reached the
     * end keeps a positive scrollX, and setText() does not clear it, so the
     * next, shorter title starts already scrolled and loses its opening
     * characters — the same clipping the Now Playing artist line showed. See
     * MainActivity.resetMarquee for the full explanation.
     */
    private void resetTitleMarquee() {
        if (title == null) return;
        title.setSelected(false);
        title.scrollTo(0, 0);
        title.setSelected(true);
    }

    /** Repaints title, specs, glyph and cover. Safe to call on every state change. */
    void bind(PlayerService service) {
        if (card == null) return;
        Track t = service == null ? null : service.current();
        boolean playing = service != null && service.isPlaying();

        if (t == null) {
            if (ownsVisibility) {
                card.setVisibility(goneWhenIdle ? View.GONE : View.VISIBLE);
            }
            if (title != null) { title.setText("Nothing playing"); resetTitleMarquee(); }
            if (format != null) {
                format.setText("");
                format.setTextColor(ThemeManager.text2(host));
            }
            if (playIcon != null) {
                playIcon.setImageResource(R.drawable.ic_play);
                playIcon.setAlpha(1.0f);
            }
            if (thumb != null) { thumb.setImageDrawable(null); shownKey = null; }
            if (seek != null) seek.setFraction(0f);
            setTimes(0, 0);
            return;
        }

        if (ownsVisibility) card.setVisibility(View.VISIBLE);
        if (title != null) { title.setText(safeTitle(t)); resetTitleMarquee(); }
        boolean resolving = service != null && service.isResolving();
        if (format != null) {
            if (resolving) {
                format.setText("Loading stream\u2026");
                format.setTextColor(AccentManager.getAccentColor(host));
            } else if (t.streamUnavailable) {
                format.setText("Stream unavailable");
                format.setTextColor(ThemeManager.text2(host));
            } else {
                format.setTextColor(ThemeManager.text2(host));
                // the same sentence-case line the library rows use, so one song does
                // not describe itself two different ways on two screens
                AudioInfo info = AudioInfo.cached(t);
                format.setText(info == null || !info.hasAnything() ? t.artist : withArtist(t, info));
            }
        }
        if (playIcon != null) {
            playIcon.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
            playIcon.setAlpha(resolving ? 0.45f : 1.0f);
        }
        loadThumb(t);
        syncProgress(service);
    }

    void setLoading(boolean loading, Track resolvingTrack) {
        if (card == null) return;
        if (loading && resolvingTrack != null) {
            if (ownsVisibility) card.setVisibility(View.VISIBLE);
            if (title != null) { title.setText(safeTitle(resolvingTrack)); resetTitleMarquee(); }
            if (format != null) {
                format.setText("Loading stream\u2026");
                format.setTextColor(AccentManager.getAccentColor(host));
            }
            if (playIcon != null) playIcon.setAlpha(0.45f);
            loadThumb(resolvingTrack);
        } else {
            if (format != null) format.setTextColor(ThemeManager.text2(host));
            if (playIcon != null) playIcon.setAlpha(1.0f);
        }
    }

    private static String safeTitle(Track t) {
        if (t == null || t.title == null) return "Online Track";
        String trimmed = t.title.trim();
        if (trimmed.isEmpty() || "Online Stream".equalsIgnoreCase(trimmed)) {
            return "Online Track";
        }
        return t.title;
    }

    private static String withArtist(Track t, AudioInfo info) {
        String specs = info.shortLine();
        if (t.artist == null || t.artist.isEmpty()) return specs;
        return specs.isEmpty() ? t.artist : t.artist + " \u00B7 " + specs;
    }

    /**
     * Advances the bar from the host screen's own ticker.
     *
     * The service is passed on every call rather than cached: a cached reference
     * survives an unbind and then reads a dead player's position.
     *
     * Skipped entirely while the finger is down. Without that guard the ticker
     * would write the *player's* position back over the position the user is
     * dragging to, every half second, and the thumb would jitter out from under
     * the finger.
     */
    void syncProgress(PlayerService s) {
        if (seek == null) return;
        // a drag owns the bar and both clocks until the finger lifts. The view
        // also refuses writes while dragging; this keeps the clocks in step.
        if (seek.isDragging()) return;
        if (s == null) { seek.setFraction(0f); setTimes(0, 0); return; }
        long dur = s.durationMs();
        if (dur <= 0) {
            Track t = s.current();
            dur = t == null ? 0 : t.durationMs;
        }
        if (dur <= 0) { seek.setFraction(0f); setTimes(0, 0); return; }
        long pos = Math.max(0, Math.min(dur, s.positionMs()));
        seek.setFraction((float) pos / dur);
        setTimes(pos, dur);
    }

    /**
     * Elapsed on the left, remaining on the right, both 10sp.
     *
     * The right-hand label counts down and carries a minus sign — "−2:30" stays
     * legible at this size where "3:30" for the total would read as a second
     * elapsed time, and it is the figure a listener actually wants when
     * deciding whether to skip.
     */
    private void setTimes(long pos, long dur) {
        if (elapsed != null) elapsed.setText(clock(pos));
        if (remain != null) remain.setText(dur <= 0 ? "-0:00" : "-" + clock(Math.max(0, dur - pos)));
    }

    /** m:ss, or h:mm:ss past an hour. Matches the Now Playing scrubber. */
    private static String clock(long ms) {
        long total = Math.max(0, ms) / 1000L;
        long h = total / 3600L, m = (total % 3600L) / 60L, sec = total % 60L;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, sec)
                     : String.format("%d:%02d", m, sec);
    }

    private static long durationOf(PlayerService s) {
        long dur = s.durationMs();
        if (dur <= 0) {
            Track t = s.current();
            dur = t == null ? 0 : t.durationMs;
        }
        return dur;
    }

    /**
     * The host's live service, or null.
     *
     * Kept as a functional interface because the capsule's hold-to-scrub needs
     * to read position and duration at tick time — caching a PlayerService
     * across an unbind reads a dead player, which is the bug the Now Playing
     * ticker already had to work around.
     */
    /** True between touch-down and touch-up on a skip button. */
    boolean isWinding() { return winder != null; }

    private void loadThumb(final Track t) {
        if (thumb == null) return;
        final String key = t.key();
        if (key.equals(shownKey)) return;
        shownKey = key;
        thumb.setTag(key);
        thumb.setImageDrawable(null);
        AlbumArtHelper.submit(() -> {
            final Bitmap b = AlbumArtHelper.thumb(host, t, host.getResources().getDimensionPixelSize(R.dimen.mini_thumb));
            host.runOnUiThread(() -> {
                if (!key.equals(thumb.getTag())) return;
                if (b != null) thumb.setImageBitmap(b);
            });
        });
    }
}
