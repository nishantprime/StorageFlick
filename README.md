<p align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" width="88" alt="StorageFlick icon">
</p>

<h1 align="center">StorageFlick</h1>

<p align="center">Review photos, videos, documents and audio on Android. Swipe to decide what to keep.</p>

<p align="center">
  <a href="https://github.com/nishantprime/StorageFlick/releases/download/v0.17.8/StorageFlick-0.17.8.apk"><img src="docs/download.svg" width="236" alt="Download Android APK"></a>
  <br>
  <sub>Android 11 or newer · v0.17.8 · 20 MB</sub>
  <br>
  <a href="https://github.com/nishantprime/StorageFlick/releases/tag/v0.17.8">Release notes</a> · <a href="https://github.com/nishantprime/StorageFlick/releases/download/v0.17.8/StorageFlick-0.17.8.apk.sha256">SHA-256 checksum</a>
</p>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="30%" alt="Practice deck with Bin, Keep and Later controls">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="30%" alt="Getting started with the three swipe gestures">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="30%" alt="Storage access options for the gallery, selected folders and deep scan">
</p>

## What's new in v0.17.8

- Follow deletion progress and see when StorageFlick is checking the results.
- Use **Check folders** in the Bin to check unavailable entries. Clearing missing entries removes only their Bin references.
- The Delete button has a dedicated space below the review list. If deletion is blocked, the list explains why.
- Reviewing a batch requires fewer file checks, and StorageFlick saves the results together.

## Updating StorageFlick

Open **Menu → GitHub repository** to see the source or **Menu → Latest release** for the APK and update notes. Your installed version appears above both links.

**Updating from v0.13.0?** Install the APK over your existing copy to keep your choices. For the new file types, open **Storage access**, choose **Selected folders** or **Deep scan**, and run a fresh scan. Then pick a file type in **Filter & sort**. Gallery mode stays focused on photos and videos.

| File type | What you can do |
| --- | --- |
| PDF | Preview the first page, pinch to zoom or open the full document in a viewer. |
| TXT, CSV, MD | Read a short preview or open the file in another app. |
| MP3, WAV, FLAC, M4A | Play, pause, seek and change speed. |
| Archives | Open ZIP, RAR, 7Z and supported tar or compressed files in a compatible app. |
| APK | Review the installer file without launching it. |

## How it works

Open the APK on your phone to install it. You can practice with sample cards before giving the app access to your files.

| Swipe | Action |
| --- | --- |
| ← Left | Add the file to the Bin for review. |
| ↑ Up | Keep the file and hide it from future reviews. |
| → Right | Skip the file for 48 hours. |

Pinch a photo or a playing video to zoom in up to **5×**. Drag to look around, then lift your fingers to see the full frame again. This works in the deck and in Bin previews.

You can also use the buttons below each card. Open **Filter & sort** to focus on one folder or start with the largest files.

**Menu → View saved** and **Menu → View Later** let you check past choices without resetting them. Tap the info icon for exact file size and available timestamps.

**Swiping never deletes a file.** Open the Bin to review your choices. You can return files to the deck or select them for permanent deletion. Deletion takes two confirmations in the app, skips trash and cannot be undone.

## Privacy

StorageFlick works offline and has no internet permission. It stores file details and your choices on your device. You can use your gallery, allow read and write access to specific folders, or enable **All Files Access** for an optional deep scan.

GitHub links open in your browser or GitHub app when you tap them. StorageFlick never checks for updates in the background.

[Privacy and storage details](PRIVACY.md)

<details>
<summary>Build from source</summary>

Use JDK 17, Android SDK Platform 36 and Build Tools 35.0.0. Set `ANDROID_HOME` or specify the SDK path in `local.properties`.

```sh
./gradlew :app:assembleDeepDebug :app:testDeepDebugUnitTest :app:lintDeepDebug
./gradlew :app:assembleDeepRelease
```

On Windows, run `gradlew.bat` instead of `./gradlew`. The release APK in `app/build/outputs/apk/deep/release/` is unsigned until you sign it. Debug builds install separately and keep their own settings and review history.

</details>

## License

[GNU GPL v3.0 only](LICENSE) · [Gradle wrapper license](LICENSE-Gradle.txt)
