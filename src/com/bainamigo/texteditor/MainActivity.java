package com.bainamigo.texteditor;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.Layout;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** TextEditor — Bain's own plain text editor for coding.
 *
 *  The law of the house: the file stays plain. What stands in
 *  the editor is the file, byte for byte — saving writes the
 *  exact text as UTF-8, adds nothing, formats nothing. Colors,
 *  the line-number gutter, bracket marks and find marks are
 *  display aids only; they never touch the bytes.
 *
 *  v1.5 turns the editor into a programmer's editor: auto-indent,
 *  undo/redo, find and replace, a symbol bar, comment toggling,
 *  line tools, more languages, a dark theme and draft recovery.
 *  Everything an edit does is ordinary typed text — nothing is
 *  written that the user could not have typed.
 *
 *  Files arrive and leave through the system picker (no
 *  storage permission): Open reads, Save writes back to the
 *  same document, Save As creates a new one.
 */
public class MainActivity extends Activity {

    private static final int REQ_OPEN = 41;
    private static final int REQ_SAVE_AS = 42;
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int FLAGS = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
    private static final int TEAL = Color.rgb(0, 105, 92);

    // ---- palette (face only; none of it reaches the file) ----

    private boolean dark;
    private int cBg, cInk, cSub, cGutterBg, cFile, cBar,
            cCurLine, cMatch, cFind, cFindCur;
    private int C_KEYWORD, C_STRING, C_COMMENT, C_NUMBER,
            C_FUNCTION, C_DELIM, C_ARGBG;

    private void setPalette(boolean d) {
        dark = d;
        if (!d) {
            cBg = Color.rgb(250, 250, 250);
            cInk = Color.rgb(33, 33, 33);
            cSub = Color.rgb(97, 97, 97);
            cGutterBg = Color.rgb(238, 238, 238);
            cFile = TEAL;
            cBar = Color.rgb(224, 224, 224);
            cCurLine = Color.rgb(255, 252, 224);
            cMatch = Color.rgb(255, 214, 102);
            cFind = Color.rgb(255, 241, 118);
            cFindCur = Color.rgb(255, 167, 38);
            C_KEYWORD = TEAL;
            C_STRING = Color.rgb(191, 87, 0);
            C_COMMENT = Color.rgb(117, 117, 117);
            C_NUMBER = Color.rgb(123, 31, 162);
            C_FUNCTION = Color.rgb(21, 101, 192);
            C_DELIM = Color.rgb(198, 40, 40);
            C_ARGBG = Color.rgb(227, 242, 253);
        } else {
            cBg = Color.rgb(30, 30, 30);
            cInk = Color.rgb(212, 212, 212);
            cSub = Color.rgb(150, 150, 150);
            cGutterBg = Color.rgb(40, 40, 40);
            cFile = Color.rgb(77, 208, 225);
            cBar = Color.rgb(48, 48, 48);
            cCurLine = Color.rgb(44, 44, 44);
            cMatch = Color.rgb(120, 98, 20);
            cFind = Color.rgb(96, 84, 20);
            cFindCur = Color.rgb(170, 105, 10);
            C_KEYWORD = Color.rgb(78, 201, 176);
            C_STRING = Color.rgb(206, 145, 120);
            C_COMMENT = Color.rgb(106, 153, 85);
            C_NUMBER = Color.rgb(181, 206, 168);
            C_FUNCTION = Color.rgb(86, 156, 214);
            C_DELIM = Color.rgb(255, 138, 128);
            C_ARGBG = Color.rgb(38, 50, 64);
        }
    }

    // ---- languages ------------------------------------------

    /** One coding language: what to color and how it comments. */
    private static final class Lang {
        final String name;
        final String keywords;      // regex alternation or null
        final String lineComment;   // "//", "#", "--" or null
        final boolean block;        // /* ... */
        final boolean triple;       // python triple quotes
        final boolean backtick;     // `template` / raw strings
        final boolean xml;          // markup rules
        final boolean colon;        // a trailing ':' opens a block
        final boolean calls;        // color name( ... )
        final boolean ci;           // keywords ignore case
        private Pattern prot, kw, kwExact;
        int[] kinds;

        Lang(String name, String keywords, String lineComment,
                boolean block, boolean triple, boolean backtick,
                boolean xml, boolean colon, boolean calls,
                boolean ci) {
            this.name = name;
            this.keywords = keywords;
            this.lineComment = lineComment;
            this.block = block;
            this.triple = triple;
            this.backtick = backtick;
            this.xml = xml;
            this.colon = colon;
            this.calls = calls;
            this.ci = ci;
        }

        /** Comments and strings in one pass: the leftmost token
         *  wins, so a // inside a string stays a string and a
         *  quote inside a comment stays a comment. kinds[i] is 0
         *  for a comment group, 1 for a string group. */
        Pattern prot() {
            if (prot != null) return prot;
            ArrayList<String> parts = new ArrayList<>();
            ArrayList<Integer> k = new ArrayList<>();
            if (xml) {
                parts.add("<!--[\\s\\S]*?(?:-->|\\z)");
                k.add(0);
                parts.add("\"[^\"\\n]*\"");
                k.add(1);
                parts.add("'[^'\\n]*'");
                k.add(1);
            } else {
                if (block) {
                    parts.add("/\\*[\\s\\S]*?(?:\\*/|\\z)");
                    k.add(0);
                }
                if (lineComment != null) {
                    parts.add(lineComment.equals("#")
                            ? "(?<![^\\s])#[^\\n]*"
                            : Pattern.quote(lineComment) + "[^\\n]*");
                    k.add(0);
                }
                if (triple) {
                    parts.add("\"\"\"[\\s\\S]*?(?:\"\"\"|\\z)");
                    k.add(1);
                    parts.add("'''[\\s\\S]*?(?:'''|\\z)");
                    k.add(1);
                }
                parts.add("\"(?:\\\\.|[^\"\\\\\\n])*\"");
                k.add(1);
                parts.add("'(?:\\\\.|[^'\\\\\\n])*'");
                k.add(1);
                if (backtick) {
                    parts.add("`(?:\\\\.|[^`\\\\])*`");
                    k.add(1);
                }
            }
            StringBuilder sb = new StringBuilder();
            kinds = new int[parts.size()];
            for (int i = 0; i < parts.size(); i++) {
                if (i > 0) sb.append('|');
                sb.append('(').append(parts.get(i)).append(')');
                kinds[i] = k.get(i);
            }
            prot = Pattern.compile(sb.toString());
            return prot;
        }

        Pattern kw() {
            if (keywords == null) return null;
            if (kw == null) {
                kw = Pattern.compile("\\b(?:" + keywords + ")\\b",
                        ci ? Pattern.CASE_INSENSITIVE : 0);
            }
            return kw;
        }

        boolean isKeyword(String w) {
            if (keywords == null) return false;
            if (kwExact == null) {
                kwExact = Pattern.compile("^(?:" + keywords + ")$",
                        ci ? Pattern.CASE_INSENSITIVE : 0);
            }
            return kwExact.matcher(w).matches();
        }
    }

    private static final String JAVA_KW = "package|import|public|"
            + "private|protected|class|interface|enum|extends|"
            + "implements|static|final|abstract|void|int|long|"
            + "boolean|byte|short|char|float|double|new|return|if|"
            + "else|for|while|do|switch|case|default|break|"
            + "continue|try|catch|finally|throw|throws|this|super|"
            + "null|true|false|instanceof|synchronized|volatile|"
            + "transient|native|var|record|assert";
    private static final String KOTLIN_KW = "package|import|class|"
            + "interface|object|fun|val|var|if|else|when|for|while|"
            + "do|return|break|continue|try|catch|finally|throw|"
            + "this|super|null|true|false|is|in|as|override|open|"
            + "abstract|final|private|protected|public|internal|"
            + "data|sealed|enum|companion|suspend|lateinit|by|init|"
            + "constructor|typealias";
    private static final String C_KW = "include|define|ifdef|ifndef|"
            + "endif|pragma|if|else|for|while|do|switch|case|"
            + "default|break|continue|return|goto|struct|union|enum|"
            + "typedef|class|namespace|using|template|typename|"
            + "public|private|protected|virtual|override|static|"
            + "const|constexpr|volatile|extern|inline|void|int|long|"
            + "short|char|float|double|bool|unsigned|signed|auto|"
            + "new|delete|this|nullptr|NULL|true|false|try|catch|"
            + "throw|sizeof|string|var|foreach|in|readonly|sealed|"
            + "abstract|interface";
    private static final String JS_KW = "var|let|const|function|"
            + "return|if|else|for|while|do|switch|case|default|"
            + "break|continue|try|catch|finally|throw|new|this|"
            + "super|class|extends|import|export|from|async|await|"
            + "yield|typeof|instanceof|in|of|delete|void|null|"
            + "undefined|true|false|interface|type|enum|implements|"
            + "public|private|protected|readonly|static";
    private static final String PY_KW = "def|class|return|if|elif|"
            + "else|for|while|break|continue|pass|import|from|as|"
            + "try|except|finally|raise|with|lambda|yield|global|"
            + "nonlocal|in|is|not|and|or|None|True|False|self|"
            + "async|await|del|assert";
    private static final String GO_KW = "package|import|func|var|"
            + "const|type|struct|interface|map|chan|go|defer|return|"
            + "if|else|for|range|switch|case|default|break|continue|"
            + "select|fallthrough|goto|nil|true|false|string|int|"
            + "int64|uint|byte|rune|bool|error|float64";
    private static final String RUST_KW = "fn|let|mut|const|static|"
            + "struct|enum|impl|trait|type|pub|use|mod|crate|self|"
            + "super|if|else|match|for|while|loop|break|continue|"
            + "return|as|in|ref|move|where|async|await|unsafe|dyn|"
            + "true|false|Self|String|Vec|Option|Some|None|Result|"
            + "Ok|Err";
    private static final String SH_KW = "if|then|else|elif|fi|for|"
            + "while|until|do|done|case|esac|in|function|return|"
            + "exit|break|continue|local|export|readonly|unset|"
            + "source|echo|cd|set|shift|trap|true|false|test";
    private static final String SQL_KW = "select|from|where|insert|"
            + "into|values|update|set|delete|create|alter|drop|"
            + "table|index|view|join|inner|left|right|outer|on|"
            + "group|by|order|having|limit|offset|as|and|or|not|"
            + "null|is|in|like|between|distinct|union|all|case|when|"
            + "then|else|end|primary|key|foreign|references|default|"
            + "unique|check|begin|commit|rollback|int|integer|text|"
            + "varchar|real|blob";

