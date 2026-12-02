# PodPocket

A simple podcast app for Android: search for shows or paste an RSS link, subscribe, download episodes one by one or **all at once**, and listen with background playback.

## Features
- Search Apple's podcast directory, or paste any RSS feed URL
- Subscriptions saved on the phone
- Download single episodes, or **Download all** (with a Wi-Fi-only option and an estimated total size)
- Progress bars, cancel / cancel all, delete downloads
- Downloads use Android's system download manager, so they keep going when the app is closed
- Plays downloaded files offline, or streams episodes you haven't downloaded
- Background playback with notification, lock-screen and Bluetooth controls
- Skip back 10 s, skip forward 30 s, playback speed 0.8x–2x
- Remembers where you stopped in each episode

Downloaded files are saved in `Android/data/me.ziki.podpocket/files/podcasts/`.

## Build the APK with GitHub (no PC tools needed)
1. Create a new repository on GitHub, e.g. `PodPocket`.
2. Upload everything in this folder, including the hidden `.github` folder. The easiest way is with git:
   ```
   git init && git add . && git commit -m "PodPocket"
   git branch -M main
   git remote add origin https://github.com/<you>/PodPocket.git
   git push -u origin main
   ```
3. Open the repo's **Actions** tab and wait for "Build APK" to finish (about 5 minutes).
4. On your phone, open the repo's **Releases** → `latest` → download `PodPocket.apk` and install it. You'll need to allow installing apps from your browser.

Each new push builds a new APK that installs over the old one and keeps your data.

## Build with Android Studio
Open this folder in Android Studio, let it sync, then press Run with your phone connected.

Requires: AGP 8.7, Kotlin 2.0, Gradle 8.9+, JDK 17. minSdk 26 (Android 8).
