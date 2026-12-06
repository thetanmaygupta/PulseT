package com.pulset.app;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.Test;

/**
 * Build-time guard against the 3.1 startup crash.
 *
 * <h3>What went wrong</h3>
 * A colour resource is allowed to hold an attribute reference; aapt2 compiles
 * {@code <color name="bg">?attr/colorBg</color>} into a TypedValue of type 0x2.
 * That is fine for anything that resolves attributes, and fatal for anything
 * that coerces to a colour. {@code Activity.onApplyThemeResource} resolves
 * {@code android:windowBackground} and friends with {@code TypedArray.getColor},
 * so the chain
 *
 * <pre>
 *   Theme.PulseT.Base/android:windowBackground -&gt; @color/bg -&gt; ?attr/colorBg
 * </pre>
 *
 * threw {@code UnsupportedOperationException: Failed to resolve attribute at
 * index 0} during {@code setTheme()}, before {@code onCreate()}. The app could
 * not start, and there was no stack of its own to look at.
 *
 * <h3>What these tests do</h3>
 * They read the XML directly and assert the invariant rather than trusting the
 * build: every {@code <color>} is a literal, nothing in {@code values/} refers
 * to {@code ?attr}, and the framework attributes a theme is allowed to point at
 * colours that exist. They run on every build, so the mistake cannot come back
 * quietly.
 */
public class ThemeResourceTest {

    private static final File RES = new File("res");
    /** Java sources, for the assertions that read code rather than XML. */
    private static final File SRC = new File("src/com/pulset/app");

    private static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    /** Every XML file under res/values and its qualifier folders. */
    private static List<File> valueDirs() {
        List<File> out = new ArrayList<>();
        File[] roots = RES.listFiles();
        if (roots == null) return out;
        for (File f : roots) {
            if (f.isDirectory() && f.getName().startsWith("values")) out.add(f);
        }
        return out;
    }

    private static List<File> xmlIn(File dir) {
        List<File> out = new ArrayList<>();
        File[] all = dir.listFiles();
        if (all == null) return out;
        for (File f : all) {
            if (f.isFile() && f.getName().endsWith(".xml")) out.add(f);
        }
        return out;
    }

    /** Strips XML comments so a comment mentioning ?attr is not a failure. */
    private static String code(String xml) {
        return xml.replaceAll("(?s)<!--.*?-->", "");
    }

    /**
     * Strips Java comments.
     *
     * Separate from {@link #code}: that one handles {@code <!-- -->}, which
     * does nothing to a .java file, so an assertion reading ThemeManager.java
     * would happily match the explanatory comment above the method it is
     * looking for.
     */
    private static String javaCode(String src) {
        String s = src.replaceAll("(?s)/\\*.*?\\*/", "");
        return s.replaceAll("(?m)//.*$", "");
    }

    // ============================================================ the rule

    @Test public void noColorResourceIsAnAttributeReference() throws Exception {
        Pattern colorTag = Pattern.compile(
                "<color\\s+name=\"([^\"]+)\"[^>]*>(.*?)</color>", Pattern.DOTALL);
        int checked = 0;
        for (File dir : valueDirs()) {
            for (File f : xmlIn(dir)) {
                if (!f.getName().startsWith("colors")) continue;
                String src = code(read(f));
                Matcher m = colorTag.matcher(src);
                while (m.find()) {
                    String name = m.group(1);
                    String value = m.group(2).trim();
                    checked++;
                    assertFalse(
                            f.getName() + ": <color name=\"" + name + "\"> is the attribute \""
                                    + value + "\". A colour resource that holds a ?attr reference "
                                    + "is a TypedValue of type 0x2, and TypedArray.getColor() "
                                    + "throws UnsupportedOperationException on it during "
                                    + "setTheme() — which is the 3.1 startup crash.",
                            value.startsWith("?"));
                }
            }
        }
        assertTrue("no colour resources found — is res/values/colors.xml missing?", checked > 0);
    }

    @Test public void everyColorResourceIsALiteralOrAConcreteAlias() throws Exception {
        Pattern colorTag = Pattern.compile(
                "<color\\s+name=\"([^\"]+)\"[^>]*>(.*?)</color>", Pattern.DOTALL);
        for (File dir : valueDirs()) {
            for (File f : xmlIn(dir)) {
                if (!f.getName().startsWith("colors")) continue;
                Matcher m = colorTag.matcher(code(read(f)));
                while (m.find()) {
                    String value = m.group(2).trim();
                    boolean literal = value.matches("#[0-9A-Fa-f]{6,8}");
                    boolean colorAlias = value.startsWith("@color/") || value.startsWith("@android:color/");
                    assertTrue(f.getName() + ": " + m.group(1) + " = \"" + value
                            + "\" is neither a #AARRGGBB literal nor a @color alias", literal || colorAlias);
                }
            }
        }
    }