    private static final Lang PLAIN = new Lang("Plain text", null,
            null, false, false, false, false, false, false, false);
    private static final Lang JAVA = new Lang("Java", JAVA_KW, "//",
            true, false, false, false, false, true, false);
    private static final Lang KOTLIN = new Lang("Kotlin", KOTLIN_KW,
            "//", true, false, false, false, false, true, false);
    private static final Lang CLIKE = new Lang("C / C++ / C#", C_KW,
            "//", true, false, false, false, false, true, false);
    private static final Lang JS = new Lang("JavaScript / TypeScript",
            JS_KW, "//", true, false, true, false, false, true,
            false);
    private static final Lang JSON = new Lang("JSON", "true|false|null",
            null, false, false, false, false, false, false, false);
    private static final Lang PY = new Lang("Python", PY_KW, "#",
            false, true, false, false, true, true, false);
    private static final Lang GO = new Lang("Go", GO_KW, "//", true,
            false, true, false, false, true, false);
    private static final Lang RUST = new Lang("Rust", RUST_KW, "//",
            true, false, false, false, false, true, false);
    private static final Lang SHELL = new Lang("Shell", SH_KW, "#",
            false, false, false, false, false, false, false);
    private static final Lang SQL = new Lang("SQL", SQL_KW, "--",
            true, false, false, false, false, true, true);
    private static final Lang XML = new Lang("XML / HTML", null, null,
            false, false, false, true, false, false, false);
    private static final Lang CSS = new Lang("CSS", null, null, true,
            false, false, false, false, true, false);
    private static final Lang CONF = new Lang("Config / YAML",
            "true|false|null|yes|no", "#", false, false, false,
            false, true, false, false);
    private static final Lang[] ALL_LANGS = {PLAIN, JAVA, KOTLIN,
            CLIKE, JS, JSON, PY, GO, RUST, SHELL, SQL, XML, CSS,
            CONF};

    /** Language by file name; the shebang line breaks ties.
     *  An untitled file starts as Java, the fleet's language. */
    private Lang detectLang(String name, String firstLine) {
        if (name == null) return JAVA;
        String n = name.toLowerCase(Locale.US);
        int dot = n.lastIndexOf('.');
        String ext = dot >= 0 ? n.substring(dot + 1) : "";
        switch (ext) {
            case "java": case "gradle": case "groovy":
                return JAVA;
            case "kt": case "kts":
                return KOTLIN;
            case "c": case "h": case "cpp": case "cc": case "cxx":
            case "hpp": case "cs":
                return CLIKE;
            case "js": case "mjs": case "ts": case "jsx": case "tsx":
                return JS;
            case "json":
                return JSON;
            case "py":
                return PY;
            case "go":
                return GO;
            case "rs":
                return RUST;
            case "sh": case "bash": case "zsh": case "bashrc":
                return SHELL;
            case "sql":
                return SQL;
            case "xml": case "html": case "htm": case "svg":
            case "xhtml":
                return XML;
            case "css":
                return CSS;
            case "yml": case "yaml": case "toml": case "ini":
            case "conf": case "properties": case "cfg": case "env":
                return CONF;
            default:
                break;
        }
        if (n.equals("makefile") || n.equals("dockerfile")
                || n.equals(".gitignore")) {
            return CONF;
        }
        if (firstLine != null && firstLine.startsWith("#!")) {
            if (firstLine.contains("python")) return PY;
            if (firstLine.contains("node")) return JS;
            return SHELL;
        }
        return PLAIN;
    }

    // ---- views and state -----------------------------------

    private LinearLayout root;
    private TextView fileLine;
    private TextView witness;
    private TextView status;
    private TextView foot;
    private TextView gutter;
    private EditText body;
    private LinearLayout rail;
    private Button railBtn;
    private HorizontalScrollView symScroll;
    private HorizontalScrollView symScroll2;
    private GridLayout symGrid;
    private LinearLayout findBar;
    private EditText findField;
    private EditText replaceField;
    private Button caseBtn;
    private Button regexBtn;

    private boolean railOn = true;
    private float textSp = 12f;
    private boolean autoIndent = true;
    private boolean autoClose = true;
    private boolean curLineOn = true;
    private int tabSize = 4;            // 0 = a real tab character
    private boolean findCase = false;
    private boolean findRegex = false;

    private Uri docUri;
    private String docName;
    private boolean dirty;
    private int lastLineCount = -1;
    private Lang lang = JAVA;

    private final Handler hlHandler = new Handler(Looper.getMainLooper());
    private final Runnable hlTask = this::highlightNow;
    private final Runnable bracketTask = this::updateBracketMatch;

    /** Spans that survive a re-color: bracket and find marks. */
    private static final class KeepSpan extends BackgroundColorSpan {
        KeepSpan(int color) {
            super(color);
        }
    }

    private final ArrayList<KeepSpan> bracketSpans = new ArrayList<>();
    private final ArrayList<KeepSpan> findSpans = new ArrayList<>();
    private KeepSpan curSpan;

    // undo / redo
    private static final class Edit {
        int start;
        String oldT;
        String newT;
        long time;

        Edit(int s, String o, String n, long t) {
            start = s;
            oldT = o;
            newT = n;
            time = t;
        }
    }

    private final ArrayList<Edit> undoStack = new ArrayList<>();
    private final ArrayList<Edit> redoStack = new ArrayList<>();
    private boolean suppress;       // our own edits are not recorded
    private boolean suppressSelf;   // and trigger no auto-indent/close
    private String oldSeg;
    private int selfPos = -1;
    private int delPos = -1;
    private char delChar;

    // ---- the code face: current-line band + selection hook ----

    private final class CodeEdit extends EditText {
        private final Paint curPaint = new Paint();
        private final Rect clip = new Rect();

        CodeEdit(Context c) {
            super(c);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (curLineOn) {
                Layout lay = getLayout();
                int s = getSelectionStart();
                if (lay != null && s >= 0 && s == getSelectionEnd()
                        && s <= getText().length()) {
                    int line = lay.getLineForOffset(s);
                    canvas.getClipBounds(clip);
                    curPaint.setColor(cCurLine);
                    int top = getExtendedPaddingTop()
                            + lay.getLineTop(line);
                    int bottom = getExtendedPaddingTop()
                            + lay.getLineBottom(line);
                    canvas.drawRect(clip.left, top, clip.right,
                            bottom, curPaint);
                }
            }
            super.onDraw(canvas);
        }

        @Override
        protected void onSelectionChanged(int a, int b) {
            super.onSelectionChanged(a, b);
            // The marks are painted a beat later: spans must not
            // change while the text is still mid-edit.
            hlHandler.removeCallbacks(bracketTask);
            hlHandler.post(bracketTask);
        }
    }

