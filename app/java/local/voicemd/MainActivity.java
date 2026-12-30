package local.voicemd;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One screen: the list of notes, or one note, with the mic always on top. */
public final class MainActivity extends Activity implements RecService.Listener {
    private static final int BG = 0xFF17181C, TEXT = 0xFFE8E8EA, DIM = 0xFF8E9098;
    /** Accent choices: mic button, lighter shade for text and wave, and the theme for the text cursor. */
    private static final int[][] ACCENTS = {
        {0xFF278A5B, 0xFF7BD8AE, R.style.Green}, {0xFF7C6CF2, 0xFFA99FFF, R.style.Purple}, {0xFF3578E5, 0xFF8AB8FF, R.style.Blue},
        {0xFFC9601F, 0xFFFFB27A, R.style.Orange}, {0xFFCF4580, 0xFFFF9CC4, R.style.Pink}, {0xFF666B7A, 0xFFC4C8D4, R.style.Grey}};
    private static final String[] ACCENT_NAMES = {"Green", "Purple", "Blue", "Orange", "Pink", "Grey"};
    private static final int PICK = 1, PERMS = 2;
    private static final Pattern HEAD = Pattern.compile("(?m)^(#{1,6}) .*$"), BOLD = Pattern.compile("\\*\\*[^*\n]+\\*\\*");

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<Notes.Note> notes = new ArrayList<>();
    private float dp;
    private LinearLayout listPage, notePage;
    private TextView empty, title, status;
    private EditText body;
    private MicView mic;
    private LinearLayout recBar;      // time and volume, while recording
    private WaveView wave;
    /** The note on screen. uri stays null until there is something to save (set on the IO thread). */
    private static final class Doc {
        volatile Uri uri; String name;
        Doc(Uri u, String n) { uri = u; name = n; }
    }
    private Doc cur;
    private final List<Notes.Note> all = new ArrayList<>();
    private EditText search;
    private TextView better;          // a title idea
    private TextView big;             // "New note" on the list, "Copy" in a note
    private TextView save, pause, stop;
    private Runnable later;          // a tap to carry out once the text is complete
    private long shown;               // when the recording buttons came up
    private LinearLayout actions;     // big and save
    private android.widget.ImageView gear, arrow;
    private final List<TextView> tinted = new ArrayList<>();
    private boolean dirty, filling;
    private final ForegroundColorSpan guess = new ForegroundColorSpan(DIM);

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return notes.size(); }
        @Override public Object getItem(int i) { return notes.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public View getView(int i, View v, ViewGroup g) {
            LinearLayout row = (LinearLayout) v;
            if (row == null) {
                row = column();
                row.setPadding(px(20), px(14), px(20), px(14));
                TextView a = label(17, TEXT);
                a.setMaxLines(2);
                a.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(a);
                TextView p = label(15, DIM);
                p.setMaxLines(2);
                p.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(p);
                row.addView(label(13, 0xFF6F717A));
            }
            Notes.Note n = notes.get(i);
            ((TextView) row.getChildAt(0)).setText(n.name);
            TextView pre = (TextView) row.getChildAt(1);
            pre.setText(n.text.substring(0, Math.min(400, n.text.length())).replaceAll("[#*>\\s]+", " ").trim());
            pre.setVisibility(pre.length() == 0 ? View.GONE : View.VISIBLE);
            ((TextView) row.getChildAt(2)).setText(DateUtils.getRelativeTimeSpanString(n.time));
            return row;
        }
    };

    private final Runnable autosave = this::saveNow;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!RecService.active) return;
            if (!RecService.recording) { stopped(); return; }
            status.setText(Transcript.clock(RecService.elapsed()));
            ui.postDelayed(this, 200);
        }
    };

    private int px(float v) { return Math.round(v * dp); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView label(float sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private int accent() { return Math.max(0, java.util.Arrays.asList(ACCENT_NAMES).indexOf(Notes.prefs(this).getString("color", ""))); }
    private int light() { return ACCENTS[accent()][1]; }

    private void recolor() {
        int[] a = ACCENTS[accent()];
        getTheme().applyStyle(a[2], true);
        for (TextView t : tinted) t.setTextColor(a[1]);
        gear.setColorFilter(a[1]);
        arrow.setColorFilter(a[1]);
        better.setBackground(pill(android.graphics.Color.rgb(tone(a[0], 16), tone(a[0], 8), tone(a[0], 0))));
        mic.color(a[0]);
        wave.color(a[1]);
        stop.setBackground(ripple(a[0]));
    }

    /** One channel of the background with a little of c in it. */
    private static int tone(int c, int shift) { return ((BG >> shift & 255) * 4 + (c >> shift & 255)) / 5; }

    private android.widget.ImageView icon(int res, String name, View.OnClickListener l) {
        android.widget.ImageView v = new android.widget.ImageView(this);
        v.setImageResource(res);
        v.setPadding(px(12), px(12), px(12), px(12));
        v.setContentDescription(name);
        v.setOnClickListener(l);
        return v;
    }

    private TextView button(String s, View.OnClickListener l) {
        TextView t = label(16, light());
        tinted.add(t);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(px(48));
        t.setMinHeight(px(48));
        t.setPadding(px(12), 0, px(12), 0);
        t.setOnClickListener(l);
        return t;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getTheme().applyStyle(ACCENTS[accent()][2], true);
        dp = getResources().getDisplayMetrics().density;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BG);

        listPage = column();
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(px(20), px(8), px(8), px(8));
        TextView h = label(24, TEXT);
        h.setText("VoiceMD");
        h.setTypeface(Typeface.DEFAULT_BOLD);
        bar.addView(h, new LinearLayout.LayoutParams(0, -2, 1));
        gear = icon(R.drawable.gear, "Settings", v -> settings());
        bar.addView(gear, new LinearLayout.LayoutParams(px(48), px(48)));
        listPage.addView(bar);
        search = new EditText(this);
        search.setHint("Search");
        search.setHintTextColor(DIM);
        search.setTextColor(TEXT);
        search.setTextSize(17);
        search.setSingleLine();
        search.setBackground(pill(0xFF22242A));
        search.setPadding(px(18), px(12), px(18), px(12));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int n, int m) {}
            @Override public void onTextChanged(CharSequence s, int a, int n, int m) {}
            @Override public void afterTextChanged(Editable s) { filter(); }
        });
        LinearLayout.LayoutParams se = new LinearLayout.LayoutParams(-1, -2);
        se.setMargins(px(16), px(4), px(16), px(8));
        listPage.addView(search, se);
        empty = label(17, DIM);
        empty.setPadding(px(20), px(24), px(20), 0);
        empty.setOnClickListener(v -> { if (Notes.folder(this) == null) pick(); });
        listPage.addView(empty);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setClipToPadding(false);
        list.setPadding(0, 0, 0, px(120));
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> { openNote(notes.get(i)); });
        list.setOnItemLongClickListener((p, v, i, id) -> {
            if (RecService.active) return false;
            Notes.Note n = notes.get(i);
            askDelete(n.name, () -> deleteFile(n.uri, this::refresh), () -> {});
            return true;
        });
        listPage.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(listPage);

        notePage = column();
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(4), px(8), px(8), px(8));
        arrow = icon(R.drawable.back, "Back to notes", v -> back());
        top.addView(arrow, new LinearLayout.LayoutParams(px(48), px(48)));
        title = label(15, DIM);
        title.setSingleLine();
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setMinHeight(px(48));
        title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        title.setOnClickListener(v -> rename());
        top.addView(button("Rename", v -> rename()));
        TextView del = button("Delete", v -> delete());
        tinted.remove(del);
        del.setTextColor(0xFFFF8A80);
        top.addView(del);
        notePage.addView(top);
        better = button("", v -> { if (cur != null && v.getTag() != null) renameTo(cur, (String) v.getTag()); });
        better.setSingleLine();
        better.setEllipsize(TextUtils.TruncateAt.END);
        better.setPadding(px(18), 0, px(18), 0);
        better.setVisibility(View.GONE);
        LinearLayout.LayoutParams bt = new LinearLayout.LayoutParams(-2, -2);
        bt.setMargins(px(16), 0, px(16), px(4));
        notePage.addView(better, bt);
        body = new EditText(this);
        body.setBackground(null);
        body.setTextColor(TEXT);
        body.setTextSize(18);
        body.setLineSpacing(0, 1.35f);
        body.setGravity(Gravity.TOP);
        body.setPadding(px(20), px(8), px(20), px(130));
        body.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        body.setSaveEnabled(false);
        body.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int n, int m) {}
            @Override public void onTextChanged(CharSequence s, int a, int n, int m) {}
            @Override public void afterTextChanged(Editable s) {
                if (filling) return;
                dirty = true;
                ui.removeCallbacks(autosave);
                ui.postDelayed(autosave, 800);
            }
        });
        notePage.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(notePage);

        recBar = column();
        recBar.setBackgroundColor(BG);
        recBar.setClickable(true);
        recBar.setPadding(px(20), px(8), px(20), px(20));
        wave = new WaveView(this);
        recBar.addView(wave, new LinearLayout.LayoutParams(-1, px(48)));
        status = label(30, TEXT);
        status.setFontFeatureSettings("tnum");
        status.setSingleLine();
        status.setGravity(Gravity.CENTER);
        status.setIncludeFontPadding(false);
        // Halfway between the wave's middle line and the buttons
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(-1, px(40));
        tp.bottomMargin = px(24);
        recBar.addView(status, tp);
        LinearLayout two = new LinearLayout(this);
        pause = bigButton("Pause", v -> RecService.pause(this));
        two.addView(pause, new LinearLayout.LayoutParams(0, -1, 1));
        stop = bigButton("Stop", v -> {
            if (SystemClock.elapsedRealtime() - shown < 400) return;  // the second half of a double tap on the mic
            RecService.end();
            stopped();
        });
        LinearLayout.LayoutParams st = new LinearLayout.LayoutParams(0, -1, 1);
        st.setMarginStart(px(10));
        two.addView(stop, st);
        recBar.addView(two, new LinearLayout.LayoutParams(-1, px(64)));
        root.addView(recBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        big = bigButton("", v -> { if (notePage.getVisibility() == View.VISIBLE) copy(); else newNote(); });
        save = bigButton("Save", v -> back());
        actions = new LinearLayout(this);
        actions.addView(big, new LinearLayout.LayoutParams(0, -1, 1));
        LinearLayout.LayoutParams sv = new LinearLayout.LayoutParams(0, -1, 1);
        sv.setMarginStart(px(10));
        actions.addView(save, sv);
        FrameLayout.LayoutParams bp = new FrameLayout.LayoutParams(-1, px(64), Gravity.BOTTOM);
        bp.setMargins(px(20), 0, px(108), px(20));
        root.addView(actions, bp);

        mic = new MicView(this, this::startRec);
        root.addView(mic, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
        setContentView(root);
        recolor();
        page(false);
        recBar.setVisibility(View.GONE);
    }

    /** Back to the note's own buttons. The last words may still be coming in. */
    private void stopped() {
        if (recBar.getVisibility() != View.VISIBLE) return;
        ui.removeCallbacks(tick);
        recBar.setVisibility(View.GONE);
        actions.setVisibility(View.VISIBLE);
        mic.setVisibility(View.VISIBLE);
        mic.rest();
        body.setPadding(px(20), px(8), px(20), px(130));
    }

    /** While the last words come in, keeps a tap for when they are there. */
    private boolean hold(Runnable r) {
        if (!RecService.active || RecService.recording) return false;
        later = r;
        return true;
    }

    private void recButtons() {
        pause.setText(RecService.paused ? "Resume" : "Pause");
        status.setTextColor(RecService.paused ? DIM : TEXT);
        wave.setAlpha(RecService.paused ? .4f : 1f);
        wave.invalidate();
    }

    @Override public void onPaused() { recButtons(); }

    private android.graphics.drawable.Drawable ripple(int color) {
        return new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x40FFFFFF), pill(color), null);
    }

    private TextView bigButton(String s, View.OnClickListener l) {
        TextView t = button(s, v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            l.onClick(v);
        });
        tinted.remove(t);
        t.setTextSize(19);
        t.setPadding(px(4), 0, px(4), 0);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(TEXT);
        t.setSingleLine();
        t.setBackground(ripple(0xFF34363F));
        return t;
    }

    private void page(boolean note) {
        listPage.setVisibility(note ? View.GONE : View.VISIBLE);
        notePage.setVisibility(note ? View.VISIBLE : View.GONE);
        big.setText(note ? "Copy" : "New note");
        save.setVisibility(note ? View.VISIBLE : View.GONE);
    }

    private android.graphics.drawable.GradientDrawable pill(int color) {
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(32));
        return g;
    }

    // ---- buttons

    private void show(Doc d) { cur = d; title.setText(d.name); }

    private void copy() {
        if (hold(this::copy)) return;
        String s = body.getText().toString().trim();
        if (s.isEmpty()) { toast("Nothing to copy yet"); return; }
        getSystemService(android.content.ClipboardManager.class).setPrimaryClip(android.content.ClipData.newPlainText("note", s));
        big.setText("Copied ✓");
        ui.postDelayed(() -> { if (notePage.getVisibility() == View.VISIBLE) big.setText("Copy"); }, 1500);
    }

    private void newNote() {
        if (hold(this::newNote)) return;
        if (RecService.active) return;
        if (Notes.folder(this) == null) { pick(); return; }
        int i = 1;
        while (taken(RecService.today() + " " + i)) i++;
        askTitle("New note", RecService.today() + " " + i, "Start", name -> {
            if (RecService.active) return;
            if (taken(name)) { toast("There is already a note called that"); return; }
            show(new Doc(null, name));
            fill("");
            page(true);
        });
    }

    private void askTitle(String head, String name, String ok, java.util.function.Consumer<String> then) {
        EditText e = new EditText(this);
        e.setSingleLine();
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        e.setText(name);
        e.selectAll();
        FrameLayout f = new FrameLayout(this);
        f.setPadding(px(20), px(8), px(20), 0);
        f.addView(e);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(head).setView(f).setNegativeButton("Cancel", null)
                .setPositiveButton(ok, (x, w) -> {
                    String t = Transcript.safe(e.getText().toString());
                    then.accept(t.isEmpty() ? name : t);
                }).create();
        d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        e.requestFocus();
        d.show();
    }

    private boolean taken(String name) {
        for (Notes.Note n : all) if (n.name.equalsIgnoreCase(name)) return true;
        return false;
    }

    private void rename() {
        if (hold(this::rename) || cur == null) return;
        Doc d = cur;
        askTitle("Rename", d.name, "Save", name -> renameTo(d, name));
    }

    private void renameTo(Doc d, String name) {
            if (name.equals(d.name)) return;
            boolean live = RecService.active && d == cur;
            if (RecService.active && !live) return;
            if (!name.equalsIgnoreCase(d.name) && taken(name)) { toast("There is already a note called that"); return; }
            saveNow();
            Notes.IO.execute(() -> {
                try {
                    Uri u = live ? RecService.rename(this, name) : d.uri == null ? null : Notes.rename(this, d.uri, name);
                    if (u != null) d.uri = u;
                    ui.post(() -> { d.name = name; if (cur == d) { title.setText(name); hint(); } });
                } catch (Exception ex) { ui.post(() -> toast("Could not rename: " + ex.getMessage())); }
            });
    }

    /** Offers a title from the first words while the note still has its numbered one. */
    private void hint() {
        String t = cur == null || RecService.active ? null : Transcript.idea(cur.name, body.getText().toString());
        if (t != null && taken(t)) t = null;
        better.setVisibility(t == null ? View.GONE : View.VISIBLE);
        better.setTag(t);
        if (t != null) better.setText("Use title:  " + t.substring(11));
    }

    private void delete() {
        if (hold(this::delete) || cur == null) return;
        Doc d = cur;
        boolean wait = RecService.recording && !RecService.paused;
        if (wait) RecService.pause(this);
        askDelete(d.name, () -> {
            if (cur != d) return;
            Runnable leave = () -> { dirty = false; back(); };
            if (!RecService.active) { deleteFile(d.uri, leave); return; }
            RecService.discard();
            stopped();
            page(false);
            all.removeIf(n -> n.name.equals(d.name));
            filter();
            later = leave;
        }, () -> { if (wait && RecService.recording && RecService.paused) RecService.pause(this); });
    }

    private void askDelete(String name, Runnable yes, Runnable no) {
        boolean[] sure = new boolean[1];
        new AlertDialog.Builder(this).setTitle("Delete this note?").setMessage(name + "\n\nThis can't be undone.")
                .setNegativeButton("Cancel", null).setPositiveButton("Delete", (x, i) -> { sure[0] = true; yes.run(); })
                .setOnDismissListener(x -> { if (!sure[0]) no.run(); }).show();
    }

    private void deleteFile(Uri u, Runnable after) {
        if (RecService.active) return;
        Notes.IO.execute(() -> {
            try { if (u != null) Notes.delete(this, u); }
            catch (Exception ex) { ui.post(() -> toast("Could not delete: " + ex.getMessage())); }
        });
        after.run();
    }

    private void filter() {
        String q = search.getText().toString().trim().toLowerCase();
        notes.clear();
        for (Notes.Note n : all) if (q.isEmpty() || n.name.toLowerCase().contains(q) || n.text.toLowerCase().contains(q)) notes.add(n);
        adapter.notifyDataSetChanged();
        if (!q.isEmpty()) empty.setText("Nothing found");
        else if (Notes.folder(this) != null) empty.setText("Tap the mic and talk.\nIt goes into today's note.");
        empty.setVisibility(notes.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---- recording

    private boolean startRec() {
        if (hold(this::startRec) || RecService.active) return false;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(Build.VERSION.SDK_INT >= 33
                    ? new String[] {Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                    : new String[] {Manifest.permission.RECORD_AUDIO}, PERMS);
            return false;
        }
        if (Notes.folder(this) == null) { pick(); return false; }
        boolean append = notePage.getVisibility() == View.VISIBLE && cur != null;
        saveNow();
        if (!append) { show(new Doc(null, RecService.today())); fill(""); page(true); }
        RecService.begin(this, cur.uri, cur.name, append ? body.getText().toString() : "");
        if (RecService.active) attach();
        return RecService.active;
    }

    /** Show the running recording. */
    private void attach() {
        editable(false);
        if (!RecService.recording) { stopped(); return; }
        recBar.setVisibility(View.VISIBLE);
        better.setVisibility(View.GONE);
        shown = SystemClock.elapsedRealtime();
        recButtons();
        mic.setVisibility(View.GONE);
        body.setPadding(px(20), px(8), px(20), px(226));
        actions.setVisibility(View.GONE);
        ui.removeCallbacks(tick);
        ui.post(tick);
    }

    private void editable(boolean on) {
        body.setFocusable(on);
        body.setFocusableInTouchMode(on);
        body.setCursorVisible(on);
        if (!on) getSystemService(InputMethodManager.class).hideSoftInputFromWindow(body.getWindowToken(), 0);
    }

    @Override public void onText(String full, int solid) {
        Editable e = body.getText();
        int same = 0, n = Math.min(e.length(), full.length());
        while (same < n && e.charAt(same) == full.charAt(same)) same++;
        filling = true;
        e.replace(same, e.length(), full, same, full.length());
        e.removeSpan(guess);
        if (solid < full.length()) e.setSpan(guess, solid, full.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        filling = false;
        body.post(() -> body.bringPointIntoView(body.length()));
    }

    @Override public void onEnd(Uri note, String error) {
        ended(note, error);
        Runnable r = later;
        later = null;
        if (r != null && error == null) r.run();
    }

    private void ended(Uri note, String error) {
        stopped();
        editable(true);
        body.getText().removeSpan(guess);
        if (error != null) {
            toast(error);
            if (cur != null) page(true);  // so the words can still be copied
        }
        if (note == null) {
            // Nothing was saved. Keep any words on screen so they can be copied.
            if (body.length() == 0 && cur != null && cur.name.equals(RecService.today())) { page(false); refresh(); }
            return;
        }
        if (cur == null) cur = new Doc(note, RecService.name);
        cur.uri = note;
        if (!taken(cur.name)) {
            Notes.Note n = new Notes.Note();
            n.uri = note;
            n.name = cur.name;
            n.text = body.getText().toString();
            n.time = System.currentTimeMillis();
            all.add(0, n);
            filter();
        }
        title.setText(cur.name);
        dirty = false;
        style();
        if (error == null) reload();
    }

    // ---- notes

    private void fill(String s) {
        filling = true;
        body.setText(s);
        filling = false;
        dirty = false;
        style();
    }

    private void style() {
        hint();
        Editable e = body.getText();
        for (Object o : e.getSpans(0, e.length(), RelativeSizeSpan.class)) e.removeSpan(o);
        for (Object o : e.getSpans(0, e.length(), StyleSpan.class)) e.removeSpan(o);
        String s = e.toString();
        for (Matcher m = HEAD.matcher(s); m.find(); ) {
            e.setSpan(new RelativeSizeSpan(1.6f - .1f * m.group(1).length()), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            e.setSpan(new StyleSpan(Typeface.BOLD), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        for (Matcher m = BOLD.matcher(s); m.find(); ) e.setSpan(new StyleSpan(Typeface.BOLD), m.start(), m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void openNote(Notes.Note n) {
        if (hold(() -> openNote(n))) return;
        Notes.IO.execute(() -> {
            try {
                String s = Notes.read(this, n.uri);
                ui.post(() -> {
                    if (RecService.active) return;
                    show(new Doc(n.uri, n.name));
                    fill(s);
                    page(true);
                });
            } catch (Exception e) { ui.post(() -> toast("Could not open: " + e.getMessage())); }
        });
    }

    private void saveNow() {
        ui.removeCallbacks(autosave);
        if (!dirty || cur == null || RecService.active) return;
        dirty = false;
        style();
        Doc d = cur;
        String s = body.getText().toString();
        Notes.IO.execute(() -> {
            try {
                if (d.uri == null) {
                    if (s.trim().isEmpty()) return;
                    d.uri = Notes.create(this, d.name);
                }
                Notes.write(this, d.uri, s);
            }
            catch (Exception e) { ui.post(() -> { if (d == cur) dirty = true; toast("Could not save: " + e.getMessage()); }); }
        });
    }

    private void refresh() {
        boolean picked = Notes.folder(this) != null;
        empty.setText(picked ? "Tap the mic and talk.\nIt goes into today's note." : "Tap here to pick a folder for your notes.");
        Notes.IO.execute(() -> {
            List<Notes.Note> l = new ArrayList<>();
            String err = null;
            try { l = Notes.list(this); } catch (Exception e) { err = "Can't open the folder. Pick it again in settings."; }
            List<Notes.Note> got = l;
            String msg = err;
            ui.post(() -> {
                for (Notes.Note n : got) for (Notes.Note o : all) if (o.uri.equals(n.uri)) n.text = o.text;  // until read again
                all.clear();
                all.addAll(got);
                filter();
                if (msg != null) empty.setText(msg);
                Notes.READ.execute(() -> {
                    List<Notes.Note> fresh = new ArrayList<>(got);
                    Notes.texts(this, fresh);
                    ui.post(this::filter);
                });
            });
        });
    }

    private void back() {
        if (RecService.active) {  // to the list at once; the note is saved behind it
            RecService.end();
            stopped();
            page(false);
            later = this::back;
            return;
        }
        saveNow();
        cur = null;
        editable(false);
        editable(true);
        page(false);
        refresh();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (notePage.getVisibility() == View.VISIBLE) back();
        else super.onBackPressed();
    }

    private void pick() {
        if (RecService.active) return;
        toast("Pick a folder for your notes");
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), PICK);
    }

    @Override protected void onActivityResult(int req, int res, Intent d) {
        if (req != PICK || res != RESULT_OK || d == null || d.getData() == null) return;
        getContentResolver().takePersistableUriPermission(d.getData(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        Notes.prefs(this).edit().putString("folder", d.getData().toString()).apply();
        refresh();
    }

    @Override public void onRequestPermissionsResult(int req, String[] p, int[] r) {
        if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) toast("Ready. Tap the mic and talk.");
        else if (r.length > 0) toast("The mic permission is off. Turn it on in Android's app settings.");
    }

    private void settings() {
        if (hold(this::settings)) return;
        if (RecService.active) return;
        LinearLayout l = column();
        l.setPadding(px(24), px(16), px(24), 0);
        l.addView(label("Color"));
        TextView credits = label(14, DIM);
        LinearLayout row = new LinearLayout(this);
        View[] dots = new View[ACCENTS.length];
        for (int i = 0; i < dots.length; i++) {
            int k = i;
            FrameLayout cell = new FrameLayout(this);
            View dot = dots[i] = new View(this);
            cell.addView(dot, new FrameLayout.LayoutParams(px(34), px(34), Gravity.CENTER));
            cell.setContentDescription(ACCENT_NAMES[i]);
            cell.setOnClickListener(v -> {
                Notes.prefs(this).edit().putString("color", ACCENT_NAMES[k]).apply();
                recolor();
                dots(dots, k);
                credits.setLinkTextColor(light());
            });
            row.addView(cell, new LinearLayout.LayoutParams(0, px(56), 1));
        }
        dots(dots, accent());
        l.addView(row);
        TextView f = label("Folder");
        f.setPadding(0, px(12), 0, px(4));
        l.addView(f);
        AlertDialog[] d = new AlertDialog[1];
        Uri u = Notes.folder(this);
        String path = u == null ? "None yet" : android.provider.DocumentsContract.getTreeDocumentId(u);
        TextView where = label(17, 0xFFE8E8EA);
        where.setText(path.substring(path.indexOf(':') + 1));
        where.setGravity(Gravity.CENTER_VERTICAL);
        where.setMinHeight(px(52));
        where.setPadding(px(18), px(8), px(18), px(8));
        where.setBackground(pill(0xFF34363F));
        where.setOnClickListener(v -> { d[0].dismiss(); pick(); });
        l.addView(where, new LinearLayout.LayoutParams(-1, -2));
        TextView md = label("Notes are plain Markdown files. Pick a folder in your Obsidian vault if you like.");
        md.setPadding(0, px(8), 0, 0);
        l.addView(md);
        credits.setText(android.text.Html.fromHtml("Built by <a href='https://x.com/Remidotgg'>@remidotgg</a>"
                + "<br>Inspired by <a href='https://github.com/woheller69/whisperIMEplus'>Whisper+</a> by woheller69"
                + "<br>AI model <a href='https://github.com/dkaraush/tinyasr'>TinyASR</a> by Telegram, offline"
                + "<br><a href='" + bugLink() + "'>Report a bug</a>", 0));
        credits.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        credits.setLinkTextColor(light());
        credits.setLineSpacing(0, 1.7f);
        credits.setPadding(0, px(20), 0, 0);
        l.addView(credits);
        android.widget.ScrollView s = new android.widget.ScrollView(this);
        s.addView(l);
        d[0] = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Settings").setView(s).setPositiveButton("Done", null).show();
    }

    /** A new GitHub issue with the version and phone filled in; nothing is sent until the user posts it. */
    private String bugLink() {
        String v = "?";
        try { v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException ignored) {}
        String text = "What happened:\n\n\nWhat I did just before:\n\n\nVoiceMD " + v + ", Android " + Build.VERSION.RELEASE
                + ", " + Build.MANUFACTURER + " " + Build.MODEL;
        return "https://github.com/remigius-labs/voice-md/issues/new?body=" + Uri.encode(text).replace("'", "%27");
    }

    private TextView label(String s) {
        TextView t = label(14, DIM);
        t.setText(s);
        return t;
    }

    /** Colour dots; the chosen one has a ring. */
    private void dots(View[] v, int chosen) {
        for (int i = 0; i < v.length; i++) {
            android.graphics.drawable.GradientDrawable g = pill(ACCENTS[i][0]);
            if (i == chosen) g.setStroke(px(3), ACCENTS[i][1]);
            v[i].setBackground(g);
            ((View) v[i].getParent()).setSelected(i == chosen);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        RecService.listener = this;
        if (RecService.active) {
            boolean fresh = cur == null;
            if (fresh) show(new Doc(RecService.target, RecService.name));
            if (fresh || RecService.recording) page(true);
            onText(RecService.lastFull, RecService.lastSolid);
            attach();
            return;
        }
        if (recBar.getVisibility() == View.VISIBLE) onEnd(cur == null ? null : cur.uri, null);
        refresh();
        if (notePage.getVisibility() == View.VISIBLE && cur != null && cur.uri != null && !dirty) reload();
    }

    /** Shows what is on disk: another app may have changed it. */
    private void reload() {
        Doc d = cur;
        Notes.IO.execute(() -> {
            try {
                String s = Notes.read(this, d.uri);
                ui.post(() -> {
                    if (d != cur || dirty || RecService.active) return;
                    if (!s.trim().equals(body.getText().toString().trim())) fill(s);
                });
            } catch (Exception ignored) {}
        });
    }

    @Override protected void onPause() { super.onPause(); saveNow(); }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (RecService.listener == this) RecService.listener = null;
    }
}
