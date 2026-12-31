---
name: game-android
description: Build, install, launch, drive and screenshot the OpenGothic Android launcher and games on a phone over adb - muted, without losing saves or changing settings. Use for any check on a phone or of the Android build.
---

# OpenGothic on Android

First read `.claude/skills/machine.local.md` (machine-specific: phone, screen coordinates) if it exists. `phone.sh` and the build read `.claude/skills/machine.local.env`; create it from `machine.env.example` when it is missing.

**Self-improving:** this skill is maintained by whoever uses it. When a step fails, a coordinate is off, or something takes more than one try, fix this file or `scripts/phone.sh` right away, without asking. Device-specific facts go to `machine.local.md`, everything general goes here. Remove what turns out to be wrong.

`P=<repo>/.claude/skills/game-android/scripts/phone.sh` (run it without arguments for usage)

## Hard rules

- **Never uninstall the app.** Uninstalling deletes the game data and the saves. Signature mismatches are fixed by signing with the right key, not by uninstalling.
- Install only when a batch of work is done, after the review rounds, not after every fix. Build in between to check that it compiles.
- **Never press Quicksave or Quickload** in tests. They overwrite or replace the player's progress.
- Test muted: `$P mute <Game>` before playing and `$P unmute <Game>` after it. Unmute restores the backup byte for byte and checks it.
- Never change a phone setting (screen timeout and similar) without reading it first and restoring it afterwards. To wake the screen, use `$P wake` instead.
- Close the app with `$P stop` right after each run's screenshot or log read, and when testing ends, on any phone (Remote Test Lab too). A game left running heats the phone and throttling skews the next measurement. End every test script with the stop. `$P play` also makes the phone close the game after 120 s; set `OG_PLAY_LIMIT` for a longer run. Never leave the game open while reading code, building or testing on the desktop.

## Build and install

From the repo root, in bash:

```bash
set -a; . .claude/skills/machine.local.env; set +a
export PATH="$ANDROID_HOME/cmake/3.22.1/bin:$PATH"
cmake --build build/android-launcher --target OpenGothic-apk
```

- The APK must be signed with the key the installed app was signed with, or the phone refuses the update.
- Install with `adb -s $($P dev) install -r <apk>`.
- An install restarts the launcher in the background, so start it with `am start` before tapping anything.

## Launching

- Game folders: `Gothic1`, `Gothic2`, `Archolos` (1.x), `Archolos2`. Save folders under `User/` are the same, plus `Gothic2Classic` and `Archolos2Hardcore`.
- The `am start` options are ignored while the launcher is already on screen: `$P stop` first. Naming `Archolos` or `Archolos2` also switches the version the player had chosen, so put it back afterwards.
- `$P play Gothic2 "-save 1"` loads `save_slot_1.sav`, and `-save q3` loads `save_quick_3.sav`. Pick an existing save with `$P saves Gothic2`.
- Data lives in `/sdcard/Android/data/org.opengothic.launcher/files/`. Game files are in `<Game>/`, while saves, `Gothic.ini` and `log.txt` are in `User/<Game>/`.
- Read the game log with `$P log <Game>`.
- Console: add `-devmode` to the play args, open it with `adb -s $($P dev) shell input keyevent KEYCODE_F2`, type with `input text 'goto%svob%sVLK_449_Lares%s1'` (`%s` is a space), `KEYCODE_ENTER` runs it. Close it with a tap on an empty part of the screen: `KEYCODE_ESCAPE` does not close it, and `KEYCODE_BACK` can fail right after a command.
- Report saves: push them to a free `save_slot_N.sav` (check with `$P saves`) and delete them after the test.
- A menu value without a slider (Shadows in Video Settings) changes with a horizontal swipe over it, not with taps.

## Screen

- `$P shot out.png` saves a 50% copy to read; a full-size phone shot costs about 4x the tokens. Crop `out.full.png` to read small text.
- Tap and swipe coordinates are screencap pixels in landscape. They are device-specific and listed in `machine.local.md`. Check them with a screenshot before tapping, and fix the list when something moved.

- Several fingers at once: `scripts/MultiTouch.java` (sendevent is denied by SELinux). Compile it with `javac --release 11 -cp <android.jar>`, turn it into a jar with `d8 --output mt.jar MultiTouch.class`, push it, then `CLASSPATH=/data/local/tmp/mt.jar app_process / MultiTouch d 0 500 800 w 60 m 0 500 560 w 900 s /data/local/tmp/a.png u 0`. Delete the jar afterwards.
- `goto vob <NPC> 1` puts the hero inside the NPC with nothing in focus: walk back about a second before testing Use. A working NPC takes 2-3 s to start talking. The first tap after a console command only closes the console.

## Profiling

See `android/tools/README.md`: the Perfetto config, the capture, and `trace_processor` with `android/tools/performance.sql`.
