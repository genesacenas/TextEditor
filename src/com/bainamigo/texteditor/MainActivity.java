package com.bainamigo.texteditor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.Spannable;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.text.InputType;
import android.text.Layout;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** TextEditor — Bain's own plain text editor for coding.
 *
 *  The law of the house: the file stays plain. What stands in
 *  the editor is the file, byte for byte — saving writes the
 *  exact text as UTF-8, adds nothing, formats nothing. The
 *  line-number gutter and the unwrapped lines are display
 *  aids only; they never touch the bytes.
 *
 *  Files arrive and leave through the system picker (no
 *  storage permission): Open reads, Save writes back to the
 *  same document, Save As creates a new one.
 */
public class MainActivity extends Activity {

    private static final int REQ_OPEN = 41;
    private static final int REQ_SAVE_AS = 42;
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    private static final int TEAL = Color.rgb(0, 105, 92);
    private static final int INK = Color.rgb(33, 33, 33);
    private static final int SUB = Color.rgb(97, 97, 97);
    private static final int GUTTER_BG = Color.rgb(238, 238, 238);

    // The coloring palette — the face only. None of this ever
    // reaches the file: saving writes the plain text.
    private static final int C_STRING = Color.rgb(191, 87, 0);
    private static final int C_COMMENT = Color.rgb(117, 117, 117);
    private static final int C_NUMBER = Color.rgb(123, 31, 162);
    private static final int C_FUNCTION = Color.rgb(21, 101, 192);
    private static final int C_DELIM = Color.rgb(198, 40, 40);
    private static final int C_ARGBG = Color.rgb(227, 242, 253);

    private TextView fileLine;
    private TextView witness;
    private TextView status;
    private TextView gutter;
    private EditText body;
    private LinearLayout rail;
    private Button railBtn;
    private boolean railOn = true;

    private float textSp = 12f;

    private Uri docUri;
    private String docName;
    private boolean dirty;
    private int lastLineCount = -1;