    @Test public void noStylesFileRefersToAnAttribute() throws Exception {
        // The rule the crash came from: a <style> may define custom attributes,
        // but must never give a framework attribute an attribute reference.
        for (File dir : valueDirs()) {
            for (File f : xmlIn(dir)) {
                if (!f.getName().startsWith("themes")) continue;
                String src = code(read(f));
                Matcher m = Pattern.compile(
                        "<item\\s+name=\"([^\"]+)\"[^>]*>(.*?)</item>", Pattern.DOTALL).matcher(src);
                while (m.find()) {
                    String item = m.group(1);
                    String value = m.group(2).trim();
                    assertFalse(
                            f.getName() + ": item \"" + item + "\" is set to \"" + value
                                    + "\". A theme item must point at a concrete @color/#AARRGGBB; an "
                                    + "attribute reference is type 0x2 and getColor() cannot coerce it.",
                            value.startsWith("?"));
                }
            }
        }
    }

    @Test public void frameworkWindowAttributesPointAtConcreteColors() throws Exception {
        // These are exactly the attributes onApplyThemeResource reads with
        // getColor(). Each must resolve to a @color/ entry that is a literal.
        List<String> windowAttrs = new ArrayList<>();
        windowAttrs.add("android:windowBackground");
        windowAttrs.add("android:colorBackground");
        windowAttrs.add("android:statusBarColor");
        windowAttrs.add("android:navigationBarColor");

        Pattern colorTag = Pattern.compile(
                "<color\\s+name=\"([^\"]+)\"[^>]*>(.*?)</color>", Pattern.DOTALL);
        java.util.Map<String, String> colors = new java.util.HashMap<>();
        for (File dir : valueDirs()) {
            for (File f : xmlIn(dir)) {
                if (!f.getName().startsWith("colors")) continue;
                Matcher m = colorTag.matcher(code(read(f)));
                while (m.find()) colors.put(m.group(1), m.group(2).trim());
            }
        }

        int seen = 0;
        for (File dir : valueDirs()) {
            for (File f : xmlIn(dir)) {
                if (!f.getName().startsWith("themes")) continue;
                String src = code(read(f));
                Matcher m = Pattern.compile(
                        "<item\\s+name=\"([^\"]+)\"[^>]*>(.*?)</item>", Pattern.DOTALL).matcher(src);
                while (m.find()) {
                    String item = m.group(1).trim();
                    if (!windowAttrs.contains(item)) continue;
                    String value = m.group(2).trim();
                    seen++;
                    if (value.startsWith("@color/")) {
                        String ref = value.substring("@color/".length());
                        String resolved = colors.get(ref);
                        assertNotNull(item + " points at @color/" + ref + " which is not defined",
                                resolved);
                        assertFalse(item + " -> @color/" + ref + " -> " + resolved
                                        + " is an attribute: getColor() will throw at setTheme()",
                                resolved.startsWith("?"));
                    } else if (value.startsWith("@android:color/")) {
                        // framework colours are always concrete, nothing to check
                    } else {
                        assertTrue(item + " = \"" + value + "\" must be a colour literal",
                                value.matches("#[0-9A-Fa-f]{6,8}"));
                    }
                }
            }
        }
        assertTrue("no framework window attributes found", seen > 0);
    }

    // ============================================================ all four themes

    @Test public void allFourThemesAreDeclared() throws Exception {
        String src = "";
        for (File dir : valueDirs()) {
            for (File f : xmlIn(dir)) {
                if (f.getName().startsWith("themes")) src += code(read(f));
            }
        }
        // Theme.PulseT.Dark is the explicit name; Theme.PulseT is the manifest
        // default and inherits the same Base.
        assertTrue("Theme.PulseT missing", src.contains("name=\"Theme.PulseT\""));
        assertTrue("Theme.PulseT.Dark missing", src.contains("name=\"Theme.PulseT.Dark\""));
        assertTrue("Theme.PulseT.Light missing", src.contains("name=\"Theme.PulseT.Light\""));
        assertTrue("Theme.PulseT.Glass missing", src.contains("name=\"Theme.PulseT.Glass\""));
    }

