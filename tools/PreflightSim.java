import java.util.Random;

/**
 * Stands in for pageSlot's child bookkeeping.
 *
 * The property that matters for Round V item 2 is: a page that is INVISIBLE
 * still gets measured, and a page that is GONE does not. If the host ever left
 * a page GONE, switching to it would cost a measure+layout pass — which is
 * exactly the lag the round removes. This walks the same sequence the host
 * walks and counts layout passes.
 */
public class PreflightSim {

    static final int VISIBLE = 0, INVISIBLE = 4, GONE = 8;

    static final class View {
        final String name;
        int vis = GONE;
        boolean measured = false;
        int layoutPasses = 0;
        boolean clickable = true;

        View(String n) { name = n; }

        void measureIfNeeded() {
            if (vis == GONE) { measured = false; return; }
            if (!measured) { measured = true; layoutPasses++; }
        }

        void setVisibility(int v) {
            vis = v;
            // a GONE view loses its measurement; INVISIBLE keeps it
            if (v == GONE) measured = false;
        }
    }

    public static void main(String[] a) {
        String[] names = {"NowPlaying", "Equalizer", "Library", "Settings"};
        View[] pages = new View[4];
        for (int i = 0; i < 4; i++) pages[i] = new View(names[i]);

        // ---- prewarmPages(): attach, make inert, INVISIBLE -------------------
        for (View p : pages) { p.clickable = false; p.setVisibility(INVISIBLE); }
        // one layout pass for the whole container at first frame
        for (View p : pages) p.measureIfNeeded();
        check("every page is measured once during prewarm", total(pages) == 4);

        // ---- first selectTab ------------------------------------------------
        pages[0].setVisibility(VISIBLE);
        pages[0].clickable = true;
        for (View p : pages) p.measureIfNeeded();

        // ---- 200 tab switches ------------------------------------------------
        Random r = new Random(7);
        int cur = 0;
        int passesBefore = total(pages);
        for (int n = 0; n < 200; n++) {
            int next = r.nextInt(4);
            if (next == cur) continue;
            // the host's rule: others INVISIBLE, incoming VISIBLE
            for (View p : pages) {
                if (p != pages[next]) { p.clickable = false; p.setVisibility(INVISIBLE); }
            }
            pages[next].setVisibility(VISIBLE);
            pages[next].clickable = true;
            for (View p : pages) p.measureIfNeeded();   // FrameLayout measure pass
            check("exactly one page is visible", visibleCount(pages) == 1);
            check("exactly one page is interactive", interactiveCount(pages) == 1);
            cur = next;
        }
        int passesAfter = total(pages);
        System.out.println("layout passes: prewarm=" + passesBefore
                + "  after 200 switches=" + passesAfter);
        check("200 tab switches cost zero extra layout passes", passesAfter == passesBefore);

        // ---- other half: an overlay push keeps the page below measured ------
        // pushPage leaves the covered page's view visible (it is the backdrop)
        // but clears its showing flag; popping must not re-measure either.
        View covered = pages[cur];
        covered.setVisibility(VISIBLE);
        covered.measureIfNeeded();
        int beforePush = covered.layoutPasses;
        // pop
        covered.setVisibility(VISIBLE);
        covered.measureIfNeeded();
        check("pop re-uses the existing measurement", covered.layoutPasses == beforePush);

        // ---- the counterfactual: GONE would have cost one per switch --------
        View gone = new View("gone");
        gone.setVisibility(GONE);
        gone.measureIfNeeded();
        gone.setVisibility(VISIBLE);
        gone.measureIfNeeded();
        check("a GONE page re-measures when shown (this is what we avoid)",
                gone.layoutPasses == 1);

        System.out.println("OK: pre-inflation model holds");
    }

    static int total(View[] v) {
        int t = 0;
        for (View x : v) t += x.layoutPasses;
        return t;
    }

    static int visibleCount(View[] v) {
        int n = 0;
        for (View x : v) if (x.vis == VISIBLE) n++;
        return n;
    }

    static int interactiveCount(View[] v) {
        int n = 0;
        for (View x : v) if (x.clickable) n++;
        return n;
    }

    static void check(String what, boolean ok) {
        if (!ok) {
            System.out.println("FAIL: " + what);
            System.exit(1);
        }
    }
}
