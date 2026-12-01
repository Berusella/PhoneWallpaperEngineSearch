# PhoneWallpaperEngineSearch

WE Search is an Android app that browses the Steam Workshop for Wallpaper Engine (Steam app 431960) and downloads items onto the phone, without a PC, so the Wallpaper Engine Android app can import them. The Steam side runs on [JavaSteam](https://github.com/Longi94/JavaSteam) 1.8.0. There are two prototypes so far:

- Prototype 1 is a command-line program for Termux. It showed that JavaSteam can sign in with Steam Guard, save a refresh token, sign in again from the token, and download a Workshop item on the phone.
- The Android app browses the Workshop without an account (Browse tab: search, one sort menu, the Mobile and Portrait toggles, a filter sheet with every Workshop tag and a maximum file size, removable filter chips, presets, and a 3-column grid, 2-column grid or list with infinite scroll), signs in with Steam Guard, keeps the token in the Android Keystore, shows each item on a full detail screen (swipeable previews, the facts that decide a download, warnings for Web and Application items and for videos above 1080p, the description from BBCode (links that leave Steam ask before they open and show the real address), tag buttons that filter Browse), keeps favorites (hearts on every tile, a Favorites tab, export and import in the web app's file format), and downloads through a queue (Downloads tab: Queue and Downloaded) into `Download/WE-Workshop/<id>/`, the folder the Termux web app uses. The queue survives the app being closed or killed, pauses when Steam needs a sign-in and resumes after it, and waits while the phone is offline; the Downloaded list shows every item folder there, also the ones the web app downloaded. Settings has the account, the download folder, the image cache, "Animate previews", what Wallpaper Engine on Android can play, and the log. Without a connection the app shows the last results it saved and says so in one line. Since 0.9 the app also converts downloaded Scene wallpapers into `.mpkg` packages, the only Scene format the official Android app imports (see [Scenes on the phone](#scenes-on-the-phone-mpkg)).

`steam-core` searches the Workshop over the Steam connection, without a Web API key or an account (see below); the app's Browse tab and the CLI's `query`, `item` and `names` commands use it.

## Layout

- `steam-core/` is the Steam layer both front ends share: `SteamSession` (connect, credential sign-in, token sign-in, item details), `WorkshopDownloader`, `ZstdCheck` and `CryptoCheck`. The catalogue part ports we-browser's `steam_api.py` and `tags.py`: `WorkshopQuery` (sorts, trend days, the three tag match modes, excluded tags, search text), `WorkshopTags`, `WorkshopItem` and `Page` with a mapper from Steam's protobuf item details, `RecordLine`, and `CmCatalog`, which sends the queries as unified messages on a logged-on session. It's plain JVM Kotlin compiled to Java 17 bytecode.
- `mpkg-core/` is the Scene to `.mpkg` converter: package reader and writer, TEX parser and writer, an LZ4 block compressor and decompressor, the shader patch rules, the DXT decoder, the scene.json edits (texture reduction and option values), the heavy-scene heuristic, the size formula, Auto quality, output file names and the space and memory check. Plain JVM Kotlin without dependencies; images are decoded behind a small `ImageDecoder` interface (BitmapFactory in the app, ImageIO in the CLI and the tests).
- `cli/` is the Termux front end: argument handling, token file, Steam Guard prompts, `convert`, and the fat jar `we-spike.jar`.
- `app/` is the Android app (package `io.github.berusella.wesearch`, Android 11 or later). `AppGraph` holds the process-wide objects. `steam/SteamConnection` owns the one Steam connection: anonymous logon when there's no saved login, token logon when there is, reconnects with backoff, and the Steam Guard sign-in; `steam/CatalogRepository` and `ResultsPager` page through Workshop results with a 5-minute memory cache and a 150-item results cache on disk (`data/JsonStore`). `logic/` ports the filter functions of we-browser's `core.js` and `filters.js` (`FilterState`, `QuickToggles`, the sort menu, `Presets`, `ActiveChips`, the filter sheet's groups and "Find a tag" in `FilterSheetModel`, the sheet's draft in `FilterDraft`, `dedupeItems`, `trimForCache`), the detail screen's texts and checks (`DetailText`: notes, Steam link, tag to `Group:Tag`, Details table), the BBCode parser (`BbCode`: a node tree, http and https links only, nesting capped) and favorites (`Favorites`: snapshots, merge, export in the web app's JSON). `data/FavoritesStore` keeps `favorites.json`. Downloads: `logic/DownloadJobs` is the queue's state machine ported from we-browser's `downloads.py` (states queued, running, done, failed, cancelled, needs_login, not_found, no_access; restart recovery; the needs-login pause; the timeout rule), `download/DownloadQueue` the dispatcher with `jobs.json` (through `DownloadEnv`, which `SteamDownloadEnv` implements on the Steam connection, so JVM tests run it on fakes), `download/Library` the folder scanner (`inspect_item_dir`, `phone_status`, `resolve_item_dir`, delete) with `download/Markers` for `.we-browser.json`, `download/LibraryScanner` the Downloaded list and the Downloaded marks, and `download/DownloadButton` the detail screen's view (`QueueButtons`). `data/BrowseStores` keeps the committed filter in `filters.json`, presets in `presets.json` (the web app's array shape, so the two are interchangeable) and the layout and the Web/Application switch in `settings.json`; all three are read tolerantly (unknown tags dropped, an old or bare shape accepted, a broken file moved aside). `work/BackgroundWork` decides what keeps the process alive (the notification, the foreground service, wake locks, Cancel, the time limit, the download-to-conversion hand-off) and reaches Android through `service/AndroidKeepAlive` and `SteamService`, the foreground service; `TokenStore` encrypts the saved token, and `ui/` has the Compose screens (`browse`, `detail`, `favorites`, `settings`) on the design tokens in `ui/theme` (`WeColors`, `WeType`, `WeShapes`, `WeSpacing`, from we-browser's `DESIGN.md`) and the pieces in `ui/components`. Thumbnails load with Coil 3 through Steam's image resizer (360 px, first frame only) with a disk cache of 100, 250 (default) or 500 MB; the detail screen asks for 960 or 1280 px (the resizer keeps a GIF's frames) and animates a preview when it is tapped, or by itself with "Animate previews" (coil-gif's decoder on that one request). Stage 6 added `logic/DownloadFolder` (the download folder rules), `logic/Reachability` (network plus Steam link reduced to one offline state), `logic/Banners` (which app-wide banner shows), `logic/ImageKind` (what a preview file really is, from its bytes), `data/SettingsRepo` (the one copy of `settings.json`), `ui/signin` and the rebuilt `ui/settings`.

## How it's built

The phone doesn't have enough RAM for Gradle, so GitHub Actions builds everything (`.github/workflows/build.yml`) in four jobs:

- `cli-jar` runs the `steam-core` and `mpkg-core` unit tests, builds `we-spike.jar`, smoke-tests it and uploads it as `we-spike-jar`.
- `apk` runs the app's unit tests and builds the release APK. On the owner's pushes and manual runs on `main`, it signs the APK with the release key from the repository's Actions secrets and uploads it as `we-search-apk`. Other branches build an unsigned APK and upload nothing. The version code is the workflow run number, so each APK installs as an update over the last one.
- `screenshots` renders the component gallery and the screens (Browse in each state and layout, with filter chips, the size limit's chip, count line and Load more states, the sort and layout menus, the filter sheet in its main states (File size too) with the preset dialogs, the detail screen for Scene, 4K Video and Web items with its loading, error and "no longer available" states and every download-box state, the Favorites tab empty, as a grid and a list and with the Undo toast, the Downloads tab (queue in every state with the paused banner and the nav badge, empty, the Downloaded list, the delete confirmation, All files access missing), Settings signed out and in, and the Scene converter: Downloaded rows not converted, converting, converted and failed, the quality sheet, the Settings section and the detail screen's Done box for a Scene) with Roborazzi on Robolectric (on the JVM, no emulator) at 360 and 411 dp wide and at 1.3x text size, from invented data and flat-colour images, and uploads the PNGs as `screenshots`. To look at them: `gh run download <run-id> -n screenshots -D <folder>`.
- `emulator-smoke` builds the minified `qa` build type (the release R8 rules, debug-signed, with x86_64 added) and runs every instrumented test against it. It starts an Android 11 emulator, launches the app, runs the zstd and crypto self-tests and a Keystore round trip, signs in to Steam anonymously from inside the app process and runs an anonymous Workshop search. `BrowseSmokeTest` waits for the Browse grid to show tiles from a live anonymous query, saves a real screenshot (`emu-browse.png` in the `emulator-smoke-reports` artifact), opens the first tile and waits for its description from Steam (`emu-detail.png`, `emu-detail-description.png`), favorites it, goes back and checks the Favorites tab shows it (`emu-favorites.png`), opens the filter sheet, includes Anime, applies it and waits for a different total, switches to the list layout and saves `emu-browse-list.png`, and checks that the anonymous session is still the same after 75 seconds idle. Without a network path to Steam it's skipped with the line `BROWSE SMOKE: NO NETWORK PATH TO STEAM`. `DownloadsSmokeTest` (no network needed) adds an item by its Steam link in the Downloads tab and checks that, without a saved login, the job goes to needs_login before any Steam session is asked and the queue shows the paused banner (`emu-downloads-queue.png`); it then points the download folder at the app's own storage (CI has no All files access), checks that the Downloaded list shows a fake item folder made there (`emu-downloads-library.png`), and deletes it through the confirmation. `PreviewAnimationSmokeTest` opens item 3428956359 (a Scene whose preview is a 50-frame GIF), waits until the app has read the cached file and called it animated, taps the picture and compares two screenshots of it 700 ms apart (they must differ), then taps again and checks it stands still (`emu-gif-1.png`, `emu-gif-2.png`). `OfflineSmokeTest` switches Wi-Fi and mobile data off with `svc`, checks that the offline banner shows and the tiles stay (also after Retry), switches them back on and checks that the app recovers by itself (`emu-offline.png`, `emu-online-again.png`). `SizeFilterSmokeTest` types 10 into Maximum size (MB) in the sheet on live anonymous data and checks that tiles appear and that every item and every size a tile prints is at most 10 MB (`emu-size-filter.png`); without a network path to Steam it's skipped like `BrowseSmokeTest`. `MinifiedSmokeTest` covers code R8 could break that nothing else reaches without an account: it begins a QR auth session nobody scans and polls it for 20 seconds (the Authentication service the password sign-in uses), runs DepotDownloader on an anonymous logon until it fails for lack of a licence (it must fail with a plain reason, not a missing class or method), and round-trips the app's JSON files. `ConvertSmokeTest` makes a small Scene in the app's own storage (a PNG written byte by byte with half-transparent and transparent pixels, a shader, an mp3), converts it through the Downloads tab and the quality sheet with Android's own decoder, parses the package back and checks every pixel (straight alpha, R, G, B, A order, rows top down), converts it at Half and compares with the area filter, checks a DXT1 and a DXT5 texture encoded in the test from a known pattern (with transparency: decoded within DXT's quantisation and equal to mpkg-core's decoder), an option value from project.json written into scene.json and the revision-2 shader rules on a synthetic shader, checks that Open in Wallpaper Engine falls back to the Import File hint, that a stale `.part` file is removed and that Cancel leaves nothing behind, and logs the time and memory for a 3072 × 1536 texture (`emu-convert-sheet.png`, `emu-convert-downloads.png`). `BrowseSmokeTest` and `PreviewAnimationSmokeTest` run once more when, and only when, they fail with Compose's "performMeasureAndLayout called during measure layout" inside Espresso's idle wait (`MeasureRaceRetry`): a race seen twice in about a hundred runs, never twice in a row. The job has no access to the secrets, and a failure there doesn't stop the APK upload.

The release APK carries native code for arm64-v8a only, and CI fails the build if another ABI shows up; debug and qa builds also carry x86_64 for the emulator. The version name is `0.11.<run number>` (0.10 before the fixes from the first review, 0.9 before converter revision 2, 0.8 before the Scene converter, 0.7 before Settings, offline handling and R8, 0.6 before the download queue, 0.5 before the detail screen and favorites, 0.4 before the filter sheet, 0.3 before the Browse tab), so it matches the version code.

The workflow only runs on pushes and manual runs, never on pull requests, and pins every action to a commit SHA. The Gradle wrapper jar matches the checksum Gradle publishes for 8.14.3.

## Install the app

1. Download the newest APK in Termux:

   ```sh
   cd ~/PhoneWallpaperEngineSearch
   rm -rf ~/storage/downloads/WE-Search-apk
   gh run download -n we-search-apk -D ~/storage/downloads/WE-Search-apk
   ```

2. In a file manager, open `Download/WE-Search-apk/app-release.apk` and tap Install. The first time, Android asks you to allow installs from the file manager; turn on Allow from this source and go back. Play Protect may warn about an unknown developer; tap More details, then Install anyway.

3. Open WE Search. The Browse tab loads popular Scene and Video wallpapers without an account. Filters opens the filter sheet: tap a tag once to include it, again to exclude it, a third time to clear it, then Apply. File size, near the top of the sheet, is one field, Maximum size (MB): type 5, 20 or 0.5 to hide wallpapers larger than that (MB as the tiles count them, 1,000,000 bytes), or leave it empty for no limit (a point or comma is a decimal point; "1,000" or "1.000" is refused with a note, type 1000); items whose size Steam doesn't report stay. Steam can't filter by size, so the app skips the larger items as pages arrive: under a limit it asks Steam for pages of 100 and reads up to six of them to fill a screen; if fewer pass, it shows what it found and offers Load more. The count above the grid then says "4.8k match the other filters · 12 larger items hidden", because Steam's total still includes the larger ones. Each included or excluded tag and the size limit ("≤ 5 MB") then show as a chip in the bar (tap it to remove it), and the Filters button counts the tags that differ from the defaults, plus one for a size limit. Presets at the bottom of the sheet save the current filters, file size, sort and search under a name (up to 50; the Save dialog says when the limit is reached). The button left of Filters switches between the 3-column grid, the 2-column grid and the list. Filters, presets, the layout and the last results are kept when the app closes. Signing in is needed only to download: tap Downloads, then the gear for Settings. Under Download folder, tap Allow all files access and turn on "Allow access to manage all files". The app writes to `Download/WE-Workshop/` by default, the same folder Termux uses, and needs this to replace or delete files that it didn't create itself. Another folder in shared storage can be typed there; it is checked (it must be in `/storage/emulated/0`, outside `Android/`, creatable and writable) before it is saved, and changing it never moves or deletes files already downloaded.

4. Under Account, tap Sign in, enter your Steam account name and password and tap Sign in. If your account uses the Steam mobile app, the app says "Approve the sign-in in the Steam app". Switch to the Steam app, approve, and come back; a notification shows that WE Search is still waiting, and there's no hurry. To type a Steam Guard code instead, select the checkbox before you sign in, or tap Use a code instead while it waits (the same sign-in continues). If Steam doesn't accept a code, wait for the next one in the Steam app and enter it; there's no need to start again.

5. Open a wallpaper and tap Download, or paste a Workshop ID or link under Add in the Downloads tab. Downloads run one at a time in the order they were queued; the notification shows "Downloading 2 of 5" with the title and percentage, Cancel all and Open. Cancel on a notification cancels only what that notification shows (the downloads, the sign-in or the conversion). The files go to `Download/WE-Workshop/<id>/`. A folder that already exists, for example from the web app's DepotDownloader, is fine: existing files are checked and only missing or changed parts are downloaded. Cancel keeps the files, so Retry resumes. The Downloaded section lists every item folder that has a sign of a download (the marker, DepotDownloader's `.DepotDownloader/` bookkeeping or project.json; also the web app's, marked "Found on disk" when it has no marker) with the path to import and Copy; Delete removes the whole folder after a confirmation.

Next time you open the app, it signs in with the saved token and browses on that session. Sign out deletes the token and its Keystore key, and the app goes back to browsing anonymously; with downloads in the queue it asks first, because they pause until the next sign-in. The saved login is deleted only when Steam clearly rejects it (expired, revoked, wrong password and similar) or the file is damaged; for other answers it's kept, and after five failed logons in a row the app asks you to sign in again (Retry on the account screen tries the saved login once more). If Steam rejects the saved token, every tab shows "Your Steam sign-in expired." with Sign in again; after the sign-in the queue continues by itself.

Without a network the tabs show "Offline. Showing saved results." with Retry. Browse keeps the last results it saved, a detail screen shows what the list knew and says the description needs a connection, and downloads wait: a job that hasn't started stays queued, and one that is running when the network goes away goes back to the front of the queue with its files kept. Everything continues by itself when the network returns.

If something goes wrong, the last error appears in plain words above the log. Tap Copy log and paste the text where you need it. The log shows every step (connection, Steam Guard step, sign-in result, license count, item details, depot and manifest, progress, result) and stack traces for errors. It never contains the password, Steam Guard codes or tokens, and the account name shows as `<account>` wherever it appears as a whole word. If the app crashed last time, the log starts with that crash.

## Scenes on the phone (.mpkg)

The official Wallpaper Engine app for Android imports Video wallpapers as they are, but not a Workshop Scene (`scene.pkg`): it imports only `.mpkg` packages, which Wallpaper Engine normally makes on a PC, and only for wallpapers whose authors allowed mobile use. WE Search converts a downloaded Scene on the phone. This is for your own use.

How to use it:

- By default a Scene is converted right after its download (Settings, Scenes on the phone, "Convert scenes after download"). In the Downloads tab, Downloaded section, a Scene row shows "Converting · texture 3 of 6" with a bar and Cancel, then "Converted · Half · 10 MB" with the file's path, the notes and Open in Wallpaper Engine; the ⋮ menu next to it has Convert again, Delete converted file, Open details and Delete download. A Scene that isn't converted yet has Convert for phone. A file made by an older version of the converter (0.9) shows "Converted with an older version" with Convert again as the main action; nothing is converted again by itself. The detail screen shows the same once the item is downloaded.
- Convert for phone and Convert again open a sheet with the size: Auto, Original, Half or Quarter, each with the size the biggest picture gets. Auto picks the smallest of Original, Half and Quarter that keeps the biggest picture at least as large as the screen (2280 pixels on the long side on the Cat S62 Pro), so a 3840 × 2160 scene stays at Original there. The setting chooses what is pre-selected and what the automatic conversion uses.
- The file goes to `Download/WE-Mpkg/<id> - <title>.mpkg` (the title made safe for a file name). The download folder `WE-Workshop/<id>/` is only read, never changed. In Wallpaper Engine, tap Import File and choose the file there. Open in Wallpaper Engine hands the file to the app directly if the app accepts it that way (not confirmed); otherwise it shows that hint.
- One conversion runs at a time. It continues when you leave the screen; the notification shows it, and Cancel there stops it. The package is written to a hidden `.part` file and renamed only when it is complete, so a killed app never leaves a broken `.mpkg`; leftovers are removed at the next start. Converting again replaces the old file only after the new one is complete. Before anything is written the app checks free space and memory for the biggest picture and says plainly when either is short. Quality and notes are kept in `converted.json` in the app's own storage; the files themselves are recognised by name, also after a reinstall.

What a conversion does (a port of an experimental converter whose results for four Scenes were imported on the phone and show correctly, one of them too slowly; converter revision 2, kept with each converted file):

- Container version `PKGM0020`, entries sorted by path without regard to case. `project.json` and the preview picture go inside the package.
- Textures that embed a PNG or JPEG are decoded to raw RGBA with straight alpha and stored LZ4-compressed when that is smaller. DXT1, DXT3 and DXT5 (BC1 to BC3) textures are decoded to the same raw RGBA (the phone's graphics chip, an Adreno 512 here, can't read DXT): only the first mip, cut to the picture's size, a row of blocks at a time so a 3750 × 3750 picture needs its 57 MB once, not twice. Half and Quarter divide the size and round up to a multiple of 4 (3840 × 587 at Half is 1920 × 296), with an area filter that weighs colour by alpha; the texture header keeps the original size and scene.json gets `"texturereduction"`. Only colour textures directly under `materials/` are resized, DXT ones included, and they count for Auto.
- Shaders get fixes for the phone's GLSL ES, as named rules in this order: an integer literal in a float place gets `.0` (`step(0, x)` becomes `step(0.0, x)`; array indices, loop counters, `#define` lines and integer contexts are left alone); the `common_blur.h` include no longer declares `g_Texture0` twice; the reserved word `sample` becomes `_sample`; the stock light-rays shader's integer sample count becomes a float; `0.0f` loses its `f`; `x.rgb = mix(x, y, m)` with a vec4 `x` becomes `mix(x.rgb, y, m)`; a user `fract()` that only repeats the built-in is removed; `gl_Position` in a fragment shader becomes `gl_FragCoord`; `tanh()` becomes a helper that works in GLSL ES 1.00. The last four were derived from specific Workshop shaders and are deliberately narrow. The log names the rules that fired per shader; the notes say "Adjusted 5 shaders for the phone's graphics."
- The wallpaper's option values (project.json, `general.properties`) are written into the scene.json places that use them (`{"user": ..., "value": ...}`), because Wallpaper Engine on the phone showed the values stored in scene.json instead (a tint that should be cyan stayed red). Only the value changes; colours get scene.json's 5-decimal form.
- A cheap check (a heuristic, not a measurement) looks for an effect on a full-screen layer whose shader loops 32 times or more per pixel with texture reads or many function calls, as ray-marching effects do. The notes then say "This scene does heavy work for every pixel and may run slowly on this phone." The converter can't make such an effect faster.
- Sound files are removed, since Wallpaper Engine on Android is silent.

Limits, said in the result's notes when they apply:

- GIF (frame table) and video textures are copied as they are and never resized; whether they move on the phone is not tested. Textures in another compressed format (or DXT data of the wrong size) are copied as they are, with a note.
- Heavy effects may run slowly or choppily (see the heuristic above). Not known yet for converted scenes: whether scripts (clocks), particles and the options screen work on the phone.
- A shader file over 256 KB, or with a line over 2048 characters, is copied without the shader fixes, with a note. Damaged or crafted packages (overlapping entries, unsafe entry names, impossible sizes, a damaged embedded image) stop the conversion with one plain message. If the wallpaper's option values can't be written into scene.json, the conversion continues with its default values and says so.
- A texture in a format this converter doesn't know stops the conversion with its name; nothing is written.
- JPEG textures: Android's decoder can differ from the desktop's by a few levels per channel, so a converted JPEG texture is not byte-identical to what the desktop tool makes. PNG textures decode to the same values.
- Not tested on a real phone by an automated test: importing into Wallpaper Engine, Open in Wallpaper Engine, animated textures, and the automatic conversion after a real signed-in download. DXT decoding and the option values were checked by hand on the phone with two scenes.

The CLI has the same converter (`convert`, below), with ImageIO as the decoder. For the scenes tested on the phone it produces byte-identical files to the device-proven ones; for one of them only after `--no-bake`, because that test file was made before the option values were written into scene.json (two values differ in the last digits).

## Run the CLI on the phone

You need Termux with `openjdk-21` (`pkg install openjdk-21`) and the GitHub CLI signed in.

1. Download the newest jar:

   ```sh
   cd ~/PhoneWallpaperEngineSearch
   rm -rf build-artifacts
   gh run download -n we-spike-jar -D build-artifacts
   ```

2. Sign in to Steam. Run this yourself in a Termux session, because it reads your password from the terminal:

   ```sh
   java -Xmx256m -jar build-artifacts/we-spike.jar login
   ```

   Enter your username and password; the password doesn't appear as you type. If your account uses the Steam mobile app, the program prints `Open the Steam app on your phone and APPROVE this sign-in` and waits. Approve the sign-in in the app. To type a Steam Guard code instead, run `login --code`. When the sign-in works you see `logged in as <name>, token saved`.

3. Check that the saved token works without a password:

   ```sh
   java -Xmx256m -jar build-artifacts/we-spike.jar whoami
   ```

   It prints the account name, SteamID, and number of licenses.

4. Download a Workshop item:

   ```sh
   java -Xmx256m -jar build-artifacts/we-spike.jar download 2717470446 ~/storage/downloads/WE-Workshop-test/2717470446
   ```

   Progress lines appear as files finish. The last line is `RESULT: OK <bytes> bytes, <n> files` on success or `RESULT: FAILED <reason>` otherwise.

5. Search the Workshop without an account:

   ```sh
   java -Xmx256m -jar build-artifacts/we-spike.jar query --anonymous --sort popular --days 7 --tag Type:Scene --tag Type:Video
   java -Xmx256m -jar build-artifacts/we-spike.jar query --anonymous --tag "Age Rating:Mature" --n 0
   java -Xmx256m -jar build-artifacts/we-spike.jar item --anonymous 2717470446
   ```

   `query` prints the total, the next cursor (pass it back with `--cursor`) and one record line per item. `--n 0` asks only for the total, `--pages N` follows the cursor, and `--fields` counts which item fields Steam filled.

6. Convert a downloaded Scene into a `.mpkg` (no account, no network; the folder is only read):

   ```sh
   java -Xmx448m -Djava.awt.headless=true -jar build-artifacts/we-spike.jar convert ~/storage/downloads/WE-Workshop/<id> ~/storage/downloads/WE-Mpkg/<id>.mpkg --quality auto
   ```

   `--reduction 1|2|4` sets the size directly, `--quality auto|original|half|quarter` picks like the app (`--screen PX` sets the screen's long edge for Auto, default 2280), `--no-lz4` stores textures uncompressed, `--no-shader-patch` copies shaders unchanged, `--no-bake` leaves scene.json's option values as they are, `--keep-audio` keeps sound files, `--work DIR` puts the temporary files there (only its own files are removed). It prints what changed, the notes, and a `DONE` line with the time and peak heap; exit code 0 ok, 1 failed (one `failed:` line with the reason), 2 bad arguments.

Run `--help` for all options. `anon` signs in anonymously and needs no account, so it's a quick network test. `auth-probe [SECONDS]` tests the Steam Guard wait without an account (see below).

## Searching the Workshop without an API key

Verdict from the Stage 1 spike (30 November 2026, Termux, `we-spike.jar`, about 60 anonymous runs at one request per second): the app can browse without a Web API key and without an account. `PublishedFile.QueryFiles` and `PublishedFile.GetDetails` work as unified messages on an anonymous CM logon. Author names don't: Steam refuses `Player.GetPlayerLinkDetails` on an anonymous logon with AccessDenied, and persona-state requests through `SteamFriends` got no answer within 10 seconds. A signed-in comparison wasn't run, because it needs the owner's account.

The app therefore browses anonymously and signs in only to download. Until a signed-in name lookup is tested, tiles show no author name; the next fallback for names is a lookup on the signed-in session.

What the spike measured, compared with the Web API figures in we-browser's `docs/steam-api-notes.md` (taken a day earlier, on 29 November):

- Totals match within a day's growth: everything 3,296,106 (Web API 3,295,437), Scene 1,733,393 (1,733,144), Anime 859,384 (859,180), Mature 380,272 (380,106), Questionable 193,309 (193,198). Mature and Questionable items come back anonymously, with titles and previews.
- Tag groups behave as in the notes, and the arithmetic holds exactly: (Anime) and (Scene) gives 458,193; one group (Anime or Scene) gives 2,134,584 = 859,384 + 1,733,393 − 458,193; (Anime or Nature) and Video gives 387,830 = 378,612 + 9,218. Excluded tags drop items that have any of them: excluding Anime and Scene leaves 1,161,522 = 3,296,106 − 2,134,584.
- Search text matches the notes: `three` 95,423, `three body` 6,153, `"three body"` (quoted) 66. Relevance order with `cyberpunk` returns Cyberpunk titles first.
- Every sort and every `days` value gives its own order; days 1, 7 and 30 differ, 90 to 365 share their top items with 30, and "all time" (query type 0) equals Top.
- The fields Steam fills depend on the return flags exactly as on the Web API: no flag gives only IDs, `return_vote_data` adds only votes, `return_tags` or `return_short_description` gives the full details, and `return_children` is needed for a preset's base wallpaper. `language` doesn't need to be set. The app keeps build_query's flags (tags, votes, short description, previews).
- Cursor paging: 30 pages of 100 items in a row had no duplicates; at the end Steam returns no items and echoes the cursor, as on the Web API. `numperpage` 100 works over the CM connection (about 50 to 80 KB per page).
- Response times: median 0.7 to 1 second per page for 30, 50 or 100 items, and 0.4 to 0.5 seconds for `GetDetails` with one to four IDs (hidden IDs come back with result 8 or 9).
- No throttling at one request per second: 30 consecutive pages on one connection all answered, slowest 1.4 seconds.
- Connecting is the weak spot: 2 of about 60 connects to a CM server timed out after 30 seconds, and an anonymous logon took 3.5 to 5.7 seconds from Termux (0.9 seconds on the CI emulator). The connection manager in Stage 2 needs to retry the connect.

The emulator smoke test (`anonymousQueryFiles`) runs the same search inside the app on every push.

## Where the CLI keeps the token

`login` writes `~/.local/share/we-spike/login.properties` (directory mode 0700, file mode 0600) with the account name and refresh token. Set `WE_SPIKE_HOME` to use another directory. The program never prints the token or the password, and never accepts the password as an argument or environment variable. If Steam rejects the token, `whoami` and `download` say so, keep the file, and exit with code 3; run `login` again to replace it.

`whoami` and `download` exit at once with code 2, without contacting Steam, when there's no saved token.

## Sign-in and privacy

The password goes only to Steam, over the Steam connection; the app does not store your password; the sign-in form forgets it as soon as you tap Sign in, and the connection's copy is wiped when the attempt ends. Cancel works at every step; after Steam has accepted the sign-in, Cancel also deletes the login it just saved. Steam returns a refresh token, which the app keeps encrypted with a key in the Android Keystore (below), so the next start needs no password. Sign out deletes the token and the key. The log never contains the password, Steam Guard codes or tokens, and shows the account name as `<account>` wherever it appears as a whole word. There is no analytics or other network traffic besides Steam and Steam's image servers.

## Permissions

- Internet and network state: Steam, preview images, and noticing when the phone goes offline or comes back.
- All files access (`MANAGE_EXTERNAL_STORAGE`): writes the download folder with plain file paths, including files Termux or an earlier install created. Only asked for from the Downloads tab or Settings.
- Foreground service (data sync), notifications and a partial wake lock: keep a running download or a waiting Steam Guard sign-in alive in the background, with one notification. The wake lock is held only while a job runs and is renewed for each job.
- Package visibility for the Steam app, for "Open the Steam app" during sign-in, and for the Wallpaper Engine app, for Open in Wallpaper Engine. A `FileProvider` hands out read-only links to files in `Download/WE-Mpkg` only.

## Known limits

- Wallpaper Engine on Android plays Video wallpapers as they are and Scene wallpapers after conversion (built in, see above), silently; Web and Application wallpapers don't play there, and video above 1920×1088 may stutter or show glitches. The app downloads them anyway, after a warning.
- One download at a time (see below).
- Author names need a signed-in session; anonymous browsing shows none.
- The image cache size applies the next time the app starts.
- The signed-in paths (password sign-in, token logon, a real depot download) are not run by any automated test, minified or not: they need an account, and no test or agent signs in. They are tested by hand on the phone.

## How the app stores the token

`TokenStore` creates an AES-256-GCM key inside the Android Keystore, encrypts the account name and refresh token with it, and writes the result to the app's `no_backup` folder. The manifest turns off backups (`allowBackup="false"` and data extraction rules that exclude everything). It uses the Keystore directly because every API in `androidx.security:security-crypto` (EncryptedSharedPreferences) has been deprecated since version 1.1.0.

## Android notes

JavaSteam asks for its ciphers from a security provider named "BC". Android ships its own cut-down provider under that name, and JavaSteam's attempt to add the full BouncyCastle silently fails because the name is taken. At startup, `CryptoSetup` removes the platform "BC" and adds BouncyCastle 1.83 at the end of the provider list, so code that doesn't name a provider still uses Android's own. `CryptoCheck` then tests every cipher that sign-in and downloads use.

The app takes zstd-jni from its Android AAR, which packages `libzstd-jni` for each ABI under `lib/`. The plain zstd-jni jar must stay off the app's classpath.

Browsing, downloads and the password sign-in use `SteamConnection`, which lives as long as the process. It keeps one connection: anonymous without a saved login, signed in with one. A connect that doesn't answer within 15 seconds is tried on another server (the CM server list is shared between connections, and the silent server is marked bad), three servers per round; after that it retries after 1, 3, 10, 30 and 60 seconds while the app is on screen or a download runs, and at once when Android reports the network back. When Steam drops the connection, a new one is built before the next request; if it drops within 30 seconds of logging on, the next connect waits 1, 3, 10, 30, then 60 seconds. With a saved login that isn't in use (after a passing failure), reconnects and Retry try the token logon again with that backoff. After a signed-in logon the log shows `Persona name self-test: OK n/m` or why Steam refused author names on that session. While the download queue has work or a sign-in waits for the user, `SteamService` (a `dataSync` foreground service) keeps the process in the foreground with one notification; a partial wake lock is held only while a job runs.

## The download queue

- Every job is a record in `jobs.json` in the app's files folder, written on every change of state and at most every 5 seconds for progress alone. When Android kills the app, jobs that were running go back to the front of the queue the next time the process starts and run again when the app is opened (never from the background on boot). Running DepotDownloader again into the same folder checks what is there and fetches only what is missing.
- Each job: checks first (a saved login, the zstd and crypto self-tests, the folder can be created and written, a quick check for 50 MB of free space before Steam is asked; once Steam's item details give the size, free space at least the size × 1.2 + 50 MB, with Steam's size winning over the size the list knew), then the signed-in session, the item's details (not found and no access become their own states), the marker `{"state": "incomplete"}`, the download with progress and cancel, a check that the main file is there (the video named in project.json, or `scene.pkg` for a Scene), the complete marker, and a media scan so other apps see the files. Files are pre-allocated at full size, so only that marker says a folder is complete.
- Offline: while the phone has no network nothing starts, and a job that can't reach Steam goes back to the front of the queue instead of failing ("Queued · waiting for a connection"); neither counts as an attempt. A job running when the network goes away is stopped and put back the same way, so airplane mode never turns a download into a failure. The Steam connection keeps retrying while jobs wait, and the queue starts again when the network or Steam is back.
- A job has an overall time limit of the size at 100 KB/s, at least 10 minutes and at most 4 hours, on top of the 120-second no-progress guard; both end as failed with Retry. When the connection drops mid-job, the job continues once on a new connection, then fails (retryable).
- Without a saved login, or when Steam rejects it, the job becomes "needs sign-in" and the queue pauses (a banner in the Downloads tab); signing in resumes it. Signing out stops the running job the same way.
- The marker `.we-browser.json` has the web app's exact format (keys, types, Python's `json.dump(..., indent=1)`), so both tools read each other's folders.
- One download at a time, no option for two: JavaSteam 1.8.0's DepotDownloader keeps its depot bookkeeping in a process-wide singleton (`DepotConfigStore.instance` and its file path), so two downloads in one process would write each other's manifest ids, whether they share a Steam session or not. The dispatcher itself supports two slots with separate login ids, and its tests run it that way.

## R8 and APK size

Release builds are minified with R8 (`isMinifyEnabled`, `isShrinkResources`, rules in `app/proguard-rules.pro`). The emulator tests run against the `qa` build type: `initWith(release)`, so the same R8 rules, but debug-signed and with x86_64 added; `proguard-qa.pro` keeps the libraries the instrumented tests call (Kotlin, coroutines, Compose, lifecycle) and `proguard-test.pro` covers the test APK, which R8 processes too. R8's own record (mapping, removed code, final configuration, missing classes) is uploaded as `r8-outputs` on every run.

What is kept, and why (the exact rules are in the file):

- JavaSteam: everything except the generated protobuf messages and the unified-service stubs is kept whole (handlers, callbacks, DepotDownloader, enums; `DepotDownloader.SupportedWorkshopFileTypes`, which `WorkshopDownloader` changes by reflection, is named on its own). Protobuf messages and service stubs are kept with their names and every member wherever something uses them (`-keep,allowshrinking` plus `-keepclassmembers`): full protobuf finds field accessors by method name, and JavaSteam creates builders and services by reflection from their class. Generated classes nothing refers to (chat, store, family groups and so on) are dropped.
- protobuf-java, zstd-jni (JNI looks up names), xz (LZMA chunks) and ktor (its engine comes from ServiceLoader) are kept whole.
- BouncyCastle: the provider, the algorithm mappings it loads by class name, and the engines, ASN.1 and math code they use. The post-quantum part (`org.bouncycastle.pqc`) is not registered by the app and is left out, with its 1.2 MB of Picnic tables. `CryptoCheck` runs every cipher sign-in and downloads use, on the minified build.
- kotlinx.serialization: every `@Serializable` class of the app and `steam-core`, its `$$serializer` and companion; the app's own code and `steam-core` are kept whole anyway (small, and it keeps release and qa alike).
- `-dontwarn` only for optional classes that aren't on Android: ktor and slf4j extras, OkHttp's other TLS platforms, BouncyCastle's optional dependencies.

Size: 52.6 MB for 0.7.30 (no R8); 27.2 MB with everything of JavaSteam, protobuf and BouncyCastle kept; about 17.8 MB (17,753,594 bytes for the unsigned CI build) with the narrowed rules above. The largest parts left: 12.6 MB of DEX, of which JavaSteam 5.0 MB (its generated protobuf messages 4.3 MB), BouncyCastle 1.8 MB, protobuf-java 1.1 MB, ktor 0.9 MB, and this app with `steam-core` 0.7 MB; then `libzstd-jni` (0.6 MB) and resources.

What the minified emulator run covers: app start and the self-tests (zstd, crypto with BouncyCastle), the Keystore token store, anonymous logon and Workshop search inside the app, live Browse with filters and layouts, the detail screen with its description, favorites, Add by ID and the library scan and delete, the GIF preview playing and stopping, offline and back, a QR auth session (Authentication service), DepotDownloader up to its licence check, and the app's JSON files. Not covered by any minified test: the password sign-in with Steam Guard, the logon with a saved token, and a real depot download (manifests, chunk download, decryption and decompression), because they need an account. Those are checked by hand on the phone with the minified build; 0.7.30 (no R8) stays as the fallback.

## Workarounds for JavaSteam 1.8.0 on Termux

Termux's Java links against Android's C library, not glibc. JavaSteam decompresses most depot chunks with zstd-jni, and the Linux build of zstd-jni fails to load there (`library "libpthread.so.0" not found`). The jar also carries the arm64 library from zstd-jni's Android AAR. On Android, the program copies that library to `~/.local/share/we-spike/native/` and points zstd-jni at it through its `ZstdNativePath` property. Before each download, a zstd round trip checks the library and stops with a clear message if it fails.

JavaSteam's `EWorkshopFileType.from(0)` returns `First` instead of `Community`, so its DepotDownloader skips ordinary Workshop items with `has unsupported file type First` and then never finishes. `WorkshopDownloader` adds `First` to the downloader's list of allowed types before it starts.

DepotDownloader can also wait forever after a failed chunk, or report success after skipping a depot it can't access. `WorkshopDownloader` stops after 120 seconds without progress, counts the files on disk, and reports the skipped depot's error as the failure reason. Every command also has an overall time limit (`--timeout SECONDS`).

DepotDownloader also completes a depot when writing one of its chunks failed (it only logs the error), records it as installed, and on the next run trusts the pre-allocated file without reading it. After every reported success `WorkshopDownloader` therefore checks the folder against the manifest DepotDownloader saved in `.DepotDownloader/`: every file must be there at full size, and when an error was logged or nothing was written in the run, every chunk must match Steam's checksum. If not, the job fails with Retry and the bookkeeping is moved aside, so the next run checks every file and downloads only what is missing.

## Waiting for Steam Guard

Steam's CM servers stop serving a connection that hasn't logged on about a minute after it was opened. Tested with anonymous QR auth sessions in November 2026: WebSocket connections were closed by the server 62 to 70 seconds after connecting however often we polled, and TCP connections stayed open but requests sent after about 60 seconds got no answer. There's no heartbeat before logon (JavaSteam's `CMClient` starts it on the logon response). On top of that, JavaSteam's `WebSocketConnection` disconnects after 30 seconds without an incoming message, and its `AuthSession.pollingWaitForResult` sends nothing while it waits for a code. That's why the first phone run lost the connection while the user read the code.

