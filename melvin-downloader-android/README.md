# Melvin Downloader for Android
Free, open-source (MIT) multi-connection download manager for Android 7.0+.
Pure Java, no third-party libraries.

## Features
- Up to 32 connections per file with dynamic segmentation (idle connections take over half of the
  biggest unfinished piece)
- Pause / resume, auto-retry, resume after the app is closed, download queue
- Runs in the background (foreground service) with a progress notification and a "Pause all" button
- Finished files are saved to `Downloads/MelvinDownloader`
- Dark UI, clipboard link detection, add many links at once

## Browser integration on Android
Chrome and most Android browsers have no extension support, so Melvin uses Android's own sharing:
1. Share: long-press a link (or tap Share) -> Melvin Downloader
2. Open with: links to files (zip, apk, mp4, pdf...) can open in Melvin
3. Copy a link, open Melvin, tap the Download bar
4. Tap + and paste links

## Build the APK on GitHub
1. Create a new repo and upload everything in this folder (create `.github/workflows/android.yml` by
   hand in the GitHub website if the hidden folder is skipped).
2. Actions -> "Build Android APK" -> Run workflow.
3. Download the `MelvinDownloader-android` artifact, unzip, copy `app-debug.apk` to your phone.
4. Open it and allow "Install unknown apps" for your file manager or browser.

## Build locally
Open the folder in Android Studio and press Run, or run `gradle assembleDebug`.
