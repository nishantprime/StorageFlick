# StorageFlick privacy and storage

StorageFlick works offline. The Android application declares no internet permission. There is no user account, advertising SDK or remote analytics service.

The app keeps metadata such as filenames, sizes, folder paths and media identities in private SQLite storage. It also stores review decisions, source preferences, scan progress and filter settings. Android retains read and write grants for folders the user authorizes in StorageFlick. Older read-only folder listings are paused until reauthorized. Adding an item to the Bin only saves a reference. After separate review, StorageFlick can send selected gallery URIs to Android for permanent deletion with user approval. This bypasses trash. The legacy StorageFlick Review build has no deletion feature and requests only read access.

Demo mode uses local drawings and does not scan storage. Gallery permissions can be limited on supported versions. Optional All Files Access provides broad read and write access under Android. The scanner uses read operations only. A scan runs while the app is in the foreground and can be resumed at a checkpoint.

StorageFlick can also permanently delete individual files found by deep scanning or in explicitly write-authorized folders after two in-app confirmations. This skips trash and can proceed without another Android prompt. Android remembers folder grants until released or revoked. Per-file results are held in memory.

Revoking permission stops access through that grant but does not erase existing private metadata. Use Forget folder to release that grant and remove its listing. Use Clear device listing to remove the deep listing. Clearing app data or uninstalling removes private decisions and settings as well. Android cloud backups and device transfers are disabled for app data.

The optional storage goal records a target size in local filter settings. It uses existing Bin metadata and never selects or deletes files.

All permanent deletion paths require two confirmations inside StorageFlick. Android may also prompt for gallery files. The app has no decision import or export feature.
