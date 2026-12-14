# TextEditor

Custom made text editor lightweight, easy to use designed for coders with low footprint, no internet required, no ads.

A plain-text editor for Android, built for coding on the phone itself. What you type is what the file gets — byte for byte. The colors live on the screen only; the file stays plain text, always.

## Screenshots

![TextEditor window](Text%20Editor%20Window.jpg)
![TextEditor window 2](Text%20Editor%20Window%202.jpg)
![SYM grid — every special character visible at once](docs/texteditor-sym-grid.jpg)

## Features

* **Plain text, byte for byte** — Save writes exactly what is on the screen as UTF-8. Nothing added, nothing trimmed, no formatting ever written into the file
* **Live syntax colors** — Java, Kotlin, C/C++/C#, JavaScript/TypeScript, JSON, Python, Go, Rust, Shell, SQL, XML/HTML, CSS and config/YAML (picked by file name or `#!` line; changeable in More). Painted on the face only, refreshing as you type
* **Auto-indent** — Enter keeps the indent of the line above, goes one level deeper after `{ ( [` (and `:` in Python/YAML), and Enter between `{` and `}` opens the body in the middle; a typed `}` steps back one level
* **Auto-close brackets and quotes** — `( [ { " '` close themselves, typing the closer steps over it, backspace on an empty pair removes both
* **Undo / Redo** — typing a word is one step; auto-indent and auto-close belong to the key that caused them
* **Find and replace** — live match marks, next/previous with wrap-around, case switch, regular expressions (with `$1` groups), Replace and Replace All (one Undo brings them back)
* **Complete symbol deck** — a phone keyboard hides the characters a programmer needs, so the editor carries them itself. **SYM** (first in the action row, thumb-first) opens a grid with **every ASCII punctuation mark and every operator pair visible at once** — `{ } ( ) [ ] ; : " ' \` < > = / \\ | & ! ? ~ ^ _ - + * # $ % @ , .` plus `-> => != == >= <= && || ++ -- += -= *= /= %= << >> // /* */ /** :: ... ?: ${ #! \\n \\t` — one tap inserts at the caret, no scrolling, no keyboard layers. Two scroll rows ride above the keyboard for quick reaches while typing: actions (SYM, Tab, UnTab, Undo, Redo, Find, Go to, More) and operators. None of the buttons ever steals focus, so the keyboard stays up
* **Line tools (More)** — comment/uncomment (per language), indent/outdent, duplicate, delete, move line up/down, go to line
* **Bracket matching and current-line band** — the partner of the bracket at the caret lights up; the line you are on is tinted
* **Line:column status** — `Ln 12, Col 5` beside the totals
* **Dark theme**, Tab size (2 / 4 / 8 / tab character), and switches for auto-indent, auto-close and the line band — all remembered
* **Draft recovery** — if Android ends the app while you are away in Termux, your unsaved text is offered back on the next start (the file itself is only ever written by Save)
* **Hardware keyboard** — Ctrl+S / O / F / G / Z / Y / D / `/`, Tab and Shift+Tab
* **Line-number gutter** — counts lines as you edit and follows the scroll, in step with the text at every zoom level
* **Navigation rail** — ▲ ▼ PgUp PgDn Home End along the right edge of the code face, with keyboard-true movement; the rail never steals focus, so the keyboard stays up
* **Zoom** — A+ / A− steps the text from 8sp to 24sp; body and gutter grow together, and the level is remembered across restarts
* **Open with** — appears in the system chooser for text and code files (scripts, JSON, XML, and more). PDF is excluded by design — this is a text editor
* **No permissions** — files come and go through the system file picker; the app asks for nothing
* **No internet, no ads** — fully offline, small footprint
* **Honest status line** — lines, characters, and zoom level, always visible
* **Crash witness** — if anything fails, the app says so in a toast and the log instead of vanishing

## How to Use

1. **New** starts a blank file; **Open** picks an existing one through the system picker; or open any text file from another app and choose **TextEditor** in the "Open with" chooser.
2. Type. The gutter counts, the colors paint, and the status line keeps count of lines and characters.
3. Tap **SYM** for the full symbol grid — every special character and operator pair, visible at once. Tap SYM again to fold it away.
4. Use the **rail** to move: arrows one line at a time, PgUp/PgDn a screenful, Home/End to the edges of the current line.
5. **A+ / A−** at the foot of the rail sets the text size to your eyes; it stays set next time you open the app.
6. **Save** writes the file back exactly as shown; **Save As** writes it under a new name or place. If you try to leave with unsaved changes, the app asks first.

Files up to 2 MB open; larger files are refused with a message rather than loaded halfway.

Opening or starting a new file while there are unsaved edits asks first.

## Download

Signed releases are published on the [Releases page](../../releases) — install the newest `texteditor-vX.Y.Z.apk` over the old one; same signing key, higher version code, your drafts and settings stay.

## Requirements

* Android 10 (API 29) or higher
* No permissions, no account, no network

## Building from Source

No Gradle. The project builds the direct way — `aapt2`, `javac`, `d8`, `zipalign`, `apksigner` — driven by one script:

* JDK 17
* Android SDK platform 34 and build-tools 34.0.0

```bash
./build.sh
```

The same road runs on GitHub Actions (`.github/workflows/build.yml`): every push builds the APK as an artifact, and a `v*` tag publishes a Release.

## Project Structure

```
TextEditor/
├── AndroidManifest.xml
├── build.sh
├── docs/
│   └── texteditor-sym-grid.jpg  # the SYM grid, device-proven
├── res/
│   └── drawable/
│       └── ic_launcher.xml
└── src/com/bainamigo/texteditor/
    ├── App.java            # application shell, crash witness
    └── MainActivity.java   # the whole editor: face, gutter, rail, colors, save law
```

## Built With

* **Java** — Android framework only
* **Zero third-party dependencies** — nothing between the text and the file

## Contributing

Contributions are welcome — this project is given away for study and modification.

1. Fork the repository
2. Create a feature branch
   ```bash
   git checkout -b feature/my-change
   ```
3. Commit your changes
4. Push the branch and open a Pull Request

Please keep the save law intact: display formatting belongs on the face, never in the file's bytes.

## Version History

* **1.6.1** — SYM button moved to the front of the action row, thumb-first
* **1.6.0** — Complete symbol deck: every ASCII punctuation mark in row 1, operator pairs and comment marks in row 2, one tap each
* **1.5** — Programmer's editor: auto-indent, auto-close, undo/redo, find & replace, symbol bar, comment toggle and line tools, bracket matching, 14 languages, dark theme, Ln/Col status, draft recovery, hardware-keyboard shortcuts; survives rotation
* **1.4** — Zoom: A+ / A−, 8–24sp, gutter in step, level remembered
* **1.3** — Navigation rail: ▲ ▼ PgUp PgDn Home End
* **1.2** — XML/HTML color mode
* **1.1** — Live syntax colors; "Open with" widened to code file types
* **1.0** — Initial release: plain-text editing, gutter, system picker in and out

## License

This project is licensed under the **GNU General Public License v2.0** — see the [LICENSE](LICENSE) file for details.

## Author

Developed by **Bain Amigo**

## Support

Open an issue in this repository for bugs, questions, or suggestions.
