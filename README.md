# TextStyler

Type `||hello||;;` and it becomes **𝐡𝐞𝐥𝐥𝐨**. Nothing happens until you type the trigger (`;;`).

It is a KernelSU module with no APK, no Accessibility service and no network access.

**Status: not yet tested on a phone.** The formatting logic has automated tests. The part that runs inside Gboard has not run on a real device yet.

## What you need

- KernelSU with **ZygiskNext** or **ReZygisk** enabled (LSPosed already needs one of these)
- Gboard, Android 12 or newer, 64-bit phone

## Install

1. Open this repository's **Releases** page and download the file ending in `release.zip`.
2. KernelSU Manager → Modules → Install → pick the ZIP.
3. Reboot.

While testing, use a PIN or pattern lock, not a password, because a password lock screen depends on the keyboard.

## Use

| Type | Get |
|---|---|
| `//hello//` | italic |
| `__hello__` | strikethrough |
| `\|\|hello\|\|` | bold |
| `++hello++` | underline |
| `***hello***` | bold italic |
| `^^hello^^` | superscript |
| `,,hello,,` | subscript |
| `` `hello` `` | monospace |

Then type `;;`. Type `;;` again straight away to undo. Put `\` before a delimiter to keep it as it is.

## Settings

Edit `/data/adb/textstyler/config.ini` with MT Manager. Then tap the module's **Action** button in KernelSU Manager: it checks the file and restarts Gboard. The file itself explains every setting, including your own rules and per-app behaviour.

In WhatsApp the default settings insert WhatsApp's own `*bold*` and `_italic_` markers, which also work with Bangla.

## Limits

- Activation works from the on-screen keyboard only, not a physical keyboard.
- Only text before the cursor is formatted (up to 4000 characters).
- An @mention or custom emoji that comes after the first delimiter may turn into plain text.
- The special letters are Unicode characters, not real formatting. Search and screen readers handle them badly.
- Bangla cannot be made bold or italic this way, so its delimiters stay (except in WhatsApp mode).
- Unicode has no superscript `q` and only a few subscript letters. Such words are left as typed.
- Password fields are never read.
- Apps with unusual text boxes (terminals, games, some web editors) may not work.

## If something goes wrong

In Termux run `su -c 'logcat -s TextStyler'`, then open the keyboard.

- You should see `loading into the keyboard` and `attached to keyboard`.
- Neither line: check that Zygisk is on, and that "Umount modules" is **off** for Gboard in KernelSU's app profile.
- Flash the `debug.zip` instead for more log lines. Logs never contain what you type.

If Gboard keeps crashing, disable the module in KernelSU Manager. If you cannot get that far, use KernelSU safe mode (press Volume Down several times while the phone boots). The module also stops loading by itself after many quick keyboard restarts.

## Uninstall

Remove the module in KernelSU Manager and reboot. Your settings are kept in `/data/adb/textstyler.config.bak`.

## How it works

A soft keyboard sends text straight to the app through Android's `InputConnection`. It never passes through the Linux input system, so a shell script or a native daemon cannot see it. TextStyler therefore runs inside the keyboard's own process:

1. A small Zygisk library stays in Gboard only. In every other app it unloads at once.
2. It loads `classes.dex` from memory. Nothing is installed as an app.
3. When a finger lifts off the keyboard, it checks whether the text now ends with the trigger.
4. If so, it replaces the text through the same `InputConnection` that Gboard uses.

No method hooking is used, so it does not depend on Gboard's internal class names and should not clash with LSPosed.

## For developers

- `bash scripts/test.sh` runs the tests (JDK only).
- `bash scripts/build.sh release` builds the ZIP (needs the Android SDK and NDK).
- Pushing a tag such as `v0.3.0`, or a new number in `VERSION` on `main`, publishes a release.