    /**
     * SUPERSEDED by Round V item 3. Each mode used to resolve to its own style
     * resource; they all resolve to the one theme now.
     */
    @Test public void everyThemeCanBeSelectedAndResolvesToItsOwnStyle() throws Exception {
        // SUPERSEDED by Round V item 3: nothing can be selected, and all four
        // mode constants resolve to the one style.
        String tm = javaCode(read(new File(SRC, "ThemeManager.java")));
        assertTrue("styleRes returns the single theme",
                tm.contains("static int styleRes(Context ctx) { return R.style.Theme_PulseT; }"));
        for (String m : new String[]{"MODE_DARK", "MODE_LIGHT", "MODE_GLASS", "MODE_SYSTEM"}) {
            assertTrue("the constant survives for the preference reader: " + m,
                    tm.contains(m));
        }
    }

    @Test public void everySurfaceTokenIsDefinedByEveryTheme() throws Exception {
        // SUPERSEDED by Round V item 3: one theme, not four. The base style is
        // where every token lives now, and the retired styles must be empty
        // aliases so a stale preference cannot resolve to a half-defined theme.
        String themes = read(new File(RES, "values/themes.xml"));
        String base = themes.substring(themes.indexOf("<style name=\"Theme.PulseT.Base\""));
        String[] tokens = {"colorBg", "colorCard", "colorCard2", "colorText", "colorText2",
                "colorText3", "colorOnAccent", "colorStroke", "colorDock", "colorSheet",
                "colorBorder", "colorSubtext"};
        for (String token : tokens) {
            assertTrue("the one palette defines " + token,
                    base.contains("<item name=\"" + token + "\">"));
        }
        for (String retired : new String[]{"Light", "Glass", "System"}) {
            assertTrue("Theme.PulseT." + retired + " is an empty alias",
                    themes.contains("<style name=\"Theme.PulseT." + retired
                            + "\" parent=\"Theme.PulseT.Base\" />"));
        }
    }

    @Test public void everyRemainingActivityIsThemedBeforeContentView() throws Exception {
        for (String a : new String[]{ "MainActivity", "OnboardingActivity" }) {
            String src = new String(Files.readAllBytes(new File("src/com/pulset/app/" + a + ".java").toPath()), StandardCharsets.UTF_8);
            int theme = src.indexOf("ThemeManager.apply(this)");
            int content = src.indexOf("setContentView(");
            assertTrue(a + " never calls ThemeManager.apply(this)", theme > 0);
            assertTrue(a + " inflates before applying the theme", theme < content);
        }
        // pages must not own a window
        for (String p : new String[]{ "BrowsePage", "SettingsPage", "ProfilePage",
                "EqualizerPage" }) {
            String src = new String(Files.readAllBytes(new File("src/com/pulset/app/" + p + ".java").toPath()), StandardCharsets.UTF_8);
            assertFalse(p + " calls setContentView; it is a Page, not an Activity",
                    src.contains("setContentView("));
            assertFalse(p + " calls setTheme", src.contains("setTheme("));
        }
    }

    @Test public void onboardingAndMainAreBothRegistered() throws Exception {
        // The two launch paths the round names. Both must be in the manifest, or
        // the crash test below would be testing a screen that cannot open.
        String manifest = new String(Files.readAllBytes(
                new File("AndroidManifest.xml").toPath()), StandardCharsets.UTF_8);
        assertTrue(manifest.contains(".OnboardingActivity"));
        assertTrue(manifest.contains(".MainActivity"));
        // the application theme must be one of the four, not a stale alias
        assertTrue(manifest.contains("android:theme=\"@style/Theme.PulseT\""));
    }