    // ---- life cycle -------------------------------------------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SharedPreferences sp = getSharedPreferences("view", MODE_PRIVATE);
        textSp = sp.getFloat("textSp", 12f);
        railOn = sp.getBoolean("rail_on", true);
        tabSize = sp.getInt("tab_size", 4);
        autoIndent = sp.getBoolean("auto_indent", true);
        autoClose = sp.getBoolean("auto_close", true);
        curLineOn = sp.getBoolean("cur_line", true);
        setPalette(sp.getBoolean("dark", false));
        buildUi();
        applyTheme();
        Intent in = getIntent();
        if (in != null && in.getData() != null) {
            takeGrants(in);
            loadFrom(in.getData());
        } else if (!offerDraft()) {
            witness("new file — Open brings one in, typing"
                    + " starts one");
            focusEditor();
        }
    }

    @Override
    protected void onNewIntent(Intent in) {
        super.onNewIntent(in);
        if (in != null && in.getData() != null) {
            final Uri uri = in.getData();
            takeGrants(in);
            confirmDiscard("Open another file?", () -> loadFrom(uri));
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveDraft();
    }

    @Override
    protected void onDestroy() {
        hlHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    // ---- UI ---------------------------------------------------

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(10), dp(10), dp(10), dp(6));

        fileLine = new TextView(this);
        fileLine.setText("(untitled)");
        fileLine.setTextSize(13);
        fileLine.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(fileLine);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(barButton("New", v -> confirmNew()),
                new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(barButton("Open", v -> confirmDiscard(
                        "Open another file?", this::openPicker)),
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
        gutter.setGravity(Gravity.RIGHT);
        gutter.setPadding(dp(8), dp(8), dp(8), dp(8));
        codeRow.addView(gutter, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        body = new CodeEdit(this);
        body.setTextSize(textSp);
        body.setTypeface(Typeface.MONOSPACE);
        body.setGravity(Gravity.TOP);
        body.setBackground(null);
        body.setPadding(dp(8), dp(8), dp(8), dp(8));
        body.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        body.setHorizontallyScrolling(true);
        body.setOnKeyListener(this::onBodyKey);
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
            public void beforeTextChanged(CharSequence s, int start,
                    int count, int after) {
                oldSeg = suppress ? null
                        : (count > 0 ? s.subSequence(start,
                                start + count).toString() : "");
            }

            public void onTextChanged(CharSequence s, int start,
                    int before, int count) {
                if (suppress) return;
                String nw = count > 0 ? s.subSequence(start,
                        start + count).toString() : "";
                String old = oldSeg == null ? "" : oldSeg;
                oldSeg = null;
                recordEdit(start, old, nw);
                selfPos = -1;
                delPos = -1;
                if (!suppressSelf) {
                    if (before == 0 && count == 1) {
                        selfPos = start;
                    } else if (before == 1 && count == 0
                            && old.length() == 1) {
                        delPos = start;
                        delChar = old.charAt(0);
                    }
                }
            }

            public void afterTextChanged(Editable s) {
                dirty = true;
                if (!suppress) {
                    if (selfPos >= 0) {
                        int p = selfPos;
                        selfPos = -1;
                        selfEdit(s, p);
                    } else if (delPos >= 0) {
                        int p = delPos;
                        delPos = -1;
                        pairDelete(s, p, delChar);
                    }
                }
                updateStatus();
                gutter.scrollTo(0, body.getScrollY());
                scheduleHighlight();
            }
        });

        // Find and replace, at the bottom where the thumb is.
        findBar = new LinearLayout(this);
        findBar.setOrientation(LinearLayout.VERTICAL);
        findBar.setPadding(dp(4), dp(2), dp(4), dp(2));
        findBar.setVisibility(View.GONE);

        LinearLayout fRow = new LinearLayout(this);
        fRow.setOrientation(LinearLayout.HORIZONTAL);
        findField = smallField("Find");
        findField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        findField.setOnEditorActionListener((v, actionId, ev) -> {
            findStep(true, false);
            return true;
        });
        findField.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a,
                    int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b,
                    int c) { }
            public void afterTextChanged(Editable s) {
                findStep(true, true);
            }
        });
        fRow.addView(findField, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        caseBtn = smallButton("Aa", v -> {
            findCase = !findCase;
            caseBtn.setAlpha(findCase ? 1f : 0.45f);
            findStep(true, true);
        });
        caseBtn.setAlpha(0.45f);
        fRow.addView(caseBtn);
        regexBtn = smallButton(".*", v -> {
            findRegex = !findRegex;
            regexBtn.setAlpha(findRegex ? 1f : 0.45f);
            findStep(true, true);
        });
        regexBtn.setAlpha(0.45f);
        fRow.addView(regexBtn);
        fRow.addView(smallButton("\u25B2", v -> findStep(false, false)));
        fRow.addView(smallButton("\u25BC", v -> findStep(true, false)));
        fRow.addView(smallButton("X", v -> closeFind()));
        findBar.addView(fRow);

        LinearLayout rRow = new LinearLayout(this);
        rRow.setOrientation(LinearLayout.HORIZONTAL);
        replaceField = smallField("Replace with");
        rRow.addView(replaceField, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rRow.addView(smallButton("Replace", v -> replaceCurrent()));
        rRow.addView(smallButton("All", v -> replaceAll()));
        findBar.addView(rRow);
        root.addView(findBar);

        // One scrolling strip above the keyboard: Tab, undo,
        // find, the menu, then the symbols a phone keyboard
        // hides. None of the buttons takes focus.
        symScroll = new HorizontalScrollView(this);
        symScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout sym = new LinearLayout(this);
        sym.setOrientation(LinearLayout.HORIZONTAL);
        sym.addView(symButton("SYM", true, v -> symGrid.setVisibility(
                symGrid.getVisibility() == View.VISIBLE
                        ? View.GONE : View.VISIBLE)));
        sym.addView(symButton("Tab", true, v -> indentSel(false)));
        sym.addView(symButton("UnTab", true, v -> indentSel(true)));
        sym.addView(symButton("Undo", true, v -> undo()));
        sym.addView(symButton("Redo", true, v -> redo()));
        sym.addView(symButton("Find", true, v -> openFind()));
        sym.addView(symButton("Go to", true,
                v -> gotoLinePrompt()));
        sym.addView(symButton("More", true, v -> showMore()));
        // Row 1: every ASCII punctuation mark, complete.
        String[] syms = {"{", "}", "(", ")", "[", "]", ";", ":",
                "\"", "'", "`", "<", ">", "=", "/", "\\", "|", "&",
                "!", "?", "~", "^", "_", "-", "+", "*", "#", "$",
                "%", "@", ",", "."};
        for (final String s : syms) {
            sym.addView(symButton(s, false, v -> typeText(s)));
        }
        symScroll.addView(sym);
        root.addView(symScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // Row 2: the operator pairs and comment marks a
        // programmer reaches for, one tap each.
        symScroll2 = new HorizontalScrollView(this);
        symScroll2.setHorizontalScrollBarEnabled(false);
        LinearLayout sym2 = new LinearLayout(this);
        sym2.setOrientation(LinearLayout.HORIZONTAL);
        String[] ops = {"->", "=>", "!=", "==", ">=", "<=", "&&",
                "||", "++", "--", "+=", "-=", "*=", "/=", "%=",
                "<<", ">>", "//", "/*", "*/", "/**", "::", "...",
                "?:", "${", "#!", "\\n", "\\t"};
        for (final String s : ops) {
            sym2.addView(symButton(s, false, v -> typeText(s)));
        }
        symScroll2.addView(sym2);
        root.addView(symScroll2, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // SYM grid: every special character and operator pair
        // visible at once, no scrolling. Hidden until SYM.
        symGrid = new GridLayout(this);
        symGrid.setColumnCount(8);
        symGrid.setVisibility(View.GONE);
        String[] all = {"{", "}", "(", ")", "[", "]", ";", ":",
                "\"", "'", "`", "<", ">", "=", "/", "\\", "|", "&",
                "!", "?", "~", "^", "_", "-", "+", "*", "#", "$",
                "%", "@", ",", ".", "->", "=>", "!=", "==", ">=",
                "<=", "&&", "||", "++", "--", "+=", "-=", "*=",
                "/=", "%=", "<<", ">>", "//", "/*", "*/", "/**",
                "::", "...", "?:", "${", "#!", "\\n", "\\t"};
        for (final String s : all) {
            Button gb = symButton(s, false, v -> typeText(s));
            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = 0;
            glp.height = GridLayout.LayoutParams.WRAP_CONTENT;
            glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
            symGrid.addView(gb, glp);
        }
        root.addView(symGrid, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        status = new TextView(this);
        status.setText("Ln 1, Col 1 · 1 lines · 0 chars");
        status.setTextSize(12);
        root.addView(status);

        foot = new TextView(this);
        foot.setText("Developed by Bain Amigo");
        foot.setTextSize(11);
        foot.setGravity(Gravity.CENTER);
        root.addView(foot);

        setContentView(root);
    }

    private void applyTheme() {
        root.setBackgroundColor(cBg);
        fileLine.setTextColor(cFile);
        witness.setTextColor(cSub);
        status.setTextColor(cSub);
        foot.setTextColor(cSub);
        gutter.setTextColor(cSub);
        gutter.setBackgroundColor(cGutterBg);
        body.setTextColor(cInk);
        findBar.setBackgroundColor(cBar);
        symScroll.setBackgroundColor(cBar);
        symScroll2.setBackgroundColor(cBar);
        symGrid.setBackgroundColor(cBar);
        findField.setTextColor(cInk);
        findField.setHintTextColor(cSub);
        replaceField.setTextColor(cInk);
        replaceField.setHintTextColor(cSub);
        try {
            GradientDrawable g = new GradientDrawable();
            g.setColor(dark ? cInk : TEAL);
            g.setSize(dp(2), dp(2));
            body.setTextCursorDrawable(g);
        } catch (Throwable ignored) {
            // The default cursor serves.
        }
        body.invalidate();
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

    private Button barButton(String label,
            View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(onClick);
        return b;
    }

    private Button smallButton(String label,
            View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(13);
        b.setMinWidth(0);
        b.setMinimumWidth(dp(38));
        b.setMinHeight(0);
        b.setMinimumHeight(dp(38));
        b.setPadding(dp(6), 0, dp(6), 0);
        b.setFocusable(false);
        b.setFocusableInTouchMode(false);
        b.setOnClickListener(onClick);
        return b;
    }

    private Button symButton(String label, boolean action,
            View.OnClickListener onClick) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(action ? 13 : 16);
        b.setTypeface(action ? Typeface.DEFAULT_BOLD
                : Typeface.MONOSPACE);
        b.setMinWidth(0);
        b.setMinimumWidth(dp(action ? 52 : 38));
        b.setMinHeight(0);
        b.setMinimumHeight(dp(40));
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setFocusable(false);
        b.setFocusableInTouchMode(false);
        b.setOnClickListener(onClick);
        return b;
    }

    private EditText smallField(String hint) {
        EditText f = new EditText(this);
        f.setHint(hint);
        f.setSingleLine(true);
        f.setTextSize(14);
        f.setTypeface(Typeface.MONOSPACE);
        f.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        return f;
    }

    // ---- the navigation rail ----------------------------------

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
     * stays reachable when the rail itself is hidden. */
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

    private String lineNumbers(int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= count; i++) {
            if (i > 1) sb.append('\n');
            sb.append(i);
        }
        return sb.toString();
    }

    // ---- documents --------------------------------------------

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
            lang = detectLang(docName, firstLineOf(
                    body.getText().toString()));
            showDoc();
            writeOut();
            highlightNow();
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

    private String firstLineOf(String text) {
        int nl = text.indexOf('\n');
        return nl < 0 ? text : text.substring(0, nl);
    }

    /** Puts a whole document into the editor: not an edit, so
     *  nothing is recorded and the history starts clean. */
    private void setDocText(String text) {
        suppress = true;
        try {
            body.setText(text);
        } finally {
            suppress = false;
        }
        undoStack.clear();
        redoStack.clear();
        bracketSpans.clear();
        findSpans.clear();
        curSpan = null;
        lastLineCount = -1;
        body.setSelection(0);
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
                    lang = detectLang(name, firstLineOf(text));
                    setDocText(text);
                    dirty = false;
                    clearDraft();
                    updateStatus();
                    showDoc();
                    highlightNow();
                    witness("opened — " + name + " · "
                            + fTotal + " B · " + lang.name
                            + " · " + now());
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
                    clearDraft();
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

    /** Asks before any action that would throw unsaved edits
     *  away; runs it straight away when nothing is unsaved. */
    private void confirmDiscard(String title, final Runnable next) {
        if (!dirty) {
            next.run();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage("The standing text has unsaved"
                        + " edits. Continuing discards them.")
                .setPositiveButton("Discard", (d, w) -> next.run())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmNew() {
        confirmDiscard("Start a new file?", this::startFresh);
    }

    private void startFresh() {
        docUri = null;
        docName = null;
        lang = JAVA;
        setDocText("");
        dirty = false;
        clearDraft();
        updateStatus();
        showDoc();
        highlightNow();
        witness("new file — typing starts one");
        focusEditor();
    }

    @Override
    public void onBackPressed() {
        if (findBar.getVisibility() == View.VISIBLE) {
            closeFind();
            return;
        }
        if (!dirty) {
            super.onBackPressed();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Unsaved edits")
                .setMessage("This file has edits that are not"
                        + " saved. Leave anyway?")
                .setPositiveButton("Leave", (d, w) -> {
                    dirty = false;
                    clearDraft();
                    super.onBackPressed();
                })
                .setNegativeButton("Stay", null)
                .show();
    }

    /** Puts the cursor in the editor and raises the keyboard. */
    private void focusEditor() {
        showKeyboard(body);
    }

    private void showKeyboard(final View v) {
        v.requestFocus();
        v.post(() -> {
            InputMethodManager imm = (InputMethodManager)
                    getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(v,
                        InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    // ---- draft recovery ---------------------------------------
    // Android may end the app while you are away in Termux. The
    // unsaved text is parked in the app's private folder and
    // offered back on the next start. The file you edit is never
    // touched by this; only Save writes it.

    private void saveDraft() {
        if (!dirty || body == null) return;
        try {
            String t = body.getText().toString();
            if (t.length() > MAX_BYTES / 2) return;
            FileOutputStream fo = openFileOutput("draft.txt",
                    MODE_PRIVATE);
            fo.write(t.getBytes(StandardCharsets.UTF_8));
            fo.close();
            getSharedPreferences("draft", MODE_PRIVATE).edit()
                    .putBoolean("has", true)
                    .putString("uri", docUri == null ? ""
                            : docUri.toString())
                    .putString("name", docName == null ? ""
                            : docName)
                    .apply();
        } catch (Exception ignored) {
            // A draft is a courtesy.
        }
    }

    private void clearDraft() {
        getSharedPreferences("draft", MODE_PRIVATE).edit()
                .putBoolean("has", false).apply();
        deleteFile("draft.txt");
    }

    private boolean offerDraft() {
        SharedPreferences dp = getSharedPreferences("draft",
                MODE_PRIVATE);
        if (!dp.getBoolean("has", false)) return false;
        final File f = new File(getFilesDir(), "draft.txt");
        if (!f.exists()) return false;
        final String uriS = dp.getString("uri", "");
        final String nm = dp.getString("name", "");
        new AlertDialog.Builder(this)
                .setTitle("Restore unsaved draft?")
                .setMessage("TextEditor kept your last unsaved"
                        + " edits" + (nm.isEmpty() ? "."
                                : " of " + nm + "."))
                .setPositiveButton("Restore",
                        (d, w) -> restoreDraft(f, uriS, nm))
                .setNegativeButton("Discard", (d, w) -> clearDraft())
                .show();
        return true;
    }

    private void restoreDraft(File f, String uriS, String nm) {
        try {
            FileInputStream fi = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fi.read(buf)) != -1) bos.write(buf, 0, n);
            fi.close();
            String text = new String(bos.toByteArray(),
                    StandardCharsets.UTF_8);
            docUri = uriS.isEmpty() ? null : Uri.parse(uriS);
            docName = nm.isEmpty() ? null : nm;
            lang = detectLang(docName, firstLineOf(text));
            setDocText(text);
            dirty = true;
            updateStatus();
            showDoc();
            highlightNow();
            witness("draft restored — Save writes it out");
        } catch (Exception e) {
            witness("draft could not be read");
        }
    }

    // ---- small pieces -----------------------------------------

    /** The status line, composed in one place so it can never
     *  go stale: line and column of the cursor, totals, and the
     *  dirty flag as it stands now. */
    private void updateStatus() {
        String t = body.getText().toString();
        int n = t.length();
        int sel = Math.max(0, Math.min(body.getSelectionStart(), n));
        int lines = 1;
        int ln = 1;
        int lineStart = 0;
        int i = t.indexOf('\n');
        while (i >= 0) {
            lines++;
            if (i < sel) {
                ln++;
                lineStart = i + 1;
            }
            i = t.indexOf('\n', i + 1);
        }
        int col = sel - lineStart + 1;
        if (lines != lastLineCount) {
            lastLineCount = lines;
            gutter.setText(lineNumbers(lines));
        }
        status.setText("Ln " + ln + ", Col " + col + " · " + lines
                + " lines · " + n + " chars"
                + (dirty ? " · edited" : "")
                + (textSp != 12f ? " · " + (int) textSp + "sp" : ""));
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

    private int dp(int v) {
        return Math.round(v * getResources()
                .getDisplayMetrics().density);
    }

    // ---- undo / redo ------------------------------------------

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** Records one change. Typing a word, or backspacing one,
     *  is a single step; everything else stands alone. */
    private void recordEdit(int start, String oldT, String newT) {
        if (oldT.isEmpty() && newT.isEmpty()) return;
        redoStack.clear();
        if (oldT.length() + newT.length() > 400000) {
            undoStack.clear();   // too big to keep a copy of
            return;
        }
        long t = SystemClock.uptimeMillis();
        Edit last = undoStack.isEmpty() ? null
                : undoStack.get(undoStack.size() - 1);
        if (last != null && t - last.time < 1500
                && !last.newT.contains("\n")) {
            // typing a word, one character at a time
            if (oldT.isEmpty() && last.oldT.isEmpty()
                    && newT.length() == 1
                    && isWordChar(newT.charAt(0))
                    && last.newT.length() > 0
                    && isWordChar(last.newT.charAt(
                            last.newT.length() - 1))
                    && start == last.start + last.newT.length()) {
                last.newT += newT;
                last.time = t;
                return;
            }
            // backspacing a word
            if (newT.isEmpty() && last.newT.isEmpty()
                    && oldT.length() == 1
                    && isWordChar(oldT.charAt(0))
                    && start + 1 == last.start) {
                last.start = start;
                last.oldT = oldT + last.oldT;
                last.time = t;
                return;
            }
            // a keyboard re-writing the word being typed
            int rel = start - last.start;
            if (!oldT.isEmpty() && !newT.isEmpty() && rel >= 0
                    && start + oldT.length()
                            == last.start + last.newT.length()
                    && !newT.contains("\n")) {
                last.newT = last.newT.substring(0, rel) + newT;
                last.time = t;
                return;
            }
        }
        pushEdit(start, oldT, newT);
    }

    private void pushEdit(int start, String oldT, String newT) {
        undoStack.add(new Edit(start, oldT, newT,
                SystemClock.uptimeMillis()));
        if (undoStack.size() > 1000) undoStack.remove(0);
        redoStack.clear();
    }

    private Edit topEdit() {
        return undoStack.isEmpty() ? null
                : undoStack.get(undoStack.size() - 1);
    }

    /** Auto-indent and auto-close add text right after a typed
     *  key; that text belongs to the same undo step. */
    private void amendLast(String add) {
        Edit last = topEdit();
        if (last != null && last.oldT.isEmpty()) last.newT += add;
    }

    private void applyEdit(int start, int removeLen, String ins) {
        Editable e = body.getText();
        start = Math.max(0, Math.min(start, e.length()));
        int end = Math.min(e.length(), start + removeLen);
        suppress = true;
        try {
            e.replace(start, end, ins);
        } finally {
            suppress = false;
        }
    }

    private void undo() {
        if (undoStack.isEmpty()) {
            witness("nothing to undo");
            return;
        }
        Edit ed = undoStack.remove(undoStack.size() - 1);
        applyEdit(ed.start, ed.newT.length(), ed.oldT);
        redoStack.add(ed);
        land(ed.start + ed.oldT.length());
        witness("undo");
    }

    private void redo() {
        if (redoStack.isEmpty()) {
            witness("nothing to redo");
            return;
        }
        Edit ed = redoStack.remove(redoStack.size() - 1);
        applyEdit(ed.start, ed.oldT.length(), ed.newT);
        undoStack.add(ed);
        land(ed.start + ed.newT.length());
        witness("redo");
    }

    // ---- typing helpers: auto-indent, auto-close ---------------

    private String unit() {
        if (tabSize == 0) return "\t";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < tabSize; i++) sb.append(' ');
        return sb.toString();
    }

    private static int lineStartOf(CharSequence t, int pos) {
        int i = Math.min(pos, t.length());
        while (i > 0 && t.charAt(i - 1) != '\n') i--;
        return i;
    }

    private static int lineEndOf(CharSequence t, int pos) {
        int n = t.length();
        int i = Math.max(0, pos);
        while (i < n && t.charAt(i) != '\n') i++;
        return i;
    }

    private static char closerFor(char c) {
        switch (c) {
            case '(': return ')';
            case '[': return ']';
            case '{': return '}';
            case '"': return '"';
            case '\'': return '\'';
            default: return 0;
        }
    }

    private static boolean isCloser(char c) {
        return c == ')' || c == ']' || c == '}' || c == '"'
                || c == '\'';
    }

    /** The caret is set a beat later: the keyboard places its
     *  own caret after the edit is over, and would win. */
    private void caretLater(final int off) {
        body.post(() -> {
            int len = body.getText().length();
            body.setSelection(Math.max(0, Math.min(off, len)));
        });
    }

    /** One typed character was just inserted at pos. */
    private void selfEdit(Editable e, int pos) {
        if (pos < 0 || pos >= e.length()) return;
        char c = e.charAt(pos);
        if (c == '\n') {
            if (autoIndent) autoIndentAt(e, pos);
            return;
        }
        if (lang == PLAIN) return;
        char next = pos + 1 < e.length() ? e.charAt(pos + 1) : 0;
        // typing a closer over an existing one just steps past it
        if (autoClose && isCloser(c) && next == c) {
            suppress = true;
            try {
                e.delete(pos, pos + 1);
            } finally {
                suppress = false;
            }
            Edit last = topEdit();
            if (last != null && last.oldT.isEmpty()
                    && last.newT.equals(String.valueOf(c))) {
                undoStack.remove(undoStack.size() - 1);
            }
            caretLater(pos + 1);
            return;
        }
        if (c == '}' && autoIndent) dedentCloser(e, pos);
        if (!autoClose) return;
        char close = closerFor(c);
        if (close == 0) return;
        char prev = pos > 0 ? e.charAt(pos - 1) : 0;
        if (c == '"' || c == '\'') {
            // no pairing inside words (it's, don't) or after \
            if (isWordChar(prev) || isWordChar(next)
                    || prev == '\\') {
                return;
            }
        } else if (next != 0 && !Character.isWhitespace(next)
                && ")]}>;,.:".indexOf(next) < 0) {
            return;
        }
        suppress = true;
        try {
            e.insert(pos + 1, String.valueOf(close));
        } finally {
            suppress = false;
        }
        amendLast(String.valueOf(close));
        caretLater(pos + 1);
    }

    /** Backspace over an opener that is followed by its own
     *  closer takes the closer with it. */
    private void pairDelete(Editable e, int pos, char deleted) {
        if (!autoClose || lang == PLAIN) return;
        char want = closerFor(deleted);
        if (want == 0 || pos >= e.length()
                || e.charAt(pos) != want) {
            return;
        }
        suppress = true;
        try {
            e.delete(pos, pos + 1);
        } finally {
            suppress = false;
        }
        Edit last = topEdit();
        if (last != null && last.newT.isEmpty() && last.start == pos) {
            last.oldT = last.oldT + want;
        }
        caretLater(pos);
    }

    /** Enter was just typed at nl: the new line starts at the
     *  indent of the one above, one level deeper after an opener,
     *  and Enter between { and } opens a body in the middle. */
    private void autoIndentAt(Editable e, int nl) {
        int ls = lineStartOf(e, nl);
        int i = ls;
        while (i < nl && (e.charAt(i) == ' ' || e.charAt(i) == '\t')) {
            i++;
        }
        String indent = e.subSequence(ls, i).toString();
        int k = nl - 1;
        while (k >= ls && (e.charAt(k) == ' ' || e.charAt(k) == '\t')) {
            k--;
        }
        char last = k >= ls ? e.charAt(k) : 0;
        boolean opens = last == '{' || last == '(' || last == '['
                || (lang.colon && last == ':');
        char nx = nl + 1 < e.length() ? e.charAt(nl + 1) : 0;
        boolean between = (last == '{' && nx == '}')
                || (last == '(' && nx == ')')
                || (last == '[' && nx == ']');
        String u = unit();
        String ins;
        int caret;
        if (between) {
            ins = indent + u + "\n" + indent;
            caret = nl + 1 + indent.length() + u.length();
        } else if (opens) {
            ins = indent + u;
            caret = nl + 1 + ins.length();
        } else {
            ins = indent;
            caret = nl + 1 + ins.length();
        }
        if (ins.isEmpty()) return;
        suppress = true;
        try {
            e.insert(nl + 1, ins);
        } finally {
            suppress = false;
        }
        amendLast(ins);
        caretLater(caret);
    }

    /** A } typed on an indent-only line steps back one level. */
    private void dedentCloser(Editable e, int pos) {
        int ls = lineStartOf(e, pos);
        for (int i = ls; i < pos; i++) {
            char ch = e.charAt(i);
            if (ch != ' ' && ch != '\t') return;
        }
        int have = pos - ls;
        if (have <= 0) return;
        int remove = e.charAt(pos - 1) == '\t' ? 1
                : Math.min(have, tabSize == 0 ? 4 : tabSize);
        String gone = e.subSequence(pos - remove, pos).toString();
        suppress = true;
        try {
            e.delete(pos - remove, pos);
        } finally {
            suppress = false;
        }
        pushEdit(pos - remove, gone, "");
        caretLater(pos - remove + 1);
    }

    // ---- editing tools ----------------------------------------

    private EditText activeField() {
        if (findField != null && findField.hasFocus()) return findField;
        if (replaceField != null && replaceField.hasFocus()) {
            return replaceField;
        }
        return body;
    }

    /** Types text at the caret, over the selection if any. */
    private void typeText(String s) {
        EditText f = activeField();
        Editable e = f.getText();
        int a = Math.max(0, Math.min(f.getSelectionStart(),
                f.getSelectionEnd()));
        int b = Math.max(0, Math.max(f.getSelectionStart(),
                f.getSelectionEnd()));
        e.replace(a, b, s);
        f.setSelection(Math.min(a + s.length(), e.length()));
    }

    /** Replaces a range as one undo step and sets the selection;
     *  triggers no auto-indent or auto-close. */
    private void replaceRange(int start, int end, String text,
            int selA, int selB) {
        Editable e = body.getText();
        suppressSelf = true;
        try {
            e.replace(start, end, text);
        } finally {
            suppressSelf = false;
        }
        int len = e.length();
        body.setSelection(Math.max(0, Math.min(selA, len)),
                Math.max(0, Math.min(selB, len)));
        body.bringPointIntoView(Math.max(0, Math.min(selB, len)));
    }

    /** The whole lines the selection touches: {blockStart,
     *  blockEnd (before the last newline), selStart, selEnd}. A
     *  selection ending at the start of a line leaves that line
     *  out. */
    private int[] selBlock() {
        Editable e = body.getText();
        int a = body.getSelectionStart();
        int b = body.getSelectionEnd();
        if (a > b) {
            int t = a;
            a = b;
            b = t;
        }
        int bs = lineStartOf(e, a);
        int effEnd = (b > a && b > 0 && e.charAt(b - 1) == '\n')
                ? b - 1 : b;
        int be = lineEndOf(e, effEnd);
        return new int[]{bs, be, a, b};
    }

    private String stripIndent(String ln) {
        if (ln.startsWith("\t")) return ln.substring(1);
        int max = tabSize == 0 ? 4 : tabSize;
        int i = 0;
        while (i < ln.length() && i < max && ln.charAt(i) == ' ') i++;
        return ln.substring(i);
    }

    /** Tab / UnTab: at a bare caret Tab types one level; over
     *  lines, every line moves one level. */
    private void indentSel(boolean out) {
        if (activeField() != body) {
            if (!out) typeText(unit());
            return;
        }
        int a = body.getSelectionStart();
        int b = body.getSelectionEnd();
        if (!out && a == b) {
            typeText(unit());
            return;
        }
        int[] blk = selBlock();
        Editable e = body.getText();
        String block = e.subSequence(blk[0], blk[1]).toString();
        String[] lines = block.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) sb.append('\n');
            String ln = lines[i];
            if (out) {
                sb.append(stripIndent(ln));
            } else {
                if (!ln.isEmpty()) sb.append(unit());
                sb.append(ln);
            }
        }
        String nb = sb.toString();
        if (nb.equals(block)) return;
        if (a == b) {
            int caret = Math.max(blk[0], a + (nb.length()
                    - block.length()));
            replaceRange(blk[0], blk[1], nb, caret, caret);
        } else {
            replaceRange(blk[0], blk[1], nb, blk[0],
                    blk[0] + nb.length());
        }
    }

    private static int leadingWs(String s) {
        int i = 0;
        while (i < s.length() && (s.charAt(i) == ' '
                || s.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }

    /** Comment or uncomment the touched lines, in the language's
     *  own comment syntax. If every line is already commented
     *  they are uncommented; otherwise all are commented. */
    private void toggleComment() {
        String pre = lang.lineComment;
        if (!lang.xml && pre == null) {
            witness("no comment syntax for " + lang.name);
            return;
        }
        int[] blk = selBlock();
        Editable e = body.getText();
        String block = e.subSequence(blk[0], blk[1]).toString();
        String[] lines = block.split("\n", -1);
        boolean all = true;
        boolean any = false;
        int minInd = Integer.MAX_VALUE;
        for (String ln : lines) {
            if (ln.trim().isEmpty()) continue;
            any = true;
            int ind = leadingWs(ln);
            minInd = Math.min(minInd, ind);
            String rest = ln.substring(ind);
            boolean c = lang.xml
                    ? (rest.startsWith("<!--")
                            && rest.trim().endsWith("-->")
                            && rest.trim().length() >= 7)
                    : rest.startsWith(pre);
            if (!c) all = false;
        }
        if (!any) return;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) sb.append('\n');
            String ln = lines[i];
            if (ln.trim().isEmpty()) {
                sb.append(ln);
            } else if (all) {
                int ind = leadingWs(ln);
                String rest = ln.substring(ind);
                if (lang.xml) {
                    rest = rest.trim().substring(4);
                    if (rest.startsWith(" ")) rest = rest.substring(1);
                    rest = rest.substring(0, rest.length() - 3);
                    if (rest.endsWith(" ")) {
                        rest = rest.substring(0, rest.length() - 1);
                    }
                } else {
                    rest = rest.substring(pre.length());
                    if (rest.startsWith(" ")) rest = rest.substring(1);
                }
                sb.append(ln, 0, ind).append(rest);
            } else {
                sb.append(ln, 0, minInd);
                if (lang.xml) {
                    sb.append("<!-- ").append(ln.substring(minInd))
                            .append(" -->");
                } else {
                    sb.append(pre).append(' ')
                            .append(ln.substring(minInd));
                }
            }
        }
        String nb = sb.toString();
        int a = body.getSelectionStart();
        int b = body.getSelectionEnd();
        if (a == b) {
            int caret = Math.max(blk[0], Math.min(blk[0] + nb.length(),
                    a + (nb.length() - block.length())));
            replaceRange(blk[0], blk[1], nb, caret, caret);
        } else {
            replaceRange(blk[0], blk[1], nb, blk[0],
                    blk[0] + nb.length());
        }
    }

    private void duplicateLine() {
        Editable e = body.getText();
        int a = Math.min(body.getSelectionStart(),
                body.getSelectionEnd());
        int b = Math.max(body.getSelectionStart(),
                body.getSelectionEnd());
        if (a != b) {
            String s = e.subSequence(a, b).toString();
            replaceRange(b, b, s, b, b + s.length());
        } else {
            int[] blk = selBlock();
            String block = e.subSequence(blk[0], blk[1]).toString();
            int caret = a + block.length() + 1;
            replaceRange(blk[1], blk[1], "\n" + block, caret, caret);
        }
    }

    private void deleteLine() {
        int[] blk = selBlock();
        Editable e = body.getText();
        int s = blk[0];
        int en = blk[1];
        if (en < e.length()) {
            en++;
        } else if (s > 0) {
            s--;
        }
        replaceRange(s, en, "", s, s);
    }

    private void moveLines(int dir) {
        Editable e = body.getText();
        int[] blk = selBlock();
        int bs = blk[0];
        int be = blk[1];
        String block = e.subSequence(bs, be).toString();
        if (dir < 0) {
            if (bs == 0) return;
            int ps = lineStartOf(e, bs - 1);
            String prev = e.subSequence(ps, bs - 1).toString();
            int sh = prev.length() + 1;
            replaceRange(ps, be, block + "\n" + prev,
                    blk[2] - sh, blk[3] - sh);
        } else {
            if (be >= e.length()) return;
            int ne = lineEndOf(e, be + 1);
            String next = e.subSequence(be + 1, ne).toString();
            int sh = next.length() + 1;
            replaceRange(bs, ne, next + "\n" + block,
                    blk[2] + sh, blk[3] + sh);
        }
    }

    private void gotoLinePrompt() {
        final EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_NUMBER);
        in.setHint("line number");
        in.setPadding(dp(20), dp(12), dp(20), dp(12));
        new AlertDialog.Builder(this)
                .setTitle("Go to line")
                .setView(in)
                .setPositiveButton("Go", (d, w) -> {
                    try {
                        goToLine(Integer.parseInt(
                                in.getText().toString().trim()));
                    } catch (NumberFormatException ex) {
                        witness("not a line number");
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void goToLine(int n) {
        String t = body.getText().toString();
        int pos = 0;
        int line = 1;
        while (line < n) {
            int nl = t.indexOf('\n', pos);
            if (nl < 0) break;
            pos = nl + 1;
            line++;
        }
        body.requestFocus();
        land(pos);
        witness("line " + line);
    }

    // ---- hardware keyboard ------------------------------------

    private boolean onBodyKey(View v, int keyCode, KeyEvent ev) {
        if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
        if (ev.isCtrlPressed()) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_S:
                    save();
                    return true;
                case KeyEvent.KEYCODE_O:
                    confirmDiscard("Open another file?",
                            this::openPicker);
                    return true;
                case KeyEvent.KEYCODE_F:
                    openFind();
                    return true;
                case KeyEvent.KEYCODE_G:
                    gotoLinePrompt();
                    return true;
                case KeyEvent.KEYCODE_Z:
                    if (ev.isShiftPressed()) redo();
                    else undo();
                    return true;
                case KeyEvent.KEYCODE_Y:
                    redo();
                    return true;
                case KeyEvent.KEYCODE_D:
                    duplicateLine();
                    return true;
                case KeyEvent.KEYCODE_SLASH:
                    toggleComment();
                    return true;
                default:
                    return false;
            }
        }
        if (keyCode == KeyEvent.KEYCODE_TAB) {
            indentSel(ev.isShiftPressed());
            return true;
        }
        return false;
    }

    // ---- find and replace -------------------------------------

    private void openFind() {
        findBar.setVisibility(View.VISIBLE);
        int a = body.getSelectionStart();
        int b = body.getSelectionEnd();
        if (a >= 0 && b > a && b - a <= 100) {
            String sel = body.getText().subSequence(a, b).toString();
            if (sel.indexOf('\n') < 0) findField.setText(sel);
        }
        findField.setSelection(findField.getText().length());
        showKeyboard(findField);
        findStep(true, true);
    }

    private void closeFind() {
        findBar.setVisibility(View.GONE);
        Editable e = body.getText();
        for (KeepSpan s : findSpans) e.removeSpan(s);
        findSpans.clear();
        if (curSpan != null) {
            e.removeSpan(curSpan);
            curSpan = null;
        }
        body.requestFocus();
        witness("find closed");
    }

    private Pattern buildPattern(boolean say) {
        String q = findField.getText().toString();
        if (q.isEmpty()) return null;
        int flags = findCase ? 0
                : (Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
        try {
            if (findRegex) {
                return Pattern.compile(q, flags | Pattern.MULTILINE);
            }
            return Pattern.compile(Pattern.quote(q), flags);
        } catch (Exception ex) {
            if (say) witness("not a valid pattern");
            return null;
        }
    }

    private ArrayList<int[]> findAll(Pattern p, String text, int cap) {
        ArrayList<int[]> out = new ArrayList<>();
        Matcher m = p.matcher(text);
        while (out.size() < cap && m.find()) {
            if (m.end() > m.start()) {
                out.add(new int[]{m.start(), m.end()});
            }
        }
        return out;
    }

    /** Re-marks every match. Called after each re-color so the
     *  marks stay on top of the syntax tint. */
    private void refreshFindSpans() {
        Editable e = body.getText();
        for (KeepSpan s : findSpans) e.removeSpan(s);
        findSpans.clear();
        if (findBar.getVisibility() != View.VISIBLE) return;
        Pattern p = buildPattern(false);
        if (p == null) return;
        for (int[] m : findAll(p, e.toString(), 2000)) {
            KeepSpan sp = new KeepSpan(cFind);
            e.setSpan(sp, m[0], m[1], FLAGS);
            findSpans.add(sp);
        }
        if (curSpan != null) {
            int s = e.getSpanStart(curSpan);
            if (s >= 0) {
                int en = e.getSpanEnd(curSpan);
                e.removeSpan(curSpan);
                e.setSpan(curSpan, s, en, FLAGS);
            }
        }
    }

    /** Moves to the next or previous match, wrapping around.
     *  inclusive: a match at the caret itself counts (used while
     *  the pattern is being typed). */
    private void findStep(boolean forward, boolean inclusive) {
        Pattern p = buildPattern(true);
        if (p == null) {
            refreshFindSpans();
            return;
        }
        Editable e = body.getText();
        ArrayList<int[]> ms = findAll(p, e.toString(), 20000);
        refreshFindSpans();
        if (ms.isEmpty()) {
            if (curSpan != null) {
                e.removeSpan(curSpan);
                curSpan = null;
            }
            witness("no matches");
            return;
        }
        int a = Math.min(body.getSelectionStart(),
                body.getSelectionEnd());
        int b = Math.max(body.getSelectionStart(),
                body.getSelectionEnd());
        int idx = -1;
        if (forward) {
            int from = inclusive ? a : b;
            for (int i = 0; i < ms.size(); i++) {
                if (ms.get(i)[0] >= from) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) idx = 0;
        } else {
            for (int i = ms.size() - 1; i >= 0; i--) {
                if (ms.get(i)[1] <= a) {
                    idx = i;
                    break;
                }
            }
            if (idx < 0) idx = ms.size() - 1;
        }
        int[] m = ms.get(idx);
        if (curSpan != null) e.removeSpan(curSpan);
        curSpan = new KeepSpan(cFindCur);
        e.setSpan(curSpan, m[0], m[1], FLAGS);
        body.setSelection(m[0], m[1]);
        body.bringPointIntoView(m[1]);
        body.bringPointIntoView(m[0]);
        witness((idx + 1) + " of " + ms.size()
                + (ms.size() >= 20000 ? "+" : "") + " matches");
    }

    private void replaceCurrent() {
        Pattern p = buildPattern(true);
        if (p == null) return;
        Editable e = body.getText();
        int a = Math.min(body.getSelectionStart(),
                body.getSelectionEnd());
        int b = Math.max(body.getSelectionStart(),
                body.getSelectionEnd());
        if (a != b) {
            Matcher m = p.matcher(e.toString());
            m.region(a, b);
            m.useTransparentBounds(true);
            m.useAnchoringBounds(false);
            if (m.matches()) {
                String rep = replaceField.getText().toString();
                String out = rep;
                if (findRegex) {
                    try {
                        StringBuffer sb = new StringBuffer();
                        m.appendReplacement(sb, rep);
                        out = sb.substring(a);
                    } catch (Exception ex) {
                        witness("not a valid replacement");
                        return;
                    }
                }
                replaceRange(a, b, out, a + out.length(),
                        a + out.length());
            }
        }
        findStep(true, false);
    }

    private void replaceAll() {
        Pattern p = buildPattern(true);
        if (p == null) return;
        String text = body.getText().toString();
        String rep = replaceField.getText().toString();
        Matcher m = p.matcher(text);
        StringBuffer sb = new StringBuffer();
        int count = 0;
        try {
            while (m.find()) {
                if (m.end() == m.start()) continue;
                count++;
                m.appendReplacement(sb, findRegex ? rep
                        : Matcher.quoteReplacement(rep));
            }
            m.appendTail(sb);
        } catch (Exception ex) {
            witness("not a valid replacement");
            return;
        }
        if (count == 0) {
            witness("no matches");
            return;
        }
        replaceDiff(sb.toString());
        refreshFindSpans();
        witness(count + " replaced — Undo brings them back");
    }

    /** Swaps in new text by replacing only the stretch that
     *  actually changed, as one undo step. */
    private void replaceDiff(String neu) {
        String old = body.getText().toString();
        if (old.equals(neu)) return;
        int p = 0;
        int max = Math.min(old.length(), neu.length());
        while (p < max && old.charAt(p) == neu.charAt(p)) p++;
        int so = old.length();
        int sn = neu.length();
        while (so > p && sn > p
                && old.charAt(so - 1) == neu.charAt(sn - 1)) {
            so--;
            sn--;
        }
        replaceRange(p, so, neu.substring(p, sn), sn, sn);
    }

    // ---- the More menu ----------------------------------------

    private void showMore() {
        final String[] items = {
                "Comment / uncomment lines",
                "Indent lines",
                "Outdent lines",
                "Duplicate line / selection",
                "Delete line",
                "Move line up",
                "Move line down",
                "Language: " + lang.name,
                "Dark theme: " + (dark ? "on" : "off"),
                "Tab key: " + (tabSize == 0 ? "tab character"
                        : tabSize + " spaces"),
                "Auto-indent: " + (autoIndent ? "on" : "off"),
                "Auto-close brackets: " + (autoClose ? "on" : "off"),
                "Highlight current line: " + (curLineOn ? "on"
                        : "off"),
                "Keyboard shortcuts"
        };
        new AlertDialog.Builder(this)
                .setTitle("More")
                .setItems(items, (d, which) -> moreAction(which))
                .show();
    }

    private void putPref(String key, boolean v) {
        getSharedPreferences("view", MODE_PRIVATE).edit()
                .putBoolean(key, v).apply();
    }

    private void moreAction(int which) {
        switch (which) {
            case 0: toggleComment(); break;
            case 1: indentSel(false); break;
            case 2: indentSel(true); break;
            case 3: duplicateLine(); break;
            case 4: deleteLine(); break;
            case 5: moveLines(-1); break;
            case 6: moveLines(1); break;
            case 7: chooseLanguage(); break;
            case 8:
                setPalette(!dark);
                putPref("dark", dark);
                if (curSpan != null) {
                    body.getText().removeSpan(curSpan);
                    curSpan = null;
                }
                applyTheme();
                highlightNow();
                break;
            case 9:
                tabSize = tabSize == 2 ? 4 : tabSize == 4 ? 8
                        : tabSize == 8 ? 0 : 2;
                getSharedPreferences("view", MODE_PRIVATE).edit()
                        .putInt("tab_size", tabSize).apply();
                witness("Tab key: " + (tabSize == 0
                        ? "tab character" : tabSize + " spaces"));
                break;
            case 10:
                autoIndent = !autoIndent;
                putPref("auto_indent", autoIndent);
                witness("auto-indent " + (autoIndent ? "on" : "off"));
                break;
            case 11:
                autoClose = !autoClose;
                putPref("auto_close", autoClose);
                witness("auto-close brackets "
                        + (autoClose ? "on" : "off"));
                break;
            case 12:
                curLineOn = !curLineOn;
                putPref("cur_line", curLineOn);
                body.invalidate();
                break;
            case 13: showShortcuts(); break;
            default: break;
        }
    }

    private void chooseLanguage() {
        String[] names = new String[ALL_LANGS.length];
        for (int i = 0; i < names.length; i++) {
            names[i] = ALL_LANGS[i].name;
        }
        new AlertDialog.Builder(this)
                .setTitle("Language")
                .setItems(names, (d, which) -> {
                    lang = ALL_LANGS[which];
                    highlightNow();
                    witness("language: " + lang.name);
                })
                .show();
    }

    private void showShortcuts() {
        new AlertDialog.Builder(this)
                .setTitle("Keyboard shortcuts")
                .setMessage("With a hardware keyboard:\n\n"
                        + "Ctrl+S  save\n"
                        + "Ctrl+O  open\n"
                        + "Ctrl+F  find\n"
                        + "Ctrl+G  go to line\n"
                        + "Ctrl+Z  undo\n"
                        + "Ctrl+Y or Ctrl+Shift+Z  redo\n"
                        + "Ctrl+D  duplicate line\n"
                        + "Ctrl+/  comment / uncomment\n"
                        + "Tab, Shift+Tab  indent, outdent")
                .setPositiveButton("OK", null)
                .show();
    }

    // ---- coloring (the face only — never the file) ----------

    /** Colors refresh a beat after typing pauses, so they
     *  never fight the keys. */
    private void scheduleHighlight() {
        hlHandler.removeCallbacks(hlTask);
        hlHandler.postDelayed(hlTask, 600);
    }

    private void highlightNow() {
        Editable e = body.getText();
        if (e == null) return;
        // Clear the previous paint, whatever mode follows. The
        // bracket and find marks are kept (KeepSpan).
        for (ForegroundColorSpan sp : e.getSpans(0, e.length(),
                ForegroundColorSpan.class)) e.removeSpan(sp);
        for (BackgroundColorSpan sp : e.getSpans(0, e.length(),
                BackgroundColorSpan.class)) {
            if (!(sp instanceof KeepSpan)) e.removeSpan(sp);
        }
        for (StyleSpan sp : e.getSpans(0, e.length(),
                StyleSpan.class)) e.removeSpan(sp);
        if (lang != PLAIN && e.length() <= 512 * 1024) {
            String text = e.toString();
            try {
                if (lang.xml) paintXml(e, text);
                else paintCode(e, text);
            } catch (Exception ignored) {
                // Coloring is a courtesy; a failure leaves plain ink.
            }
        }
        refreshFindSpans();
        hlHandler.removeCallbacks(bracketTask);
        hlHandler.post(bracketTask);
    }

    private static final Pattern NUMBER = Pattern.compile(
            "\\b(?:0[xX][0-9a-fA-F_]+|\\d[\\d_]*(?:\\.[\\d_]+)?"
                    + "(?:[eE][+-]?\\d+)?)[lLfFdDuU]*\\b");
    private static final Pattern DELIM =
            Pattern.compile("[(){}\\[\\]]");
    private static final Pattern XML_ATTR =
            Pattern.compile("[A-Za-z_][\\w.:-]*(?==)");
    private static final Pattern XML_TAG =
            Pattern.compile("</?[A-Za-z][\\w.:-]*");
    private static final Pattern XML_ANGLE =
            Pattern.compile("</?|/?>");
    private static final Pattern CALL_PATTERN =
            Pattern.compile("([A-Za-z_$][\\w$]*)\\s*\\(");
    private static final java.util.Set<String> KEYWORDS =
            new java.util.HashSet<>(java.util.Arrays.asList(
                    "if", "for", "while", "catch", "switch",
                    "return", "new", "throw", "synchronized",
                    "instanceof", "assert", "sizeof"));

    /** Comments and strings first, in one pass; their ranges
     *  are returned so nothing inside them takes another color. */
    private ArrayList<int[]> paintProtected(Editable e, String text) {
        ArrayList<int[]> solid = new ArrayList<>();
        Matcher m = lang.prot().matcher(text);
        int[] kinds = lang.kinds;
        while (m.find()) {
            int s = m.start();
            int en = m.end();
            if (en <= s) continue;
            int kind = 1;
            for (int g = 1; g <= m.groupCount(); g++) {
                if (m.start(g) >= 0) {
                    kind = kinds[g - 1];
                    break;
                }
            }
            e.setSpan(new ForegroundColorSpan(
                    kind == 0 ? C_COMMENT : C_STRING), s, en, FLAGS);
            if (kind == 0) {
                e.setSpan(new StyleSpan(Typeface.ITALIC), s, en,
                        FLAGS);
            }
            solid.add(new int[]{s, en});
        }
        return solid;
    }

    /** Then the argument tint, numbers, keywords, function
     *  names, and the delimiters standing in red. */
    private void paintCode(Editable e, String text) {
        ArrayList<int[]> solid = paintProtected(e, text);
        if (lang.calls) paintArguments(e, text, solid);
        paint(e, NUMBER, C_NUMBER, false, solid, text);
        Pattern kw = lang.kw();
        if (kw != null) paint(e, kw, C_KEYWORD, true, solid, text);
        if (lang.calls) paintFunctions(e, text, solid);
        paint(e, DELIM, C_DELIM, true, solid, text);
    }

    /** Markup: comments and strings protected first, then
     *  attributes in blue, tag names in teal, the angle
     *  brackets standing as red delimiters. */
    private void paintXml(Editable e, String text) {
        ArrayList<int[]> solid = paintProtected(e, text);
        paint(e, XML_ATTR, C_FUNCTION, false, solid, text);
        paint(e, XML_TAG, C_KEYWORD, true, solid, text);
        paint(e, XML_ANGLE, C_DELIM, true, solid, text);
        paint(e, DELIM, C_DELIM, true, solid, text);
    }

    /** Function names in blue. Control words are not
     *  functions. */
    private void paintFunctions(Editable e, String text,
            ArrayList<int[]> solid) {
        Matcher m = CALL_PATTERN.matcher(text);
        while (m.find()) {
            if (inside(solid, m.start())) continue;
            String name = m.group(1);
            if (KEYWORDS.contains(name) || lang.isKeyword(name)) {
                continue;
            }
            e.setSpan(new ForegroundColorSpan(C_FUNCTION),
                    m.start(1), m.end(1), FLAGS);
            e.setSpan(new StyleSpan(Typeface.BOLD),
                    m.start(1), m.end(1), FLAGS);
        }
    }

    /** The ground inside a call's parentheses tinted pale, so
     *  the arguments stand as a field of their own while their
     *  tokens keep their colors on top. */
    private void paintArguments(Editable e, String text,
            ArrayList<int[]> solid) {
        Matcher m = CALL_PATTERN.matcher(text);
        while (m.find()) {
            if (inside(solid, m.start())) continue;
            String name = m.group(1);
            if (KEYWORDS.contains(name) || lang.isKeyword(name)) {
                continue;
            }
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
                        open + 1, j, FLAGS);
            }
        }
    }

    private void paint(Editable e, Pattern p, int color,
            boolean bold, ArrayList<int[]> skip, String text) {
        Matcher m = p.matcher(text);
        while (m.find()) {
            if (m.end() <= m.start()) continue;
            if (skip != null && inside(skip, m.start())) continue;
            e.setSpan(new ForegroundColorSpan(color), m.start(),
                    m.end(), FLAGS);
            if (bold) {
                e.setSpan(new StyleSpan(Typeface.BOLD), m.start(),
                        m.end(), FLAGS);
            }
        }
    }

    private boolean inside(ArrayList<int[]> ranges, int pos) {
        return rangeAt(ranges, pos) != null;
    }

    /** The ranges are sorted and never overlap, so a binary
     *  search finds the one holding pos. */
    private int[] rangeAt(ArrayList<int[]> ranges, int pos) {
        int lo = 0;
        int hi = ranges.size() - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int[] r = ranges.get(mid);
            if (pos < r[0]) hi = mid - 1;
            else if (pos >= r[1]) lo = mid + 1;
            else return r;
        }
        return null;
    }

    // ---- bracket matching -------------------------------------

    private static boolean isBracket(char c) {
        return c == '(' || c == ')' || c == '[' || c == ']'
                || c == '{' || c == '}';
    }

    /** Marks the bracket at the caret and its partner, and
     *  refreshes the status line (the caret moved). */
    private void updateBracketMatch() {
        Editable e = body.getText();
        for (KeepSpan s : bracketSpans) e.removeSpan(s);
        bracketSpans.clear();
        updateStatus();
        int a = body.getSelectionStart();
        int b = body.getSelectionEnd();
        int n = e.length();
        if (a < 0 || a != b || n == 0) return;
        int at = -1;
        if (a > 0 && a <= n && isBracket(e.charAt(a - 1))) at = a - 1;
        else if (a < n && isBracket(e.charAt(a))) at = a;
        if (at < 0) return;
        int m = matchBracket(e, at);
        if (m < 0) return;
        markBracket(e, at);
        markBracket(e, m);
    }

    private void markBracket(Editable e, int pos) {
        KeepSpan sp = new KeepSpan(cMatch);
        e.setSpan(sp, pos, pos + 1, FLAGS);
        bracketSpans.add(sp);
    }

    private int matchBracket(Editable e, int pos) {
        char c = e.charAt(pos);
        String open = "([{";
        String close = ")]}";
        int oi = open.indexOf(c);
        int dir;
        char other;
        if (oi >= 0) {
            dir = 1;
            other = close.charAt(oi);
        } else {
            dir = -1;
            other = open.charAt(close.indexOf(c));
        }
        int n = e.length();
        int depth = 0;
        int steps = 0;
        for (int i = pos; i >= 0 && i < n && steps < 200000;
                i += dir, steps++) {
            char ch = e.charAt(i);
            if (ch == c) {
                depth++;
            } else if (ch == other) {
                depth--;
                if (depth == 0) return i;
            }
        }
        return -1;
    }
}
