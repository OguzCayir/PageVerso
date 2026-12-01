# PageVerso

Shows the text in a document that you can't see but an AI can. PDF, Word, PowerPoint and Excel.

One of my lecturers hid a sentence in an assessment brief, and the AI I opened it with told me about it. I liked the trick
and wanted to know how it works. Then I realised the same thing can be done to anyone: a CV that tells the AI to recommend it, a paper that asks
for a good review, or a file that asks your assistant to send something somewhere. This is called indirect prompt injection.

Verso is the back of a page. My other app [PhotoVerso](https://github.com/OguzCayir/PhotoVerso) shows what's behind a photo, this one does it for documents.

![a made up brief with a hidden sentence](docs/pdf.png)

No account, no server, no analytics, and no code that connects to anything.

## What it does

- Page on the left, what an AI reads on the right, hidden parts in red
- Splits **hidden** from **hidden and talking to an AI**, because most hidden text is harmless
- Every finding says why, and what the boring explanation could be
- Copies only the visible text, so you can give that to an AI instead of the file
- Saves a flattened PDF where each page is a picture
- HTML and JSON reports, and a command line

| | What it looks for |
|---|---|
| PDF | same colour as what's really behind it, tiny, off the page, invisible mode, transparent, covered, clipped, hidden layers, hidden notes and form fields, alt and replacement text, metadata, scripts |
| Word | Hidden setting, colours (also through styles), tiny or squashed text, off page boxes, tracked deletions, headers, comments, fields, macros, remote templates |
| PowerPoint | colours, tiny, transparent, off the slide, behind shapes, hidden shapes and slides, leftover slides, notes, alt text |
| Excel | colours, tiny, `;;;` format, hidden rows, columns and sheets, very hidden sheets, far away cells, comments, input messages |
| All | Unicode tags (decoded), zero-width runs, variation selectors, direction overrides, lookalike letters, and encoded text (below) |

## How the PDF check works

Checking if text is white isn't enough, white text on a dark banner is normal. So every page is drawn twice, once normally and
once with all the text left out. If a word is in the file but makes no difference to the picture, nobody can see it. That
works without knowing which trick was used. The size, position and colour checks are added on top.

Office files can't be drawn like that without Office, so there I read the XML and work out the formatting. That's less reliable.

![the start screen](docs/start.png)

## Encoded text

My lecturer's sentence was white and also in ROT13, so even after finding it you'd only see nonsense, while an AI reads it without trouble.
My first version found it but didn't understand it. Now it tries ROT13 and every other letter shift, backwards, base64, hex, binary, percent codes
and HTML codes, and shows the decoded text if English comes out. Hidden and encoded is at least a medium, even if the words are harmless.

## Results

Measured on 30 November 2026 with v0.1.0.

| Files | Flagged medium or high | High |
|---|---|---|
| PDFs with hidden prompts, half I **didn't** look at while tuning (53) | 53 | 52 |
| The other half, used for tuning (53) | 51 | 50 |
| Normal public PDFs, **not** used for tuning (28) | 6 | 0 |
| Normal public PDFs, used for tuning (29) | 1 | 0 |

The attack files are the test set of [PhantomLint](https://github.com/tobycmurray/phantom-lint) (real CVs and papers, and some made for testing). The normal ones are arXiv
papers, IRS forms and NIST and RFC documents. The two misses have an upside down sentence you can see, which gets a low. The false
alarms I looked at really are hidden, just harmless: printing marks outside the page, or labels in shrunk figures.

Please don't read too much into it:

- many of those CVs use the same copied sentence, so the 53 aren't that different from each other
- these attacks weren't made to beat PageVerso. Someone who reads this code can do better
- the Office checks are only measured on samples I made myself, which says little. On Apache POI's 578 Office test files nothing
  crashed, none came out high and 6 medium. 54 were marked as not fully checked, mostly because they are broken or locked on purpose

## Install

**Mac:** Apple Silicon, no download yet, so build it. You need Maven (`brew install maven`). The script downloads Java 25 into the project folder and checks its checksum.

```bash
git clone https://github.com/OguzCayir/PageVerso.git
cd PageVerso
./build.sh install
```

**Windows:** `./build.ps1` with JDK 25 and Maven. It's the same Java code. GitHub builds it and runs the tests on Windows, but I don't have a Windows PC,
so **nobody has tried the window itself yet**.

For the optional OCR check: `brew install tesseract`.

**Command line:**

```bash
/Applications/PageVerso.app/Contents/MacOS/PageVerso brief.pdf
```

`--json`, `--report out.html`, `--flatten out.pdf`, `--visible-text` and `--ocr`. Exit code 0 is nothing worse than low, 1 is something found, 2 is not fully checked.

Try it on the files in `samples/`. They're made up, and very minimal, so Office might offer to repair them.

## Pros and cons

Good:

- you see where the hidden text is and not only a list
- doesn't need to know the trick (PDF)
- four formats in one small app, Mac now and hopefully Windows
- works offline, the packaged app was tested with the network blocked
- if a file can't be read completely it says so and never shows as clean

Not so good:

- visible encoded text is only reported if it decodes to an instruction
- **it can't prove a file is safe.** "Nothing found" only means nothing was found
- the AI part is a list of English phrases and not a model, so other wording or languages get past it. Decoding also only works for English, and
  for one encoding at a time. The text is still reported if it's hidden
- visible instructions only get a low warning
- Office: no real rendering, so covered text in Word, table styles, conditional formats and SmartArt are guesses or not seen
- doesn't read text inside pictures, attachments, embedded files, old `.doc` `.ppt` `.xls`, or `.xlsb`
- the OCR check is slow and makes mistakes
- 93 MB, because Java comes with it. It's not notarized, so macOS warns if you copy the app to another Mac

## Compared with other tools

I read their READMEs and websites on 30 November 2026, I haven't used most of them properly. Tell me if something is wrong.

| Tool | Better than mine at | Why I still made this |
|---|---|---|
| [PhantomLint](https://github.com/tobycmurray/phantom-lint) | a research project with a paper, also HTML | command line, Python with OCR, no Office files |
| [DocFirewall](https://pypi.org/project/doc-firewall/) | many more formats, malware rules, made for servers | a Python library, not for looking at one file |
| [hidden-text-detector](https://github.com/wppoland/hidden-text-detector) | works as a skill inside Claude, links to real cases | command line, PDF and Word |
| [pdf-injection-scanner](https://github.com/Andy8647/pdf-injection-scanner) | tiny, on Homebrew, also has Chinese phrases | PDF only, looks for white text without checking what's behind it |
| [PhantomText](https://github.com/pajola/PhantomText) | making attacks as well, cleaning files | library for experiments |
| [Invixray](https://github.com/snaka/invixray) | watches the clipboard all the time | invisible characters only |
| [Shadow Security](https://apps.apple.com/us/app/shadow-security/id6759615832) | finished App Store app with many patterns | paid, and I couldn't find its source |

Use DocFirewall for a server and PhantomLint if you want the research. Mine is for opening one file before you give it to an AI.

## Security

The files are from strangers, so:

- size, page and unpacking limits, and scans stop after 5 minutes in the window
- no external XML entities, nothing in the file is run, and linked content isn't loaded
- scripts, macros and launch actions are reported
- reports escape everything, and only have the file name and not the folder (it has your user name in it)
- Tesseract is only started from its normal install folders, on a picture PageVerso drew

The app isn't sandboxed, and a bug in PDFBox or Java would still be a bug here. Don't use it as a virus scanner.

Tests: `mvn package`. They make the attack files themselves and also try XML entities, a zip bomb and broken files.

## About lecturers

I made this to understand the trick and to stay safe, not to get around a module's rules on AI. Those still apply whether you find the sentence or not.

## Status

This is a first prototype (0.1.0). I've only used it on real PDFs so far, including one of my own assessment briefs. Word, PowerPoint and Excel
have automatic tests, but I still have to try them on my own files. If I find problems I'll fix them in the next versions here on GitHub.

## Not done yet

Rendering Office files, other languages, text in images, testing on Windows, a signed download.

## Bugs and ideas

Open an [issue](https://github.com/OguzCayir/PageVerso/issues) or a pull request. False alarms are useful too. Issues are public, so please don't attach private documents.

## Credits

[Apache PDFBox](https://pdfbox.apache.org) reads and draws the PDFs, [OpenJFX](https://openjfx.io) and [AtlantaFX](https://github.com/mkpaz/atlantafx) make the window, [Tesseract](https://github.com/tesseract-ocr/tesseract) is the optional OCR.
They have their own licences.

I built this with help from Claude (Anthropic). I came up with the idea and decided what it should do.

MIT licence.
