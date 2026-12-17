# StorageFlick

Review photos, videos and GIFs on Android 11 or newer. Start with the largest files, skip uncertain ones for 48 hours and review the Bin before anything is deleted.

**No account, ads, analytics or internet permission.** The app stores filenames, paths, sizes and review decisions locally. You control which sources it can read. Deep scanning is optional and requires broad storage access. See [privacy and storage](PRIVACY.md).

## Set a storage goal

Need room for a recording? In **Filters → Storage goal**, choose 500 MB, 1 GB, 2 GB or 5 GB. StorageFlick starts with the largest files. Swipe left to queue candidates and tap the progress bar to inspect them when you reach your target.

Progress includes all available Bin items in the current source, even those queued before setting the goal or hidden by a filter. Returning an item to the deck lowers the total. The bar measures file sizes. Actual space recovered can differ. Reaching a target never selects or deletes anything.

## Review Bin

Swiping only saves decisions. Tap a Bin thumbnail for a full preview or to return that file to the deck. Use checkboxes to select files. Preview selection shows the count, total bytes, names and folders. Permanent deletion bypasses trash. Cancel before approval to keep the selection. Undo cannot recover deleted files.

Review up to 2,000 files per batch. Keep gallery and direct files in separate batches. Both use two in-app confirmations. The final screen requires a separate acknowledgment and a tap on Delete permanently. Treat that tap as irreversible, even if Android shows no further prompt.

- Gallery items use Android's deletion request after both in-app confirmations. StorageFlick clears Bin records after approval and a full gallery check for missing rows.
- Deep scan files require All Files Access. Selected folder files require an explicit write grant and a provider that supports deletion. Both use two confirmations inside Swipe. The last screen requires a permanent deletion acknowledgment. No further Android prompt is expected. StorageFlick checks individual file metadata and identity again, then reports outcomes per file. A file changed by another app between the last check and removal may still be affected.

There are no automatic retries. Leaving during direct deletion can interrupt the batch after some files are gone. Limited access, process loss or interrupted checks may leave unavailable references. Check the files and rescan before trying again.

## Using the app

Practice with illustrated cards or go straight to access selection. Swipe left to queue a file in the Bin, right to skip that item for 48 hours or up to hide it until Keep is reset. Later survives restarts and uses a separate deadline for each item. The menu shows the next deadline and lets you bring all Later items back early. Buttons provide the same choices. Undo remembers the last 100 actions in the session. Changing filters or sources can clear that history.

- **Gallery** uses Android's accessible photos and videos. Limited access uses live MediaStore queries.
- **Selected folders** requests read and write access when you tap Add folder. Older read-only entries stay paused until you use Reconnect folder and choose the same folder. Forget folder releases its grants. Refresh a folder using Scan or resume. Some providers or individual files can still prevent deletion.
- **Deep scan** is optional. All Files Access gives Android apps broad read and write capabilities. Scanning is read-only. Start the scan explicitly. It can include hidden media and .nomedia folders. It skips symbolic links, Android/data and Android/obb. With full gallery access, it combines the gallery and additional sources by file location. Without full gallery access, use a fresh device scan to populate the file listing.
- **Try demo** uses six illustrations without media access. Choices are temporary.

Changing modes does not revoke Android permissions. Use Android settings to revoke them. See [privacy details](PRIVACY.md).

Open Menu → Storage access to change sources, manage folder grants, refresh the gallery or start a deep scan. Add a folder once to include its subfolders. Use Filters → Folders on the deck to narrow the active source to specific folders. The menu storage total covers the active source before filters. Files in distinct locations may contain identical data.

## Build

Use JDK 17, Android SDK Platform 36, Build Tools 35.0.0 and the Gradle 8.13 wrapper. Configure JAVA_HOME and ANDROID_HOME or an Android SDK path in local.properties. On Windows use gradlew.bat in place of ./gradlew. The initial build needs dependency downloads. Once dependencies are cached, add --offline.

```sh
./gradlew :app:assembleDeepDebug :app:testDeepDebugUnitTest :app:lintDeepDebug
./gradlew :app:assembleDeepRelease
```

The public release uses `io.github.nishantprime.storageflick`. Find the unsigned release APK under `app/build/outputs/apk/deep/release`. Sign it before distribution. The debug build uses a separate application ID and stores its own decisions. The optional review flavor is read-only.

## Release status

Early public source release for Android 11 and later. The repository contains source code and build instructions. It does not distribute a production APK. Use disposable sample files to test deletion on a new device. Report issues without including private media or personal file paths.

## License

StorageFlick is licensed under the [GNU General Public License version 3 only](LICENSE) (SPDX identifier `GPL-3.0-only`). The Gradle wrapper and its scripts retain their [Apache License 2.0](LICENSE-Gradle.txt) terms. Third-party dependencies retain their respective licenses.
