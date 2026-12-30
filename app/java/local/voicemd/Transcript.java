package local.voicemd;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The text of one recording: final words plus the current guess. No Android code here, so it can be tested on a PC. */
final class Transcript {
    private final StringBuilder done = new StringBuilder();
    private String guess = "";

    static void add(StringBuilder b, String word, boolean join) {
        if (!join && b.length() > 0 && !Character.isWhitespace(b.charAt(b.length() - 1))) b.append(' ');
        b.append(word);
    }

    void commit(String word, boolean join) { add(done, word, join); }
    void clear() { done.setLength(0); guess = ""; }
    void guess(String g) { guess = g; }

    String finalText() { return clean(done.toString()).trim(); }

    String text() {
        StringBuilder b = new StringBuilder(done);
        if (!guess.isEmpty()) add(b, guess, false);
        return clean(b.toString()).trim();
    }

    private static final Pattern FILLER = Pattern.compile(
            "(,?[ \\t]*)(?<![\\p{L}\\p{N}'’-])(?:u+m+|u+h+m*|e+r+m+|h+m+)(?![\\p{L}\\p{N}'’-])([,.?!…]*)[ \\t]*", Pattern.CASE_INSENSITIVE);
    /** Small words nobody doubles on purpose ("that that" and "very very" stay). */
    private static final Pattern STUTTER = Pattern.compile(
            "(?<![\\p{L}\\p{N}'’-])(the|a|an|to|of|and|i|we|it|in|is|for|but|my|with|if|i'm|it's)(?:,?[ \\t]+\\1)+(?![\\p{L}\\p{N}'’-])", Pattern.CASE_INSENSITIVE);

    /** Takes out "um", "uh" and stutters; keeps sentence ends and capitals right. */
    static String clean(String s) {
        Matcher m = FILLER.matcher(s);
        StringBuilder b = new StringBuilder();
        int at = 0;
        boolean cap = false;
        while (m.find()) {
            piece(b, s.substring(at, m.start()), cap);
            at = m.end();
            int e = b.length() - 1;
            while (e >= 0 && (b.charAt(e) == ' ' || b.charAt(e) == '\t')) e--;
            boolean first = e < 0 || ".?!…\n".indexOf(b.charAt(e)) >= 0;
            String end = m.group(2).replace(",", "");
            if (!first && !end.isEmpty()) b.append(end);
            cap = first;
            if (b.length() > 0 && !Character.isWhitespace(b.charAt(b.length() - 1)) && at < s.length() && s.charAt(at) != '\n') b.append(' ');
        }
        piece(b, s.substring(at), cap);
        return STUTTER.matcher(b).replaceAll("$1");
    }

    private static void piece(StringBuilder b, String p, boolean cap) {
        if (cap && !p.isEmpty()) p = p.substring(0, 1).toUpperCase(Locale.ROOT) + p.substring(1);
        b.append(p);
    }

    /** The note with this recording's text in it: in place of what it said before (block), else at the end. */
    static String merge(String note, String block, String text) {
        int i = block.isEmpty() ? -1 : note.lastIndexOf(block);
        return i < 0 ? append(note, text) : note.substring(0, i) + text + note.substring(i + block.length());
    }

    static String append(String base, String add) {
        if (add.isEmpty()) return base;
        if (base.trim().isEmpty()) return add;
        return base.replaceAll("\\s+$", "") + "\n\n" + add;
    }

    /** Only what a file system and an Obsidian link both like. */
    static String safe(String s) {
        s = s.replaceAll("[\\\\/:*?\"<>|#^\\[\\]\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        while (s.startsWith(".")) s = s.substring(1).trim();
        return s;
    }

    private static final Pattern AUTO = Pattern.compile("(\\d{4}-\\d\\d-\\d\\d) (\\d+|\\d\\d\\.\\d\\d( \\d+)?)");
    private static final Pattern LEAD = Pattern.compile("^(?:(?:so|okay|ok|well|yeah|right|and|but|like|alright)\\b[,. ]*)+", Pattern.CASE_INSENSITIVE);

    /** A better title from the first words of a note that still has its numbered one; null if there is none. */
    static String idea(String name, String text) {
        Matcher m = AUTO.matcher(name);
        if (!m.matches()) return null;
        String t = LEAD.matcher(safe(text.trim().split("(?<=[.?!])\\s|\n")[0])).replaceAll("");
        if (t.split(" ").length < 3) t = LEAD.matcher(safe(text)).replaceAll("");  // a very short first sentence
        String[] w = t.split(" ");
        if (w.length < 3) return null;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < w.length && i < 7 && b.length() + w[i].length() < 48; i++) add(b, w[i], false);
        String s = b.toString().replaceAll("[\\p{Punct}…\\s]+$", "");
        return s.isEmpty() ? null : m.group(1) + " " + s.substring(0, 1).toUpperCase(Locale.ROOT) + s.substring(1);
    }

    /** Volume for the wave, 0..1, from a loudness scale: quiet talking already shows. */
    static float level(float[] x) {
        double e = 1e-9;
        for (float v : x) e += v * v;
        double db = 10 * Math.log10(e / Math.max(1, x.length));
        return (float) Math.max(0, Math.min(1, (db + 55) / 40));
    }

    static String clock(long ms) { return String.format(Locale.US, "%d:%02d", ms / 60000, ms / 1000 % 60); }
}
