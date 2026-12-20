<p align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" width="88" alt="StorageFlick icon">
</p>

<h1 align="center">StorageFlick</h1>

<p align="center">Go through your photos and videos one at a time and decide what to keep.</p>

<p align="center">
  <a href="https://github.com/nishantprime/StorageFlick/releases/download/v0.13.0/StorageFlick-0.13.0.apk"><img src="docs/download.svg" width="236" alt="Download Android APK"></a>
  <br>
  <sub>Android 11 or newer · v0.13.0 · 19.9 MB</sub>
  <br>
  <a href="https://github.com/nishantprime/StorageFlick/releases/tag/v0.13.0">Release notes</a> · <a href="https://github.com/nishantprime/StorageFlick/releases/download/v0.13.0/StorageFlick-0.13.0.apk.sha256">SHA-256 checksum</a>
</p>

<p align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="30%" alt="Practice deck with Bin, Keep and Later controls">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="30%" alt="Getting started with the three swipe gestures">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="30%" alt="Storage access options for the gallery, selected folders and deep scan">
</p>

Choose a color in **Menu → App color**. Cobalt is the default. The launcher icon stays blue.

## How it works

Open the APK on your phone to install it. You can practice with sample cards before giving the app access to your files.

| Swipe | Action |
| --- | --- |
| ← Left | Add the file to the Bin for review. |
| ↑ Up | Keep the file and hide it from future reviews. |
| → Right | Skip the file for 48 hours. |

Pinch a photo or a playing video to zoom in up to **5×**. Drag to look around, then lift your fingers to see the full frame again. This works in the deck and in Bin previews.

You can also use the buttons below each photo or video. To focus on a specific folder or start with the largest files, open **Filters**.

**Swiping never deletes a file.** Open the Bin to review your choices. You can return files to the deck or select them for permanent deletion. Deletion takes two confirmations in the app, skips trash and cannot be undone.

## Privacy

StorageFlick works offline and has no internet permission. It stores file details and your choices on your device. You can use your gallery, allow read and write access to specific folders, or enable **All Files Access** for an optional deep scan.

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
