# Concentrato

![Concentrato: a focus timer for Wear OS that bends around interruptions](docs/banner.png)

A focus timer for Wear OS that bends around interruptions. Each block of work has a **focus clock** and a **rest budget**, and one button switches between them. If you get pulled away mid-block, switch to rest: focus stops where it was, and the time comes out of that block's rest instead of being lost.

Standalone (no phone app), works offline, and keeps nothing once a session ends.

- **Target:** Wear OS on round watches, tuned for the Pixel Watch 5 (Wear OS 6+, API 30 minimum, built against API 37)
- **Stack:** Kotlin, Jetpack Compose for Wear OS (Material 3), DataStore, AlarmManager, Ongoing Activity, Tiles

---

## How the timer works

### Two clocks per block

A session is a cycle of focus blocks (4 by default). Every block has:

| Clock | Default | Behaviour |
| --- | --- | --- |
| Focus | 25 min | Counts down only while you are focusing. |
| Rest budget | 5 min (15 min for the last block) | Counts down while you are resting, whether that is a break mid-block or the rest after focus is done. |

The switch moves between them:

- **Focus → rest, mid-block.** Focus freezes and rest starts spending the block's budget. This replaces a separate "stepped away" mode: being interrupted *is* taking rest early.
- **Rest → focus.** Focus resumes from where it stopped.
- **Rest past the budget** carries on as overtime ("+0:42 over") and alerts, then vibrates again every minute (set by the overtime reminder) until you switch back to focus or pause. In focus with no rest left, the switch is greyed out and switching to rest is not allowed.
- **When focus reaches zero,** the watch buzzes and offers the rest that is left ("REST?") instead of starting it. Tap to start it. With no answer within the rest prompt time (30 seconds by default), the next block's focus starts on its own and the rest is saved: it is added to that block's rest budget. After the last block, an unanswered prompt ends the session. With the rest prompt set to Off, rest starts on its own instead. If the budget is already spent, the block ends there.
- **When that end-of-block rest runs out,** the block is done and the next one waits for you to start it. Switching to focus during the end-of-block rest skips straight to the next block, and the rest you had left is added to that block's rest budget (it keeps adding up across blocks). Rest that runs out or is skipped does not carry over.
- **The last block** gets the long rest. After it the session ends and the app returns to the start screen.
- **Mis-taps:** switching back within 5 seconds undoes a switch, and those seconds go back to the clock you came from (only while rest budget remains).
- **Pause** freezes both clocks and never counts as rest.
- **Editing the time left:** long-press the clock to set the time left on it in whole minutes (focus or rest, running or paused, and the rest offered at the prompt). This lengthens or shortens only the current block's focus or rest budget; the time already spent stays as it was. Setting rest in overtime gives it a new budget, and the overtime alert fires again if that runs out.

Example with the defaults: focus for 10 minutes, get interrupted for 3, switch back. Focus still has 15:00 left and the block's rest drops from 5:00 to 2:00. When focus finishes, the remaining 2 minutes of rest are offered; ignore the prompt and they move to the next block instead.

### Settings

Focus (5–90 min), short rest (1–30 min), long rest (1–60 min), blocks per session (1–8), the rest prompt (Off, or 5–120 s to answer before the next block starts), the overtime reminder (Off to alert only once, or every 1–15 min), and alert vibration. A "Classic Pomodoro" shortcut restores 25 / 5 / 15 × 4 and leaves the rest prompt and overtime reminder as they are. Changes apply from the next session; a running session keeps the durations it started with.

---

## On the watch

### Main screen

Only what matters while working:

- The wall-clock time in the curved text at the top.
- The running clock, large, with its label (FOCUS, REST, REST · OVER, LONG REST, PAUSED, or REST? while rest is offered, with a "Focus in 0:27" countdown under it). The other clock is hidden. Switching animates the label and time and cross-fades the colours.
- A thin ring around the edge for the running clock's remaining time. It closes in symmetrically from the top, so the last minutes are a short arc at the bottom.
- One compact button at the bottom in the current mode's colour (tomato for focus, teal for rest) with a swap icon. It shows a play icon when there is nothing to switch (idle, between blocks, paused) and turns grey when rest is not allowed. While focus or rest is running, a long press on it pauses (this works even when it is grey).
- A long press on the clock opens a minutes picker to change the time left on it. Saving the minute it starts on, without scrolling, leaves the clock unchanged.

The text scales down to fit smaller screens and large font settings.

### Pinch gesture

On watches with one-handed gestures (the Pixel Watch double pinch), the gesture presses the switch while the main screen is showing. It uses Wear Compose Material 3's `Modifier.oneHandedGesture` with the primary action, and the button shows the system's pinch hint. On watches without the gesture, the button works by touch as usual.

### Second screen (swipe left)

A scrolling list (crown or touch) with the block number ("Block 2 of 4"), when the long rest comes, and only the actions that apply right now: **Pause** or **Resume**, **Skip** (to rest, or past the rest to the next block), **Start rest** or **Keep focusing** while rest is offered, **End session** (with confirmation), and **Settings**.

Around the edge, an arc shows the session so far: each stretch of focus (tomato) and rest (teal) in the order it happened. It runs clockwise from the top and always closes the full circle: the circle is the time elapsed so far, so each stretch gets shorter as the session goes on. Small breaks separate the blocks, and one at the top marks where the session started. Pauses and waits between blocks are left out. With TalkBack, the totals are read with the block title ("So far: 42 min focus, 8 min rest").

