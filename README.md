# Halo Lyrics for Android

Shows synced lyrics for whatever your music app is playing: in the app, in a floating window, and over the lock screen.
Each word glows as it is sung, then dissolves into particles at a constant speed.

Scroll up to bring past lines back and tap one to jump to it. After 5 seconds alone, the view returns to the current line.
The album art sits faintly behind the lyrics.

## Build

Needs JDK 21 and the Android SDK (platform 35), with the SDK's path in `local.properties` as `sdk.dir=...`.

    ./gradlew testDebugUnitTest assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

## Permissions

- **Notification access** is how Android lets an app see other apps' playback. Notifications are not read.
- **Display over other apps** is needed for the floating window and the lock-screen view.
- **Unrestricted battery use** is optional. It lets the app look up lyrics while the phone sleeps.
- If the APK was installed from a file, Android may block notification access at first. Open App info, then the
  three-dot menu, then "Allow restricted settings".
- Some phones, such as Xiaomi, also have a "Show on lock screen" permission in App info.

## Taking over the screen

Android doesn't let apps handle the power button. With "Take over the screen on wake" turned on, the app opens its lyrics
screen as the display goes off during a song, so it is what you see when the phone wakes. Swipe up from the hint
at the bottom to close it.

There, tap to pause, double tap to play, and triple tap for the previous song. Swipe up or down in the top half to change
the volume, and in the bottom half to scroll the lyrics.

## Lyrics

Lyrics come from [LRCLIB](https://lrclib.net). The app sends it the song's title and artist, and keeps found lyrics on
the phone. Where LRCLIB has word timing it is used; otherwise word times are estimated from each line's time.

## Code

| File | What it does |
| --- | --- |
| `Lyrics.kt` | Parsing, word timing, and the dissolve's timing |
| `Lrclib.kt` | Search, choosing the right match, saved lyrics |
| `Playback.kt` | What is playing and its lyrics |
| `MediaListener.kt` | The background service: players, floating window, lock screen |
| `LyricsView.kt` | Draws the lyrics, glow and particles everywhere |

Right-to-left scripts are drawn left to right word by word, which is wrong and not handled yet.
