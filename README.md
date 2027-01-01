# Terminal Keyboard

A PC keyboard for Android: Tab, Ctrl, Alt, Meta, Esc, arrows and function keys, with swipe typing, emoji, voice input
and clipboard history.

I initially used to swap to the old [Hacker's Keyboard](https://github.com/klausw/hackerskeyboard), and needed a
replacement for that. Then this one evolved into my main keyboard. Its layouts are inspired by Hacker's Keyboard, by
Klaus Weidner.

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="19%" alt="Dark theme in a terminal">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="19%" alt="Emoji search">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="19%" alt="Gingerbread theme">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="19%" alt="Classic grey theme">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="19%" alt="Big yellow theme">
</p>

## Features

**Keys**

- Full PC layout in 42 languages and variants, including Dvorak and Neo 2
- Compact layout with bigger letters and an optional row for Esc, Tab, Ctrl, Alt and arrows
- Tap a modifier for the next key, double-tap to lock it, or hold it
- Fn layer with F1–F12, number pad, Home, End, Page Up and Page Down
- Hold a key for its Shift character and accents
- Adjustable height, width and key spacing
- Backup of settings and dictionaries to a file

**Typing**

- Swipe typing, suggestions and auto-correct in English, French, German, Italian, Portuguese, Russian, Spanish,
  Swedish and Turkish
- Personal dictionary for each language
- Emoji search in the language of the keyboard and in English (hold Enter)
- Voice input through another app, such as Google voice typing or FUTO Voice Input
- Logins from your password manager above the keys (Android 11 or later). You can pin its own
  button to the left, or show only that.

**Themes**

- Light, dark and black, with wallpaper colors on Android 12 or later
- Holo, Gingerbread, Stone, classic grey and big yellow

## Updates

The app can't look for updates, since it has no internet permission. [Obtainium](https://github.com/ImranR98/Obtainium)
can do it: add `https://gitlab.com/latentsorceress/terminal-keyboard` there, and it tells you about new releases.

## Using the space bar

- **Hold it** to change the layout: full PC, compact, or compact with a row for Esc, Tab, Ctrl, Alt and arrows. Let go
  for the next one, or slide to the one you want. The settings have a list of which ones to show.
- **Slide on it** right away to move the cursor.

## Privacy

- The app has no internet permission.
- Clipboard history is cleared after 1 minute to 24 hours, except for pinned text.
- Text that a password manager marks as sensitive is hidden, never written to storage, and cleared after 30 to 90 seconds.
- Nothing is included in Android's backups or copied to a new phone. You can save your settings and dictionaries to a file
  yourself.

Voice input is handled by the other app, with its own privacy policy.

## Building

You need JDK 17 or later and the Android SDK (platform 37). The app runs on Android 8.0 or later.

```bash
./gradlew testDebugUnitTest assembleDebug
```

To sign a release, copy `keystore.properties.example` to `keystore.properties`, fill it in and run
`./gradlew assembleRelease`.

## Releasing

1. Update the version in `app/build.gradle.kts` and `.fdroid.yml`.
2. Write the release notes in `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt`.
3. Push a tag such as `v2.3.0`. CI creates the release.

## Data

The scripts in `tools` made the files in `app/src/main/assets`:

| Files | Source |
| --- | --- |
| `layouts` | The characters on the keys in each language, from the original Hacker's Keyboard (`git archive 9202d9d app/src/main/res` in [its repository](https://github.com/klausw/hackerskeyboard)) |
| `words` | The 75,000 most common words of each language, made by `tools/build_word_lists.py` |
| `known` | Rarer words that auto-correct leaves alone, as Bloom filters |
| `emoji.txt` | Unicode `emoji-test.txt` |
| `emoji_names` | Names and search words for emoji from Unicode CLDR 49, made by `tools/convert_emoji_names.py` |

## Support

If you find this useful, you can [buy me a coffee on Ko-fi](https://ko-fi.com/latentsorceress).

## License

Apache License 2.0, like the original. See [LICENSE](LICENSE). Emoji data and names © Unicode, Inc., under the
[Unicode License](https://www.unicode.org/license.txt).

The word lists in `app/src/main/assets/words` and `known` are under
[CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/). They are adapted from
[wordfreq](https://github.com/rspeer/wordfreq) by Robyn Speer, which contains data from Wikipedia, the Leeds Internet
Corpus, ParaCrawl, [OpenSubtitles](http://www.opensubtitles.org/), the freely available
[SUBTLEX](http://crr.ugent.be/programs-data/subtitle-frequencies) lists by Marc Brysbaert et al. and
[Google Books Ngrams](http://books.google.com/ngrams), and from the dictionaries of the Android Open Source Project
(Apache License 2.0). The English lists were checked with the hunspell dictionaries.
