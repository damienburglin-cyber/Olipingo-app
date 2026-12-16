package fr.olipingo.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/* The codes another app hands to Olipingo, and nothing else (plain Java, tested with the JDK:
   tools/importcodes-test/ImportCodesTest.java).
   - FS1…: a treadmill session from Foulée; BS1…: an outdoor walk from Bouclette (0.3.0).
   - Grammar: <TYPE><z|j>.<base64url>. Only these codes ever leave the clipboard or a link. */
final class ImportCodes {
    private ImportCodes() { }

    private static final Pattern IN_TEXT = Pattern.compile("(?:FS1|BS1)[zj]\\.[A-Za-z0-9_-]{8,}");
    private static final Pattern WHOLE = Pattern.compile("^(?:FS1|BS1)[zj]\\.[A-Za-z0-9_-]{8,4000}$");

    /* The first code found anywhere in the text, or "". A code cut by spaces or line breaks (a messaging
       app wrapping it) is found again with the blanks removed, when the text as it is holds none. */
    static String find(CharSequence text) {
        if (text == null) return "";
        Matcher m = IN_TEXT.matcher(text);
        if (m.find()) return m.group();
        m = IN_TEXT.matcher(text.toString().replaceAll("\\s+", ""));
        return m.find() ? m.group() : "";
    }

    /* "foulee", "bouclette", or "" for anything else. */
    static String kind(String code) {
        if (code == null) return "";
        if (code.startsWith("FS1")) return "foulee";
        if (code.startsWith("BS1")) return "bouclette";
        return "";
    }

    /* The ?c= parameter of olipingo://open/…: a whole code, bounded, or null. */
    static String fromLink(String c) {
        return c != null && WHOLE.matcher(c).matches() ? c : null;
    }

    /* A code received by a link, kept in memory until the page asks for it once (bridge command "inbox"). */
    static final class Inbox {
        private String code = "";
        synchronized void put(String c) { if (c != null && !c.isEmpty()) code = c; }
        synchronized String take() { String c = code; code = ""; return c; }
    }
}
