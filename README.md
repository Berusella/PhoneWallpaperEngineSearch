# PhoneWallpaperEngineSearch

The goal is a standalone Android app that browses and downloads Wallpaper Engine Workshop items (Steam app 431960) without a PC. This repository holds prototype 1: a command-line program, run in Termux, that checks whether [JavaSteam](https://github.com/Longi94/JavaSteam) 1.8.0 can do the Steam side of that app on a phone. It signs in with Steam's current auth flow, saves a refresh token, signs in again from the token without a password, and downloads one Workshop item.

There's no app UI yet.

## Layout

- `steam-core/` is the Steam layer the Android app will reuse: `SteamSession` (connect, credential sign-in, token sign-in, callbacks), `WorkshopDownloader`, and `ZstdCheck`. It's plain JVM Kotlin compiled to Java 17 bytecode.
- `cli/` is the Termux front end: argument handling, token file, Steam Guard prompts, and the fat jar `we-spike.jar`.

An Android `app/` module can sit next to these later and depend on `steam-core`.

## How it's built

The phone doesn't have enough RAM for Gradle, so GitHub Actions builds the jar (`.github/workflows/build.yml`). Every push runs `./gradlew :cli:shadowJar` on JDK 21, smoke-tests the jar, and uploads it as the `we-spike-jar` artifact. The Gradle wrapper jar matches the checksum Gradle publishes for 8.14.3.

## Run it on the phone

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

Run `--help` for all options. `anon` signs in anonymously and needs no account, so it's a quick network test.

## Where the token lives

`login` writes `~/.local/share/we-spike/login.properties` (directory mode 0700, file mode 0600) with the account name and refresh token. Set `WE_SPIKE_HOME` to use another directory. The program never prints the token or the password, and never accepts the password as an argument or environment variable. If Steam rejects the token, `whoami` and `download` say so, keep the file, and exit with code 3; run `login` again to replace it.

`whoami` and `download` exit at once with code 2, without contacting Steam, when there's no saved token.

## Workarounds for JavaSteam 1.8.0 on Termux

Termux's Java links against Android's C library, not glibc. JavaSteam decompresses most depot chunks with zstd-jni, and the Linux build of zstd-jni fails to load there (`library "libpthread.so.0" not found`). The jar also carries the arm64 library from zstd-jni's Android AAR. On Android, the program copies that library to `~/.local/share/we-spike/native/` and points zstd-jni at it through its `ZstdNativePath` property. Before each download, a zstd round trip checks the library and stops with a clear message if it fails.

JavaSteam's `EWorkshopFileType.from(0)` returns `First` instead of `Community`, so its DepotDownloader skips ordinary Workshop items with `has unsupported file type First` and then never finishes. `WorkshopDownloader` adds `First` to the downloader's list of allowed types before it starts.

DepotDownloader can also wait forever after a failed chunk, or report success after skipping a depot it can't access. `WorkshopDownloader` stops after 120 seconds without progress, counts the files on disk, and reports the skipped depot's error as the failure reason. Every command also has an overall time limit (`--timeout SECONDS`).

## Memory

`-Xmx256m` works on a phone with about 1.3 GB free. An anonymous sign-in used about 13 MB of heap and 114 MB of resident memory.
