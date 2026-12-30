package local.voicemd;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Markdown files in the folder the user picked. File work runs on IO, one job at a time. */
final class Notes {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();

    static final class Note { Uri uri; String name; volatile String text = ""; long time; }

    /** Texts for the list: reading them must not hold up a save, so they have their own thread. */
    static final ExecutorService READ = Executors.newSingleThreadExecutor();
    private static final java.util.HashMap<String, Note> seen = new java.util.HashMap<>();

    /** Fills in the texts (preview, search). On READ only. */
    static void texts(Context c, List<Note> l) {
        for (Note n : l) {
            Note old = seen.get(n.uri.toString());
            if (old != null && old.time == n.time) { n.text = old.text; continue; }
            try { n.text = read(c, n.uri); } catch (Exception e) { continue; }
            seen.put(n.uri.toString(), n);
        }
    }

    static Uri rename(Context c, Uri u, String name) throws Exception {
        Uri n = DocumentsContract.renameDocument(c.getContentResolver(), u, name + ".md");
        return n == null ? u : n;
    }

    static void delete(Context c, Uri u) throws Exception {
        if (!DocumentsContract.deleteDocument(c.getContentResolver(), u)) throw new IOException("Android refused");
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("voicemd", Context.MODE_PRIVATE); }

    static Uri folder(Context c) {
        String s = prefs(c).getString("folder", null);
        return s == null ? null : Uri.parse(s);
    }

    static List<Note> list(Context c) throws Exception {
        List<Note> out = new ArrayList<>();
        Uri tree = folder(c);
        if (tree == null) return out;
        Uri kids = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        try (Cursor q = c.getContentResolver().query(kids, new String[] {Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME, Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            while (q != null && q.moveToNext()) {
                String name = q.getString(1);
                if (name == null || !name.toLowerCase().endsWith(".md")) continue;
                Note n = new Note();
                n.uri = DocumentsContract.buildDocumentUriUsingTree(tree, q.getString(0));
                n.name = name.substring(0, name.length() - 3);
                n.time = q.getLong(2);
                out.add(n);
            }
        }
        out.sort((a, b) -> Long.compare(b.time, a.time));
        return out;
    }

    static Uri create(Context c, String name) throws Exception {
        Uri tree = folder(c);
        if (tree == null) throw new IOException("No folder picked");
        Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        // octet-stream: Android keeps the ".md" name exactly as given
        Uri u = DocumentsContract.createDocument(c.getContentResolver(), dir, "application/octet-stream", name + ".md");
        if (u == null) throw new IOException("Could not create the file");
        return u;
    }

    /** The note with this name, or null. */
    static Uri find(Context c, String name) throws Exception {
        for (Note n : list(c)) if (n.name.equals(name)) return n.uri;
        return null;
    }

    static String read(Context c, Uri u) throws Exception {
        try (InputStream in = c.getContentResolver().openInputStream(u)) {
            if (in == null) throw new IOException("Could not open the file");
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return new String(b.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static void write(Context c, Uri u, String text) throws Exception {
        try (OutputStream o = c.getContentResolver().openOutputStream(u, "wt")) {
            if (o == null) throw new IOException("Could not open the file");
            o.write((text.endsWith("\n") || text.isEmpty() ? text : text + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }
}
