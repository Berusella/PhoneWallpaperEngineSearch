# Glossary

Domain terms as the code uses them. Short on purpose; the code comments have the details.

**Item**: one Steam Workshop entry for Wallpaper Engine (app 431960), named by its numeric id (the "pubfile" id in JavaSteam).

**Item details**: what Steam says about an item before the download (result, title, app, size), from PublishedFile.GetDetails. `ItemInfo` in the app.

**Job**: one queued download of one item, kept in `jobs.json` (`Job`, `QueueFile`). The download queue runs one job at a time.

**Job state**: where a job stands: `queued`, `running`, `done`, `failed`, `cancelled`, `needs_login`, `not_found`, `no_access` (`JobState`). A finished job also has an error code (`stall`, `timeout`, `download`, ...) and a message for the screen.

**Outcome**: the job state, error code and message one run of a job ends with (`Outcome`); `DownloadQueue` turns failure kinds and its own checks into outcomes.

**Waiting**: a job put back at the front of the queue because there is no network or Steam can't be reached; the attempt is not counted.

**Needs sign-in**: the job state `needs_login`: no saved login, or Steam rejected it. The queue pauses until the next sign-in. Decided by the app's Steam connection, never by the downloader.

**Download result**: how `WorkshopDownloader.download` ended: `Done(files, bytes)` or a failure kind.

**Failure kind**: the closed set of ways a download fails, decided in steam-core (`DownloadFailures`, the only code that reads JavaSteam's wording): `Stalled` (no progress for the stall time), `NoAccess` (Steam refuses this account the item or its depot), `NotFound` (Steam has no downloadable content for it), `Cancelled` (the caller's cancel check), `Failed` (anything else, with a detail line). Every kind carries a one-line `detail` for the log.

**Completeness check**: after DepotDownloader reports success, sizes (and checksums when needed) are checked against the manifest (`DownloadCompleteness`); a folder that fails it is a `Failed` download.

**Bookkeeping**: DepotDownloader's own state in `<item folder>/.DepotDownloader/` (installed manifests). Unreadable or untrusted bookkeeping is moved aside so the next run checks every file (`DownloadBookkeeping`).

**Item folder**: `<download folder>/<id>/`, where one item's files land, next to its marker and bookkeeping (`ItemFolder`, opened by id; the folder need not exist yet). It owns every rule about the folder: path safety, the marker, the main file, the type, when it counts as complete, delete. Its *content* (the item's files) is every regular file in it except what sits under a top-level name starting with a dot, which belongs to the folder (marker, bookkeeping, temp files); symlinks are not followed or counted. That one rule is `ItemContent` in steam-core, used by the downloader, the media scan and the main-file guess. The Downloaded list shows only numeric folders with a job record or a sign of a download (marker, `.DepotDownloader`, `.DepotDownloader.old` or project.json).

**Marker**: `<item folder>/.we-browser.json`, shared with the we-browser tool: `incomplete` while a download runs or after it failed, `complete` (with title, main file, type, size) after a verified download (written by `ItemFolder.begin` and `ItemFolder.finish`). Byte-compatible with we-browser's `json.dump(indent=1)`. A folder counts as complete with a `complete` marker whose main file is there, or, without marker or job record, when project.json's main file is there ("found on disk").

**Main file**: the file that is the wallpaper (`video` in the marker): the video for a Video item (project.json `file`), `scene.pkg` for a Scene. When neither is there, the largest top-level content file that is not project.json or `preview.*` is the guess.

**Conversion**: turning a downloaded Scene into an `.mpkg` the phone app can import (`mpkg-core`, `SceneConversions`); records live in `converted.json` in the app's files folder.

**Slot**: a download runner with its own Steam login id. The app uses one slot (one download at a time).

**Background work**: the three kinds of work that must go on with the screen off or the app in the background: an interactive (password) sign-in, downloads, conversions (`BackgroundWork`, which sees them through `Workers`). It owns every keep-alive rule: the foreground status, gap bridging, wake locks, when the service starts and stops, what the notification's Cancel stops, Android's time limit, and the hand-off of a finished Scene download to the converter.

**Foreground status**: what the notification shows, or null when nothing needs to stay alive (`ForegroundStatus`): downloads first, then a sign-in that waits for the user, then conversions. Its kind (downloads, sign-in, conversion) is what the notification's Cancel stops, and nothing else.

**Gap bridging**: a null foreground status shorter than 3 seconds is not passed on, so the service survives the moment between two pieces of work (a download and its automatic conversion, a sign-in and the queue resuming); Android 12+ would refuse to start it again from the background.

**Keep-alive**: the port through which background work reaches Android (`KeepAlive`): start the foreground service, show a status, stop it, hold a partial wake lock. Adapters: `AndroidKeepAlive` with `SteamService` (the `dataSync` foreground service) on the phone, a fake in JVM tests.

**Time limit**: Android 15+ allows a `dataSync` foreground service 6 hours a day and calls `onTimeout` when they are used up; the service must stop within seconds. Running downloads go back to the front of the queue and resume when the app is opened; a sign-in and conversions are cancelled. Never happens on Android 11–14.

**Hand-off**: a download that ended `done` in a folder whose project.json says `scene` is queued for conversion (automatic, at the quality chosen in Settings) when "Convert scenes after download" is on.