    /**
     * The exact shape of the 3.1 crash, asserted as a negative.
     *
     * Activity.onApplyThemeResource reads these four attributes with
     * TypedArray.getColor(). The crash was a chain of three: the framework attr
     * pointed at @color/bg, @color/bg held ?attr/colorBg, and getColor() cannot
     * coerce a type-0x2 value. This test pins the middle link, which is the one
     * the build does not check and the one a future edit is most likely to
     * reintroduce ("just alias it to the attribute, it works in layouts").
     */
    @Test public void theWindowAttributeChainCannotReachAnAttribute() throws Exception {
        java.util.Map<String, String> colors = new java.util.HashMap<>();
        Pattern colorTag = Pattern.compile(
                "<color\\s+name=\"([^\"]+)\"[^>]*>(.*?)</color>", Pattern.DOTALL);
        for (File dir : valueDirs()) {
            for (File f : xmlIn(dir)) {
                if (!f.getName().startsWith("colors")) continue;
                Matcher m = colorTag.matcher(code(read(f)));
                while (m.find()) colors.put(m.group(1), m.group(2).trim());
            }
        }
        assertFalse("colors.xml is empty — the guard would pass vacuously", colors.isEmpty());

        String[] windowAttrs = { "android:windowBackground", "android:colorBackground",
                "android:statusBarColor", "android:navigationBarColor" };

        Pattern itemTag = Pattern.compile(
                "<item\\s+name=\"([^\"]+)\"[^>]*>(.*?)</item>", Pattern.DOTALL);
        int chains = 0;
        for (File dir : valueDirs()) {
            for (File f : xmlIn(dir)) {
                if (!f.getName().startsWith("themes")) continue;
                Matcher m = itemTag.matcher(code(read(f)));
                while (m.find()) {
                    String item = m.group(1).trim();
                    boolean isWindowAttr = false;
                    for (String w : windowAttrs) if (w.equals(item)) isWindowAttr = true;
                    if (!isWindowAttr) continue;
                    String value = m.group(2).trim();
                    if (!value.startsWith("@color/")) continue;
                    chains++;
                    String ref = value.substring("@color/".length());
                    String target = colors.get(ref);
                    assertNotNull(item + " -> @color/" + ref + " is undefined", target);
                    assertFalse("CRASH CHAIN: " + item + " -> @color/" + ref + " -> " + target
                                    + ". getColor() throws UnsupportedOperationException on a "
                                    + "type-0x2 value before onCreate() runs.",
                            target.startsWith("?"));
                }
            }
        }
        assertTrue("no @color/ chains found behind window attributes — test is not exercising anything",
                chains > 0);
    }

    /**
     * The four themes' surface tokens must all be concrete too, not just the
     * window attributes. A theme item that names an attribute would not crash
     * getColor() (nothing reads it that way) but it would silently resolve to
     * nothing when ThemeManager looks it up, and the theme would render with
     * the dark fallback.
     */
    @Test public void themeSurfaceTokensResolveToConcreteColors() throws Exception {
        java.util.Map<String, String> colors = new java.util.HashMap<>();
        Pattern colorTag = Pattern.compile(
                "<color\\s+name=\"([^\"]+)\"[^>]*>(.*?)</color>", Pattern.DOTALL);
        for (File dir : valueDirs()) {
            for (File f : xmlIn(dir)) {
                if (!f.getName().startsWith("colors")) continue;
                Matcher m = colorTag.matcher(code(read(f)));
                while (m.find()) colors.put(m.group(1), m.group(2).trim());
            }
        }
        String[] tokens = { "colorBg", "colorCard", "colorCard2", "colorText",
                "colorText2", "colorText3", "colorDock", "colorSheet", "colorBorder", "colorSubtext" };
        Pattern itemTag = Pattern.compile(
                "<item\\s+name=\"([^\"]+)\"[^>]*>(.*?)</item>", Pattern.DOTALL);
        int checked = 0;
        for (File dir : valueDirs()) {
            for (File f : xmlIn(dir)) {
                if (!f.getName().startsWith("themes")) continue;
                Matcher m = itemTag.matcher(code(read(f)));
                while (m.find()) {
                    String item = m.group(1).trim();
                    boolean isToken = false;
                    for (String t : tokens) if (t.equals(item)) isToken = true;
                    if (!isToken) continue;
                    String value = m.group(2).trim();
                    checked++;
                    assertFalse(item + " = \"" + value + "\" is an attribute; it must be a "
                            + "@color/ resource or a #AARRGGBB literal", value.startsWith("?"));
                    if (value.startsWith("@color/")) {
                        String target = colors.get(value.substring("@color/".length()));
                        assertNotNull(item + " -> " + value + " is undefined", target);
                        assertFalse(item + " -> " + value + " -> " + target + " is an attribute",
                                target.startsWith("?"));
                    }
                }
            }
        }
        assertTrue("no surface tokens checked — test is not exercising anything", checked > 0);
    }

    /**
     * SUPERSEDED by Round V item 3. The stored theme_mode int no longer selects
     * anything; the total-function property it was protecting still matters and
     * is asserted against the constant-returning form instead.
     */
    @Test public void themeModeIsAStableIntNotAnOrdinal() throws Exception {
        // SUPERSEDED by Round V item 3: the stored mode is ignored entirely.
        // mode() must be total — any stored int, including an out-of-range one
        // written by a future build, resolves to the single palette rather than
        // throwing.
        String tm = javaCode(read(new File(SRC, "ThemeManager.java")));
        assertTrue("mode() answers a constant",
                tm.contains("static int mode(Context ctx) { return MODE_DARK; }"));
        assertTrue("and resolved() never consults the configuration",
                tm.contains("static int resolved(Context ctx) { return MODE_DARK; }"));
    }

}
