<div align="center">

![VoiceMD on an Android phone, typing while someone talks](docs/promo.png)

# VoiceMD

**Private speech to text for Android that turns your voice into Markdown files.**

![Android 9+](https://img.shields.io/badge/Android-9%2B-278A5B?style=flat-square) ![37 MB](https://img.shields.io/badge/size-37_MB-278A5B?style=flat-square) ![100% offline](https://img.shields.io/badge/100%25-offline-278A5B?style=flat-square) ![MIT license](https://img.shields.io/badge/license-MIT-278A5B?style=flat-square)

### [Download the APK](https://github.com/remigius-labs/voice-md/releases/latest)

</div>

Tap the mic and talk. The words appear while you speak, typed by an AI model that runs on your phone. Copy the text, or keep it as a Markdown file in any folder, such as your Obsidian vault.

## Features

**Recording**
- Live text while you talk, with punctuation and paragraphs
- "Um", "uh" and stutters are taken out
- **Works on the lock screen:** lock your phone and keep talking, with Pause and Stop right there

**Notes**
- Plain `.md` files in a folder you pick
- Search, edit, rename, copy and delete
- Talk into an existing note to add to it

**Private by design**
- The app has no internet permission, so your voice stays on your phone
- The audio is turned into text and never saved
- No account, no ads, no tracking

## Install

Needs Android 9 or newer on a 64-bit ARM phone, which covers nearly every recent one.

1. Download the APK from [Releases](https://github.com/remigius-labs/voice-md/releases/latest). The AI model is inside.
2. Open it on your phone and allow the install.
3. Pick a folder for your notes, tap the mic and talk.

VoiceMD understands English.

## How it works

1. A small speech detector waits until someone is talking.
2. [TinyASR](https://github.com/dkaraush/tinyasr), Telegram's speech model, writes down the words as they come in.
3. At each pause it reads the sentence again as a whole and corrects what it misheard.
4. The text is saved to your note every few seconds.

<details>
<summary><b>Build it yourself</b></summary>

```bash
git clone --recurse-submodules https://github.com/remigius-labs/voice-md
cd voice-md
app/build.sh
```

The build runs offline, without Gradle, and writes `build/voice-md.apk`. Two folders are not in the repo:

- `tools/`: JDK, Rust with the `aarch64-linux-android` target, Android SDK (platform 35, build tools 35) and NDK r28c. The paths are at the top of `app/build.sh`.
- `keys/`: your signing key and password, made on the first build. Keep them, because updates only install over an app signed with the same key.

</details>

<details>
<summary><b>Transcribe a file on a computer</b></summary>

```bash
node transcribe.mjs recording.m4a
```

Needs Node and ffmpeg.

</details>

## Bugs and ideas

Tap **Report a bug** in the app's settings to fill in the details for you, or [open an issue](https://github.com/remigius-labs/voice-md/issues/new).

## Credits

Built by [@remidotgg](https://x.com/Remidotgg). Speech recognition by Telegram's [TinyASR](https://github.com/dkaraush/tinyasr) (Apache 2.0). Inspired by [Whisper+](https://github.com/woheller69/whisperIMEplus) by woheller69.

## License

[MIT](LICENSE) for the app. The speech models keep their own licenses, which are in [licenses](licenses).
