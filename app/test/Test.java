package local.voicemd;
import java.nio.*; import java.nio.file.*; import java.util.regex.*;
public class Test {
    static int bad;
    static void eq(String a, String b) { if (!a.equals(b)) { bad++; System.out.println("FAIL got: [" + a + "]\n    want: [" + b + "]"); } }
    static final Pattern W = Pattern.compile("\\{\"text\":\"((?:[^\"\\\\]|\\\\.)*)\",\"start\":[^,]*,\"end\":[^,}]*(,\"join\":true)?\\}");
    static void words(String s, java.util.function.BiConsumer<String, Boolean> f) { Matcher m = W.matcher(s); while (m.find()) f.accept(m.group(1).replace("\\n", "\n").replace("\\\"", "\""), m.group(2) != null); }
    public static void main(String[] a) throws Exception {
        eq(Transcript.clean("Um, so I went, uh, home."), "So I went home.");
        eq(Transcript.clean("I went um. Then uh I left."), "I went. Then I left.");
        eq(Transcript.clean("Done. Um, next thing.\n\nUh, more."), "Done. Next thing.\n\nMore.");
        eq(Transcript.clean("I I think the the umbrella is hummus, mm-hmm."), "I think the umbrella is hummus, mm-hmm.");
        eq(Transcript.clean("He said that that was very very good."), "He said that that was very very good.");
        eq(Transcript.clean("Um."), ""); eq(Transcript.clean(""), "");
        Transcript r = new Transcript(); r.commit("My", false); r.commit("um", false); r.commit("note.", false);
        eq(r.text(), "My note."); r.guess("and um more"); eq(r.text(), "My note. and more"); eq(r.finalText(), "My note.");
        eq(Transcript.merge("", "", "one"), "one"); eq(Transcript.merge("# Day\n\n- a\n", "", "one"), "# Day\n\n- a\n\none");
        eq(Transcript.merge("# Day\n\none\n", "one", "one two"), "# Day\n\none two\n"); eq(Transcript.merge("# Day\n\none\n\n- added\n", "one", "one two"), "# Day\n\none two\n\n- added\n");
        eq(Transcript.merge("gone", "one two", "one two three"), "gone\n\none two three");
        eq(Transcript.idea("2026-12-30 1", "So, I want to build a new app for notes. It is good."), "2026-12-30 I want to build a new app");
        eq(Transcript.idea("2026-12-30 20.45", "Okay. Buy milk and eggs: today!"), "2026-12-30 Buy milk and eggs today");
        eq("" + Transcript.idea("2026-12-30", "This is the daily note text"), "null"); eq("" + Transcript.idea("My title", "This is some text"), "null");
        eq("" + Transcript.idea("2026-12-30 2", "Two words"), "null"); eq("" + Transcript.idea("2026-12-30 2", ""), "null");
        eq(Transcript.safe(" ../a:b [c]? "), "a b c");
        float[] q = new float[800], l = new float[800]; java.util.Arrays.fill(l, .3f);
        if (Transcript.level(q) != 0 || Transcript.level(l) != 1 || Transcript.level(new float[0]) != 0) { bad++; System.out.println("FAIL level"); }
        System.out.println(bad == 0 ? "text tests: all pass" : "text tests: " + bad + " FAILED"); if (bad > 0) System.exit(1);
        if (a.length < 4) return;
        String e = Engine.load(a[0], a[1], a[2]); if (e != null) throw new Exception(e);
        e = Engine.start(); if (e != null) throw new Exception(e);
        FloatBuffer f = ByteBuffer.wrap(Files.readAllBytes(Path.of(a[3]))).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); float[] x = new float[f.remaining()]; f.get(x);
        Transcript t = new Transcript(); long t0 = System.nanoTime(), worst = 0; int shown = 0; boolean show = x.length < 16000 * 60;
        for (int i = 0; i <= x.length; i += 1600) {
            long s = System.nanoTime(); boolean last = i + 1600 > x.length;
            String ev = new String(last ? Engine.finish() : Engine.push(java.util.Arrays.copyOfRange(x, i, i + 1600), 1600), "UTF-8");
            worst = Math.max(worst, System.nanoTime() - s);
            for (String o : ev.split("(?=\\{\"type\")")) {
                if (o.startsWith("{\"type\":\"partial")) { StringBuilder g = new StringBuilder(); words(o, (w, j) -> Transcript.add(g, w, j)); t.guess(g.toString()); }
                else if (o.startsWith("{\"type\":\"commit") || o.startsWith("{\"type\":\"replace")) { if (o.contains("replace\",")) t.clear(); words(o, t::commit); t.guess(""); }
                else continue;
                if (show && shown++ < 14) System.out.printf("%5.1fs  %s%n", i / 16000., t.text());
            }
        }
        double sec = (System.nanoTime() - t0) / 1e9;
        System.out.printf("audio %.0f s, took %.1f s (%.0fx real time), slowest step %.2f s%n", x.length / 16000., sec, x.length / 16000. / sec, worst / 1e9);
        String full = t.text(); System.out.println(show ? "FINAL: " + full : "words: " + full.split("\\s+").length + ", paragraphs: " + full.split("\n\n").length);
        System.out.println(Files.readString(Path.of("/proc/self/status")).lines().filter(z -> z.startsWith("VmHWM")).findFirst().get());
    }
}