### Outside the app

- **Ongoing activity:** while a session runs, a chip on the watch face shows the live countdown (drawn by the system, so the app does not wake up to update it). Its notification has a Switch / Resume / Start button.
- **Alerts:** a vibrating notification when focus ends (with **Start rest** and **Keep focusing** buttons; a quiet one follows if the next block starts on its own), when the block's rest runs out, when a mid-block rest goes over budget (and again at each overtime reminder, every minute by default, until you switch back or pause), and when all blocks are done. Alerts for boundaries that passed long ago (for example, while the watch was off) are posted silently. Alerts are categorised as alarms, so Do Not Disturb lets them through only if it allows alarms.
- **Tile:** shows the current mode with an end time ("until 10:32") rather than a ticking countdown, and a button that does the same as the main switch (or starts / resumes). When rest is not allowed, the button opens the app instead.
- **Always-on display:** a low-power face with minutes left and the end time, no filled areas.

### Privacy

No accounts, no network, no analytics, no history. The only stored data is the settings and the running session (including its focus and rest timeline), kept on the watch and excluded from cloud backup and device transfer. Ending or finishing a session deletes it.

---

## Reliability

- **Timestamps, not tick counting.** The session stores when the current segment started and how much focus and rest were used before it. Every number on screen is computed from those and "now", so the timer is unaffected by the screen turning off or the app being killed.
- **A monotonic timeline.** Within one boot, time is measured with `elapsedRealtime`, so changing the watch's clock or time zone does not stretch or shrink a timer. After a reboot it re-anchors to wall-clock time and never runs backwards.
- **Exact alarms** (`USE_EXACT_ALARM`) wake the app at each boundary, so alerts land on time with the screen off. Boundaries missed while the process was dead are resolved at the exact moment they happened the next time the app runs.
- **Recovery** after process death, app updates, reboots and clock changes: the session is reloaded from DataStore, and alarms, the ongoing activity and the tile are re-posted.

The rules live in `timer/TimerEngine.kt` as pure Kotlin, with no Android dependencies, and are covered by unit tests in `app/src/test`.

---

## Code layout

```
app/src/main/java/com/example/concentrato/
  timer/         Model, TimerEngine (the state machine), formatting — pure Kotlin
  data/          TimerRepository (single source of truth, DataStore), SessionClock, SessionCodec
  platform/      Notifications + ongoing activity, exact alarms, broadcast receivers, side effects
  tile/          ConcentratoTileService (Material 3 tile)
  presentation/  MainActivity, ViewModel, Compose screens (TimerScreen, Screens), ambient support, theme
app/src/test/    TimerEngineTest
```

---

## Build, test and install

Requirements: Android Studio (or the SDK command-line tools) with the bundled JDK. From the project root on macOS:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
```

Run the unit tests and lint:

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug
```

Debug build (installs on an emulator or watch; slower to start):

```bash
./gradlew :app:assembleDebug
```

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Release build for personal use

The release build is shrunk and optimised by R8 and starts much faster (about 1.4 s cold on a Pixel Watch 5, against about 6 s for debug). For personal sideloading it can be signed with your local debug key, which also lets it install over a debug build without losing data.

One script does all of it: builds, signs with the debug key, installs on the connected watch (connecting over Wi-Fi first if nothing is connected), compiles the app ahead of time from its baseline profile, and opens it. Pass a serial from `adb devices` to pick another device.

```bash
scripts/install-release.sh
```

The steps by hand:

```bash
./gradlew :app:assembleRelease
```

```bash
zipalign -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk app-release-aligned.apk
```

```bash
apksigner sign --ks ~/.android/debug.keystore --ks-key-alias androiddebugkey --ks-pass pass:android --key-pass pass:android --out app-release.apk app-release-aligned.apk
```

```bash
adb install -r app-release.apk
```

`zipalign` and `apksigner` are in `$ANDROID_HOME/build-tools/<version>/`. For Play Store distribution, use a proper release keystore instead. Publishing would also need the exact-alarm permission declared under the timer-app policy.

### Installing on a watch over Wi-Fi

1. On the watch: **Settings → Developer options**, turn on **ADB debugging** and **Wireless debugging**. Keep the watch on the same Wi-Fi network as the computer.
2. First time only: in **Wireless debugging → Pair new device**, note the pairing IP:port and code, then run (it asks for the code):

   ```bash
   adb pair <watch-ip>:<pairing-port>
   ```

3. Connect. After pairing, adb usually connects automatically; otherwise use the IP:port shown on the Wireless debugging screen:

   ```bash
   adb connect <watch-ip>:<port>
   ```

4. Install as above, adding `-s <serial>` from `adb devices` if an emulator is also connected.

The watch drops the connection when Wireless debugging turns off or the watch sleeps for a long time; reconnect with step 3.

Steps 2 and 3 are scripted. The script finds the watch's IP and ports over mDNS, connects if the watch is already paired, and otherwise waits for **Pair new device** and asks for the code shown on the watch. Pass `--pair` to force pairing.

```bash
scripts/watch-connect.sh
```

### Emulator

Any Wear OS 6 round emulator works. To match the Pixel Watch 5's layout exactly, set the emulator to the watch's screen and text size:

```bash
adb -s emulator-5554 shell wm size 426x426
```

```bash
adb -s emulator-5554 shell wm density 339
```

```bash
adb -s emulator-5554 shell settings put system font_scale 1.24
```