`CredentialsAuthFlow` (in `steam-core`, used by the app and the CLI) runs the sign-in itself instead:

- It polls `PollAuthSessionStatus` at Steam's interval (5 seconds) for the whole wait, also while a code is asked for, the way Steam's own clients do. An approval in the Steam app also finishes a sign-in that asked for a code.
- Before a request on a connection older than 45 seconds it connects again, and when a request fails because the connection is gone it reconnects. The auth session continues: Steam identifies it by client ID and request ID, not by the connection. If Steam doesn't know the session right after a reconnect, the flow starts a new one once; the password is kept in memory only until the attempt ends.
- A wrong code is asked for again in the same session (up to five times). Results such as InvalidPassword, TwoFactorCodeMismatch, Expired, FileNotFound or RateLimitExceeded end in a plain sentence that says what to do.

`we-spike.jar auth-probe 100` starts a QR sign-in that nobody scans and keeps it alive for 100 seconds this way; CI runs it on every push.

## Existing download folders

JavaSteam's DepotDownloader keeps its bookkeeping in `<item>/.DepotDownloader/`, under the same file names as the .NET DepotDownloader the web app uses. The cached manifests (`<depot>_<manifest>.manifest` with a `.sha` checksum) have the same format, but `depot.config` doesn't: the .NET tool writes compressed protobuf, JavaSteam expects JSON and fails every download into the folder if it can't parse it. JavaSteam can also leave its own `depot.config` empty or cut off after a crash, since it rewrites the file in place.

