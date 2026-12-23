# Halo Lyrics for Android

Shows synced lyrics for whatever your music app is playing: in the app, in a floating window, and over the lock screen.
Each word glows as it is sung, then dissolves into particles at a constant speed.

Scroll up to bring past lines back and tap one to jump to it. After 5 seconds alone, the view glides back to the current line.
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

Android doesn't let apps handle the power button. With the "display over other apps" permission, the app opens its lyrics
screen as the display goes off during a song, so it is what you see when the phone wakes. Swipe up from the song
name at the bottom to close it.

There, the top half controls the music, and a button shows what each tap or swipe did:

- Tap to pause or play. Double tap to like the song, if the music app allows it.
- Double tap the right or left side to go 10 seconds forward or back. Keep tapping to go further.
- Swipe left for the next song, right for the previous one, and up or down for the volume.

In the bottom half, swipe to scroll the lyrics and tap a line to go to it. 

The screen stays on while music plays, until you press the power button. Two seconds after the
screen turns on, or 15 seconds after the last touch, the clock fades and the lyrics move up (the ring stays where it is). Then a single tap anywhere only brings it back. Swipes and double taps work without it.

Slide the lock at the bottom left along the dots to the right to lock taps, so that
a stray one can't pause the music or jump to another line. Swipes and double taps still work, and the clock stays
away. Slide it back to unlock. The closed lock fades after 10 seconds, and any touch shows it again. A tap also shows the
clock for 3 seconds. With "Extreme lock mode" in settings, the closed lock ignores every touch except the slide that opens it.

A tutorial shows every gesture on first start and lets you try it. Tips repeat them during the first 10 songs. "Watch the tutorial" on the main page or in settings brings both back.
Settings has a choice of clocks for it.

## Lyrics

Lyrics come from [LRCLIB](https://lrclib.net). The app sends it the title and artist of whatever is playing, and keeps found lyrics on
the phone. Where LRCLIB has word timing it is used; otherwise word times are estimated from each line's time.
A new song starts with an empty screen while its lyrics are looked up. The ring fades in if there are none after 3 seconds.
With "Show lyrics" turned off in settings, nothing is looked up and every song gets the ring.
The ring moves to the beat it feels through the motion sensor when the phone's own speaker plays loud enough. With headphones, or at a low volume, it
breathes slowly instead. The app has no microphone access, and nothing the sensor feels is stored or sent.

"Invert" in settings turns the layout upside down: the album cover and the controls are at the bottom, within reach of the thumb, and the lyrics
come down from the top. While the clock shows at the top, they reach halfway down the album cover. The halves for the music and the lyrics change places too.

"Calm mode" in settings keeps this screen still: no glow, dust, moving colours or sliding.

## Automatic background

The automatic background, on by default, takes its two main colours from the album cover. It gets warmer and brighter where the words come
faster than usual for the song, and cooler and calmer where they slow down. Songs without lyrics get a steady, calm version.

## Code

| File | What it does |
| --- | --- |
| `Lyrics.kt` | Parsing, word timing, and the dissolve's timing |
| `Lrclib.kt` | Search, choosing the right match, saved lyrics |
| `Playback.kt` | What is playing and its lyrics |
| `MediaListener.kt` | The background service: players, floating window, lock screen |
| `Ring.kt`, `Spectrum.kt` | The ring for songs without lyrics, and the levels and beats behind it |
| `Tremor.kt` | Feels the music in the phone's vibration |
| `Tutorial.kt` | The tutorial on first start |
| `SlideLock.kt` | The lock that keeps taps from pausing or jumping |
| `Dynamic.kt` | The background that follows the album cover and the pace of the words |
| `LyricsView.kt` | Draws the lyrics, glow and particles everywhere |

Right-to-left scripts are drawn left to right word by word, which is wrong and not handled yet.
