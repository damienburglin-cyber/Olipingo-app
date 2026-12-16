package fr.olipingo.app;

/* Tests for ImportCodes, with the plain JDK (no Android needed):
   javac -d out app/src/main/java/fr/olipingo/app/ImportCodes.java tools/importcodes-test/ImportCodesTest.java
   java -cp out fr.olipingo.app.ImportCodesTest
   Every code here is made up (fake bodies), never a real session. */
public class ImportCodesTest {
    static int fails = 0;
    static void eq(String what, Object got, Object want) {
        boolean same = got == null ? want == null : got.equals(want);
        if (!same) { fails++; System.out.println("FAIL " + what + ": " + got + " ≠ " + want); } else System.out.println("ok   " + what);
    }

    public static void main(String[] a) {
        String fs = "FS1z.abcdefgh_-12", bs = "BS1j.eyJ2IjoxfQabc";
        // paste: the first known code anywhere in the clipboard, nothing else
        eq("FS1 alone", ImportCodes.find(fs), fs);
        eq("BS1 alone", ImportCodes.find(bs), bs);
        eq("BS1 inside text", ImportCodes.find("Ma marche : " + bs + " fin"), bs);
        eq("spaces and line breaks removed (as the page does)", ImportCodes.find("BS1j.eyJ2 Ijox\nfQabc"), bs);
        eq("other text stays private", ImportCodes.find("mot de passe 1234 BX1j.abcdefghij"), "");
        eq("BP1 (a proposal for Bouclette) is not an import code", ImportCodes.find("BP1j.eyJ2IjoxfQabc"), "");
        eq("too short", ImportCodes.find("BS1j.abc"), "");
        eq("null clipboard", ImportCodes.find(null), "");
        eq("kind of FS1", ImportCodes.kind(fs), "foulee");
        eq("kind of BS1", ImportCodes.kind(bs), "bouclette");
        eq("kind of nothing", ImportCodes.kind(""), "");
        // deep link ?c= : a whole code only, length bounded
        eq("deep link BS1", ImportCodes.fromLink(bs), bs);
        eq("deep link FS1", ImportCodes.fromLink(fs), fs);
        eq("deep link with junk refused", ImportCodes.fromLink(bs + "<script>"), null);
        eq("deep link with text around refused", ImportCodes.fromLink("x" + bs), null);
        StringBuilder big = new StringBuilder("BS1j.");
        for (int i = 0; i < 4001; i++) big.append('a');
        eq("deep link too long refused", ImportCodes.fromLink(big.toString()), null);
        eq("deep link null", ImportCodes.fromLink(null), null);
        // inbox: given once, then forgotten
        ImportCodes.Inbox box = new ImportCodes.Inbox();
        eq("empty inbox", box.take(), "");
        box.put(bs);
        eq("inbox gives the code", box.take(), bs);
        eq("then forgets it", box.take(), "");
        box.put(fs); box.put(bs);
        eq("the newest code wins", box.take(), bs);
        box.put(null);
        eq("null put ignored", box.take(), "");
        System.out.println(fails == 0 ? "ALL OK" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }
}
