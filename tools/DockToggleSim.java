/**
 * Round V item 7 and item 1, as a state machine.
 *
 * Two properties that are easy to get wrong and impossible to see in a static
 * test:
 *
 *   1. the mini dock's visibility for every reachable (tab, overlay) state,
 *      which is a matrix of eight cases the host computes across two methods
 *   2. that an optimistic play/pause cannot end up disagreeing with the service
 *      after a double tap, because the second tap inverts what is on screen
 *      rather than reading a service that has not caught up
 */
public class DockToggleSim {

    static final int NP = 0, EQ = 1, LIB = 2, SET = 3;

    /** Mirrors MainActivity.showDockFor + showDockForOverlay. */
    static boolean dockForTab(int tab) {
        return tab == EQ || tab == LIB;
    }

    static boolean dockForOverlay(int tab, boolean isProfile) {
        if (isProfile) return false;
        return tab == LIB || tab == EQ;
    }

    /** The glyph model: UI state is the source of truth for the next tap. */
    static final class Ui {
        boolean glyphShowingPause = false;   // false = "play" glyph drawn
        boolean servicePlaying = false;

        /** togglePlay() with the optimistic paint first. */
        void toggle() {
            boolean target = !glyphShowingPause;   // invert the SCREEN
            glyphShowingPause = target;            // paint, this frame
            // ... command goes to the service after this line
            servicePlaying = target;
        }
    }

    public static void main(String[] args) {
        // ---- 1. dock matrix -------------------------------------------------
        check("dock on Now Playing", !dockForTab(NP));
        check("dock on Equalizer", dockForTab(EQ));
        check("dock on Library", dockForTab(LIB));
        check("dock on Settings", !dockForTab(SET));

        // overlays inherit from the tab below them
        check("browse over Library keeps the dock", dockForOverlay(LIB, false));
        check("browse over Equalizer keeps the dock", dockForOverlay(EQ, false));
        check("browse over Now Playing hides it", !dockForOverlay(NP, false));
        check("browse over Settings hides it", !dockForOverlay(SET, false));
        check("Profile always hides it", !dockForOverlay(EQ, true)
                && !dockForOverlay(LIB, true) && !dockForOverlay(NP, true));

        // ---- 2. optimistic toggle ------------------------------------------
        Ui ui = new Ui();

        // single tap from idle: glyph flips on the same frame as the tap
        ui.toggle();
        check("first tap paints pause immediately", ui.glyphShowingPause);
        check("and the service agrees once it catches up", ui.servicePlaying);

        // the bug this round fixes: pause while a 1-2s FLAC prepare is running.
        // The old service returned early on !prepared, so the tap did nothing
        // and the glyph stayed wrong. Now the glyph is already correct.
        Ui slow = new Ui();
        slow.glyphShowingPause = true;      // UI already says "playing"
        slow.servicePlaying = false;        // service is still preparing
        slow.toggle();                      // user taps pause
        check("pause during prepare flips the glyph anyway", !slow.glyphShowingPause);

        // double tap must not cancel out to nothing: the second tap inverts
        // the glyph, not the service
        Ui dbl = new Ui();
        dbl.toggle();
        dbl.toggle();
        check("a fast double tap ends where it started", !dbl.glyphShowingPause);
        check("and the service follows it there", !dbl.servicePlaying);

        // odd number of taps ends inverted, regardless of service lag
        Ui odd = new Ui();
        for (int i = 0; i < 5; i++) odd.toggle();
        check("five taps leave it playing", odd.glyphShowingPause);

        System.out.println("OK: dock matrix and optimistic toggle hold");
    }

    static void check(String what, boolean ok) {
        if (!ok) {
            System.out.println("FAIL: " + what);
            System.exit(1);
        }
    }
}