Before each download, `DownloadBookkeeping` reads `depot.config` and every cached manifest whose checksum matches with JavaSteam's own code. If any of them can't be read, it moves the whole `.DepotDownloader/` folder to `.DepotDownloader.old/` (replacing an older backup) and logs one line. The content files stay. Without bookkeeping, DepotDownloader checks each existing file against the manifest's chunk checksums and downloads only missing or changed chunks. If a download still fails while reading the bookkeeping, it's moved aside and the download runs once more. Any other failure ends in one `RESULT: FAILED` line with a plain reason, and the stack trace goes to the log. Hidden files at the top of the item folder, such as the web app's `.we-browser.json`, are left alone and not counted.

## CLI memory use

`-Xmx256m` works on a phone with about 1.3 GB free. An anonymous sign-in used about 13 MB of heap and 114 MB of resident memory.

## Third-party notices

The Scene converter (`mpkg-core`) is a port of community reverse engineering. Code and rules were taken from these MIT-licensed projects (each source file names what it follows):

- [ReZe20/repkg-Re](https://github.com/ReZe20/repkg-Re): which textures are decoded, the mobile size formula, header sizes, straight alpha, LZ4 only when it pays, audio removed, and the integer-literal shader rules (`ShaderCompatPatcher.cs`).
  Copyright (c) 2019 notscuffed. Copyright (c) 2026 ReZe20.
- [MacroCN/we-mpkg](https://github.com/MacroCN/we-mpkg): the package and TEX layouts (`pkgformat.js`, `tex.js`) and the JavaScript port of the shader rules (`shadercompat.js`), the `common_blur.h` and `sample` rules.
  Copyright (c) 2026 MacroCN.
- [ChEnLeo-7/WallHub2.0-For-Android](https://github.com/ChEnLeo-7/WallHub2.0-For-Android): the entry order (`MpkgFormat.kt`), the `common_blur.h`, `sample` and light-rays sample-count rules (`WorkshopConverter.kt`), where `"texturereduction"` goes in scene.json (`StreamingSceneJson.kt`), and the DXT1/3/5 block decoding with the crop to the picture's size (`TexMobileConverter.kt`).
  Copyright (c) 2026 CHENLEO_7.

All three are under the MIT License:

> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

Wallpaper Engine is a product of Wallpaper Engine Team; this project is not affiliated with it. No Workshop content is part of this repository: the converter's tests build tiny synthetic files.