    // Coloring mode by file kind: Java gets the full treatment
    // (it is the fleet's language), shell gets comments and
    // strings, everything else stays plain ink.
    private static final int LANG_JAVA = 1;
    private static final int LANG_SHELL = 2;
    private static final int LANG_XML = 3;
    private static final int LANG_PLAIN = 0;
    private int langMode = LANG_JAVA;
    private final Handler hlHandler =
            new Handler(Looper.getMainLooper());
    private final Runnable hlTask = this::highlightNow;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        textSp = getSharedPreferences("view", MODE_PRIVATE)
                .getFloat("textSp", 12f);
        railOn = getSharedPreferences("view", MODE_PRIVATE)
                .getBoolean("rail_on", true);
        buildUi();
        Intent in = getIntent();
        if (in != null && in.getData() != null) {
            takeGrants(in);
            loadFrom(in.getData());
        } else {
            witness("new file — Open brings one in, typing"
                    + " starts one");
            focusEditor();
        }
    }

    @Override
    protected void onNewIntent(Intent in) {
        super.onNewIntent(in);
        if (in != null && in.getData() != null) {
            takeGrants(in);
            loadFrom(in.getData());
        }
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(10), dp(10), dp(10), dp(6));

        // No title header: the launcher and the file line
        // already say whose face this is, and the space the
        // title claimed belongs to the text. The theme drops
        // its action bar for the same reason (manifest).
        fileLine = new TextView(this);
        fileLine.setText("(untitled)");
        fileLine.setTextSize(13);
        fileLine.setTypeface(Typeface.DEFAULT_BOLD);
        fileLine.setTextColor(TEAL);
        root.addView(fileLine);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(barButton("New", v -> confirmNew()),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(barButton("Open", v -> openPicker()),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(barButton("Save", v -> save()),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(barButton("Save As", v -> saveAsPicker()),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        railBtn = barButton(railOn ? "Rail: On" : "Rail: Off",
                v -> toggleRail());
        row.addView(railBtn,
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(row);

        witness = new TextView(this);
        witness.setTextSize(12);
        witness.setTextColor(SUB);
        root.addView(witness);

        // The code face: a line-number gutter at the left and a
        // body that never wraps — long lines run whole and the
        // pair scrolls sideways together. The body scrolls
        // vertically itself, like an editor; the gutter follows
        // its scroll, line for line.
        LinearLayout codeRow = new LinearLayout(this);
        codeRow.setOrientation(LinearLayout.HORIZONTAL);

        gutter = new TextView(this);
        gutter.setText("1");
        gutter.setTextSize(textSp);
        gutter.setTypeface(Typeface.MONOSPACE);
        gutter.setTextColor(SUB);
        gutter.setGravity(Gravity.RIGHT);
        gutter.setBackgroundColor(GUTTER_BG);
        gutter.setPadding(dp(8), dp(8), dp(8), dp(8));
        codeRow.addView(gutter, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        body = new EditText(this);
        body.setTextSize(textSp);
        body.setTypeface(Typeface.MONOSPACE);
        body.setTextColor(INK);
        body.setGravity(Gravity.TOP);
        body.setBackground(null);
        body.setPadding(dp(8), dp(8), dp(8), dp(8));
        body.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        body.setHorizontallyScrolling(true);
        codeRow.addView(body, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.addView(codeRow);

        // The navigation rail: the keyboard's travel keys,
        // standing at the right edge where the thumb works.
        // The buttons never take focus, so the keyboard stays
        // up and typing continues from wherever they land.
        LinearLayout midRow = new LinearLayout(this);
        midRow.setOrientation(LinearLayout.HORIZONTAL);
        midRow.addView(hsv, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.addView(navButton("\u25B2", v -> moveLine(-1)),
                railLp());
        rail.addView(navButton("\u25BC", v -> moveLine(1)),
                railLp());
        rail.addView(navButton("PgUp", v -> movePage(-1)),
                railLp());
        rail.addView(navButton("PgDn", v -> movePage(1)),
                railLp());
        rail.addView(navButton("Home", v -> moveHomeEnd(true)),
                railLp());
        rail.addView(navButton("End", v -> moveHomeEnd(false)),
                railLp());
        rail.addView(navButton("A+", v -> zoom(1)), railLp());
        rail.addView(navButton("A\u2212", v -> zoom(-1)),
                railLp());
        midRow.addView(rail, new LinearLayout.LayoutParams(dp(54),
                LinearLayout.LayoutParams.MATCH_PARENT));
        rail.setVisibility(railOn ? View.VISIBLE : View.GONE);
        root.addView(midRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        body.setOnScrollChangeListener((v, sx, sy, ox, oy) ->
                gutter.scrollTo(0, sy));
        body.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a,
                    int b, int c) { }
            public void onTextChanged(CharSequence s, int a,
                    int b, int c) { }
            public void afterTextChanged(Editable s) {
                dirty = true;
                int lines = s.toString().split("\n", -1).length;
                if (lines != lastLineCount) {
                    lastLineCount = lines;
                    gutter.setText(lineNumbers(lines));
                }
                gutter.scrollTo(0, body.getScrollY());
                updateStatus();
                scheduleHighlight();
            }
        });

        status = new TextView(this);
        status.setText("1 lines · 0 chars");
        status.setTextSize(12);
        status.setTextColor(SUB);
        root.addView(status);

        TextView foot = new TextView(this);
        foot.setText("Developed by Bain Amigo");
        foot.setTextSize(11);
        foot.setTextColor(SUB);
        foot.setGravity(Gravity.CENTER);
        root.addView(foot);

        setContentView(root);
    }


    private LinearLayout.LayoutParams railLp() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
    }

    private Button navButton(String label,
            View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(10);
        b.setSingleLine(true);
        b.setPadding(dp(2), dp(4), dp(2), dp(4));
        b.setFocusable(false);
        b.setFocusableInTouchMode(false);
        b.setOnClickListener(onClick);
        return b;
    }

    // ---- the navigation rail -------------------------------

    /** One line up or down, holding the column where the
     *  target line allows it. */
    private void moveLine(int dir) {
        Layout lay = body.getLayout();
        if (lay == null) return;
        int sel = dir < 0 ? body.getSelectionStart()
                : body.getSelectionEnd();
        int line = lay.getLineForOffset(sel);
        int target = line + dir;
        if (target < 0 || target >= lay.getLineCount()) return;
        int col = sel - lay.getLineStart(line);
        land(Math.min(lay.getLineStart(target) + col,
                lay.getLineVisibleEnd(target)));
    }

    /** A screenful at a time: the same walk, a page long. */
    private void movePage(int dir) {
        Layout lay = body.getLayout();
        if (lay == null) return;
        int lineHeight = lay.getLineBottom(0) - lay.getLineTop(0);
        int page = lineHeight > 0 ? Math.max(1,
                (body.getHeight() - body.getPaddingTop()
                        - body.getPaddingBottom()) / lineHeight)
                : 10;
        int sel = dir < 0 ? body.getSelectionStart()
                : body.getSelectionEnd();
        int line = lay.getLineForOffset(sel);
        int target = line + dir * page;
        if (target < 0) target = 0;
        if (target >= lay.getLineCount()) {
            target = lay.getLineCount() - 1;
        }
        int col = sel - lay.getLineStart(line);
        land(Math.min(lay.getLineStart(target) + col,
                lay.getLineVisibleEnd(target)));
    }

    /** Home and End, keyboard-true: the current line's two
     *  edges. */
    private void moveHomeEnd(boolean home) {
        Layout lay = body.getLayout();
        if (lay == null) return;
        int line = lay.getLineForOffset(body.getSelectionStart());
        land(home ? lay.getLineStart(line)
                : lay.getLineVisibleEnd(line));
    }


    /** Zoom, the rail's view keys: A+ and A- walk the text
     *  size two points at a time, 8 to 24. Body and gutter
     *  move together — their metrics must match or the
     *  numbers drift off the lines. The level is the user's
     *  own setting and is kept across restarts. */
    private void zoom(int dir) {
        float next = textSp + dir * 2f;
        if (next < 8f) next = 8f;
        if (next > 24f) next = 24f;
        if (next == textSp) return;
        textSp = next;
        body.setTextSize(textSp);
        gutter.setTextSize(textSp);
        getSharedPreferences("view", MODE_PRIVATE).edit()
                .putFloat("textSp", textSp).apply();
        land(body.getSelectionStart());
        updateStatus();
    }

    private void land(int off) {
        int len = body.getText().length();
        if (off < 0) off = 0;
        if (off > len) off = len;
        body.setSelection(off);
        body.bringPointIntoView(off);
    }

    /** The rail's on/off switch, in the top bar where it
     * stays reachable when the rail itself is hidden. The
     * button wears the state, the choice persists with the
     * zoom in the view prefs, and the witness speaks at the
     * tap. The A+/A- zoom rides on the rail, so it hides
     * and returns with it; the size itself is kept. */
    private void toggleRail() {
        railOn = !railOn;
        getSharedPreferences("view", MODE_PRIVATE).edit()
                .putBoolean("rail_on", railOn).apply();
        rail.setVisibility(railOn ? View.VISIBLE : View.GONE);
        railBtn.setText(railOn ? "Rail: On" : "Rail: Off");
        witness(railOn
                ? "navigation rail on - travel keys at the"
                        + " right edge"
                : "navigation rail off - the text takes the"
                        + " full width");
    }

    private Button barButton(String label,
            View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(onClick);
        return b;
    }

    private String lineNumbers(int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            if (i > 1) sb.append('\n');
            sb.append(i);
        }
        return sb.toString();
    }

    // ---- documents -------------------------------------------

    private void openPicker() {
        Intent in = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        in.addCategory(Intent.CATEGORY_OPENABLE);
        in.setType("*/*");
        in.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(in, REQ_OPEN);
    }

    private void saveAsPicker() {
        Intent in = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        in.addCategory(Intent.CATEGORY_OPENABLE);
        in.setType("text/plain");
        in.putExtra(Intent.EXTRA_TITLE,
                docName == null ? "untitled.txt" : docName);
        in.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(in, REQ_SAVE_AS);
    }

    @Override
    protected void onActivityResult(int req, int res,
            Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null
                || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        takeGrants(data, uri);
        if (req == REQ_OPEN) {
            loadFrom(uri);
        } else if (req == REQ_SAVE_AS) {
            docUri = uri;
            docName = displayName(uri);
            langMode = langFor(docName);
            showDoc();
            writeOut();
        }
    }

    private void takeGrants(Intent in) {
        takeGrants(in, in.getData());
    }

    private void takeGrants(Intent in, Uri uri) {
        if (uri == null) return;
        int flags = in.getFlags()
                & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (flags == 0) {
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        }
        try {
            getContentResolver().takePersistableUriPermission(
                    uri, flags);
        } catch (Exception ignored) {
            // The session grant still serves this run.
        }
    }

    private void loadFrom(final Uri uri) {
        witness("reading…");
        new Thread(() -> {
            try {
                InputStream is = getContentResolver()
                        .openInputStream(uri);
                if (is == null) throw new Exception("no stream");
                ByteArrayOutputStream bos =
                        new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                int total = 0;
                while ((n = is.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_BYTES) {
                        is.close();
                        throw new Exception("file past the"
                                + " 2 MB editor gate");
                    }
                    bos.write(buf, 0, n);
                }
                is.close();
                final String text = new String(bos.toByteArray(),
                        StandardCharsets.UTF_8);
                final int fTotal = total;
                final String name = displayName(uri);
                runOnUiThread(() -> {
                    docUri = uri;
                    docName = name;
                    langMode = langFor(name);
                    body.setText(text);
                    body.setSelection(0);
                    dirty = false;
                    updateStatus();
                    showDoc();
                    highlightNow();
                    witness("opened — " + name + " · "
                            + fTotal + " B · " + now());
                });
            } catch (Exception e) {
                final String em = e.getMessage();
                runOnUiThread(() ->
                        witness("open refused: " + em));
            }
        }).start();
    }

    private void save() {
        if (docUri == null) {
            saveAsPicker();
            return;
        }
        writeOut();
    }

    /** Writes the editor's exact text — UTF-8, nothing added,
     *  nothing trimmed. The file is the text. */
    private void writeOut() {
        final Uri uri = docUri;
        final byte[] bytes = body.getText().toString()
                .getBytes(StandardCharsets.UTF_8);
        witness("saving…");
        new Thread(() -> {
            try {
                OutputStream os = getContentResolver()
                        .openOutputStream(uri, "wt");
                if (os == null) throw new Exception("no stream");
                os.write(bytes);
                os.flush();
                os.close();
                runOnUiThread(() -> {
                    dirty = false;
                    witness("saved — " + docName + " · "
                            + bytes.length + " B · " + now());
                    updateStatus();
                });
            } catch (Exception e) {
                final String em = e.getMessage();
                runOnUiThread(() ->
                        witness("save refused: " + em));
            }
        }).start();
    }

    private void confirmNew() {
        if (!dirty) {
            startFresh();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Start a new file?")
                .setMessage("The standing text has unsaved"
                        + " edits. Starting new discards them.")
                .setPositiveButton("Discard",
                        (d, w) -> startFresh())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void startFresh() {
        docUri = null;
        docName = null;
        langMode = LANG_JAVA;
        body.setText("");
        dirty = false;
        updateStatus();
        showDoc();
        witness("new file — typing starts one");
        focusEditor();
    }

    @Override
    public void onBackPressed() {
        if (!dirty) {
            super.onBackPressed();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Unsaved edits")
                .setMessage("This file has edits that are not"
                        + " saved. Leave anyway?")
                .setPositiveButton("Leave",
                        (d, w) -> super.onBackPressed())
                .setNegativeButton("Stay", null)
                .show();
    }

    /** Puts the cursor in the editor and raises the keyboard.
     *  The show is posted to the view's queue: asked before layout,
     *  the system can drop it; asked after, it lands. */
    private void focusEditor() {
        body.requestFocus();
        body.post(() -> {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                            getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(body,
                        android.view.inputmethod.InputMethodManager
                                .SHOW_IMPLICIT);
            }
        });
    }

    // ---- small pieces ----------------------------------------

    /** The status line, composed in one place so it can never
     *  go stale: it reads the dirty flag as it stands now. */
    private void updateStatus() {
        String text = body.getText().toString();
        int lines = text.split("\n", -1).length;
        status.setText(lines + " lines · " + text.length()
                + " chars" + (dirty ? " · edited" : "")
                + (textSp != 12f ? " · " + (int) textSp + "sp"
                        : ""));
    }

    private void showDoc() {
        fileLine.setText(docName == null ? "(untitled)" : docName);
    }

    private String displayName(Uri uri) {
        try {
            Cursor c = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME},
                    null, null, null);
            if (c != null) {
                if (c.moveToFirst()) {
                    String n = c.getString(0);
                    c.close();
                    if (n != null && !n.isEmpty()) return n;
                }
                c.close();
            }
        } catch (Exception ignored) { }
        String seg = uri.getLastPathSegment();
        return seg == null ? "(unnamed)" : seg;
    }

    private void witness(String msg) {
        witness.setText(msg);
    }

    private String now() {
        return new SimpleDateFormat("HH:mm:ss", Locale.US)
                .format(new Date());
    }


    // ---- coloring (the face only — never the file) ----------

    private int langFor(String name) {
        if (name == null) return LANG_JAVA;
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".java")) return LANG_JAVA;
        if (n.endsWith(".sh")) return LANG_SHELL;
        if (n.endsWith(".xml") || n.endsWith(".html")
                || n.endsWith(".htm")) return LANG_XML;
        return LANG_PLAIN;
    }

    /** Colors refresh a beat after typing pauses, so they
     *  never fight the keys. */
    private void scheduleHighlight() {
        hlHandler.removeCallbacks(hlTask);
        hlHandler.postDelayed(hlTask, 600);
    }

    private void highlightNow() {
        Editable e = body.getText();
        if (e == null) return;
        // Clear the previous paint, whatever mode follows.
        for (ForegroundColorSpan sp : e.getSpans(0, e.length(),
                ForegroundColorSpan.class)) e.removeSpan(sp);
        for (BackgroundColorSpan sp : e.getSpans(0, e.length(),
                BackgroundColorSpan.class)) e.removeSpan(sp);
        for (StyleSpan sp : e.getSpans(0, e.length(),
                StyleSpan.class)) e.removeSpan(sp);
        if (langMode == LANG_PLAIN || e.length() > 512 * 1024) {
            return;
        }
        String text = e.toString();
        int selStart = body.getSelectionStart();
        int selEnd = body.getSelectionEnd();
        try {
            if (langMode == LANG_JAVA) paintJava(e, text);
            else if (langMode == LANG_XML) paintXml(e, text);
            else paintShell(e, text);
        } catch (Exception ignored) {
            // Coloring is a courtesy; a failure leaves plain ink.
        }
        if (selStart >= 0 && selEnd >= selStart
                && selEnd <= e.length()) {
            body.setSelection(selStart, selEnd);
        }
    }

    /** Protected ranges first (comments, strings): nothing
     *  inside them takes another color. Then the argument
     *  tint, then tokens: numbers, keywords, function names,
     *  and the delimiters standing in red. */
    private void paintJava(Editable e, String text) {
        java.util.List<int[]> solid = new java.util.ArrayList<>();
        paint(e, "/\\*[\\s\\S]*?\\*/", C_COMMENT,
                false, true, null, solid, text);
        paint(e, "//[^\n]*", C_COMMENT,
                false, true, null, solid, text);
        paint(e, "\"[^\"\n]*\"", C_STRING,
                false, false, null, solid, text);
        paint(e, "'[^'\n]*'", C_STRING,
                false, false, null, solid, text);
        paintArguments(e, text, solid);
        paint(e, "\\b\\d[\\d_]*(\\.[\\d_]+)?[lLfFdD]?\\b",
                C_NUMBER, false, false, solid, null, text);
        paint(e, "\\b(package|import|public|private|protected|"
                + "class|interface|enum|extends|implements|"
                + "static|final|abstract|void|int|long|boolean|"
                + "byte|short|char|float|double|new|return|if|"
                + "else|for|while|do|switch|case|default|break|"
                + "continue|try|catch|finally|throw|throws|this|"
                + "super|null|true|false|instanceof|"
                + "synchronized|volatile|transient|native)\\b",
                TEAL, true, false, solid, null, text);
        paintFunctions(e, text, solid);
        paint(e, "[(){}\\[\\]]", C_DELIM,
                true, false, solid, null, text);
    }


    /** Markup: comments and strings protected first, then
     *  attributes in blue, tag names in teal, the angle
     *  brackets standing as red delimiters. Style and script
     *  bodies ride the same rules for now — their braces take
     *  the delimiter red and their strings the orange. */
    private void paintXml(Editable e, String text) {
        java.util.List<int[]> solid = new java.util.ArrayList<>();
        paint(e, "<!--[\\s\\S]*?-->", C_COMMENT,
                false, true, null, solid, text);
        paint(e, "\"[^\"\n]*\"", C_STRING,
                false, false, null, solid, text);
        paint(e, "[A-Za-z_][\\w.:-]*(?==)", C_FUNCTION,
                false, false, solid, null, text);
        paint(e, "</?[A-Za-z][\\w.:-]*", TEAL,
                true, false, solid, null, text);
        paint(e, "</?|/?>", C_DELIM,
                true, false, solid, null, text);
        paint(e, "[(){}\\[\\]]", C_DELIM,
                true, false, solid, null, text);
    }

    private void paintShell(Editable e, String text) {
        java.util.List<int[]> solid = new java.util.ArrayList<>();
        paint(e, "\"[^\"\n]*\"", C_STRING,
                false, false, null, solid, text);
        paint(e, "'[^'\n]*'", C_STRING,
                false, false, null, solid, text);
        paint(e, "#[^\n]*", C_COMMENT,
                false, true, solid, null, text);
        paint(e, "[(){}\\[\\]]", C_DELIM,
                true, false, solid, null, text);
    }

    private static final Pattern CALL_PATTERN =
            Pattern.compile("([A-Za-z_$][\\w$]*)\\s*\\(");
    private static final java.util.Set<String> KEYWORDS =
            new java.util.HashSet<>(java.util.Arrays.asList(
                    "if", "for", "while", "catch", "switch",
                    "return", "new", "throw", "synchronized",
                    "instanceof", "assert", "sizeof"));

    /** Function names in blue; the ground inside a call's
     *  parentheses tinted pale, so the arguments stand as a
     *  field of their own while their tokens keep their
     *  colors on top. Control words are not functions. */
    private void paintFunctions(Editable e, String text,
            java.util.List<int[]> solid) {
        Matcher m = CALL_PATTERN.matcher(text);
        while (m.find()) {
            if (inside(solid, m.start())) continue;
            if (KEYWORDS.contains(m.group(1))) continue;
            e.setSpan(new ForegroundColorSpan(C_FUNCTION),
                    m.start(1), m.end(1),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            e.setSpan(new StyleSpan(Typeface.BOLD),
                    m.start(1), m.end(1),
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    private void paintArguments(Editable e, String text,
            java.util.List<int[]> solid) {
        Matcher m = CALL_PATTERN.matcher(text);
        while (m.find()) {
            if (inside(solid, m.start())) continue;
            if (KEYWORDS.contains(m.group(1))) continue;
            int open = m.end() - 1;
            int depth = 0;
            int j = open;
            int limit = Math.min(text.length(), open + 4000);
            while (j < limit) {
                int[] r = rangeAt(solid, j);
                if (r != null) {
                    j = r[1];
                    continue;
                }
                char c = text.charAt(j);
                if (c == '(') depth++;
                else if (c == ')') {
                    depth--;
                    if (depth == 0) break;
                }
                j++;
            }
            if (depth == 0 && j > open + 1 && j < text.length()) {
                e.setSpan(new BackgroundColorSpan(C_ARGBG),
                        open + 1, j,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private void paint(Editable e, String regex, int color,
            boolean bold, boolean italic,
            java.util.List<int[]> skip,
            java.util.List<int[]> collect, String text) {
        Matcher m = Pattern.compile(regex).matcher(text);
        while (m.find()) {
            if (skip != null && inside(skip, m.start())) continue;
            e.setSpan(new ForegroundColorSpan(color), m.start(),
                    m.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (bold || italic) {
                e.setSpan(new StyleSpan(bold && italic
                        ? Typeface.BOLD_ITALIC
                        : bold ? Typeface.BOLD : Typeface.ITALIC),
                        m.start(), m.end(),
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (collect != null) {
                collect.add(new int[]{m.start(), m.end()});
            }
        }
    }

    private boolean inside(java.util.List<int[]> ranges, int pos) {
        return rangeAt(ranges, pos) != null;
    }

    private int[] rangeAt(java.util.List<int[]> ranges, int pos) {
        for (int[] r : ranges) {
            if (pos >= r[0] && pos < r[1]) return r;
        }
        return null;
    }

    private int dp(int v) {
        return Math.round(v * getResources()
                .getDisplayMetrics().density);
    }
}
