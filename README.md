# Halo Lyrics for Android

Shows synced lyrics for whatever your music app is playing: in the app, in a floating window, and over the lock screen.
Each word glows as it is sung, then dissolves into particles at a constant speed.

Scroll up to bring past lines back and tap one to jump to it. After 10 seconds alone, the view glides back to the current line.
The album art sits faintly behind the lyrics.

## Build

Needs JDK 21 and the Android SDK (platform 35), with the SDK's path in `local.properties` as `sdk.dir=...`.

    ./gradlew testDebugUnitTest assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

## Permissions

- **Notification access** is how Android lets an app see other apps' playback. Notifications are not read.
- **Display over other apps** is needed for the floating window and the lock-screen view.
- **Unrestricted battery use** is optional. It lets the app look up lyrics while the phone sleeps.
- **Microphone** is optional. Songs without lyrics show a ring, and this lets it follow the sound the phone is playing.
  Nothing is recorded. Without it the ring only
  breathes slowly.
- If the APK was installed from a file, Android may block notification access at first. Open App info, then the
  three-dot menu, then "Allow restricted settings".
- Some phones, such as Xiaomi, also have a "Show on lock screen" permission in App info.

## Taking over the screen

Android doesn't let apps handle the power button. With "Take over the screen on wake", which is on by default, the app opens its lyrics
screen as the display goes off during a song, so it is what you see when the phone wakes. Swipe up from the song
name at the bottom to close it.

There, the top half controls the music:

- Tap to pause or play. Double tap to like the song, if the music app allows it.
- Double tap the right or left side to go 10 seconds forward or back. Keep tapping to go further.
- Swipe left for the next song, right for the previous one, and up or down for the volume.

In the bottom half, swipe to scroll the lyrics and tap a line to go to it. 

The screen stays on while music plays, until you press the power button. After 15 seconds without a touch the clock fades. Then one tap anywhere only brings it back, and the taps work again. Tips
explain all this during the first 10 songs, and can be turned on again in settings. Settings has a choice of clocks for it.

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
| `Ring.kt`, `Spectrum.kt` | The ring for songs without lyrics, and the frequencies behind it |
| `LyricsView.kt` | Draws the lyrics, glow and particles everywhere |

Right-to-left scripts are drawn left to right word by word, which is wrong and not handled yet.
