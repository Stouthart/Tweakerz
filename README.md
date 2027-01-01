<!-- 1.4 - Copyright (C) 2026 Stouthart. All rights reserved. -->

# Tweak your Android device as the adb shell, without a computer

A small Android app that runs commands as the adb shell on the device itself. It pairs once with the device's own **Wireless debugging**, and from then on switches it on for a command and off again after. With the shell's powers it does what an app alone may not: free memory and storage, compile apps, stop or disable an app, change hidden system settings, and look into the system, each with a tap. Its actions are plain text files of shell commands, which you can edit, add to and combine into macros. No computer, no root, no ads, no account, and nothing beyond Android itself: the app is about 234 KB. It connects to the device itself alone; on the network it only looks for the device's own Wireless debugging.

<p align="center"><img src="docs/screenshot-legion.jpg" width="360" alt="Tweakerz on a Lenovo Legion Tab held upright, in light mode: the head with the app's name in green, its › and Actions, and the buttons for the function key, a bolt, to combine actions into a macro and for Settings; the tabs Actions, Commands, System, Properties and Monitor, Actions chosen; the device's card: its name, Legion Tab, in blue, up 1d 23h 14m, TB323FU · SM8850P and its address on Wi-Fi, and Android 17 · Cinnamon Bun · November 5, 2026; Memory, 5.3 GB free of 11.8 GB, and Storage, 173 GB free of 256 GB, each with a green gauge; the Macros card closed, with 4; the Actions card open with its 9 actions, from Close all to Reboot, each with what it does under it; and at the right edge, half in view, the system's pen button"></p>

This is **version 1.4**. The [release notes](RELEASE.md) list what each version changed.

## What it does

| Tab      | What it does                                                                                                                                                                 |
| -------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Actions  | This device: its name, model, chip, address and Android, and how long it has been up; **Memory** and **Storage**, each with what's free and a gauge for what's in use; under them a card for each fragment file, such as **Actions**, **Macros**, **Apps** and **Checks**, with its actions as rows: a tap runs one; and the **function key**, which runs the one you chose for it |
| Commands | A command of your own, run as the shell, with what it printed and its exit code; **Save** keeps one that went well as an action                                             |
| System   | Every system setting, global, secure and system, to search, change or add, and **Undo**                                                                       |
| Properties | Every system property the shell may read, to search, change or add, and **Undo**                                                                          |
| Monitor  | The battery's temperature, level, state, current, power and voltage, and Android's throttling; the CPU's load with a gauge, each cluster's cores, their loads and speed, the load average and the pressure stalls, and the GPU's load and speed, through the shell: each second while the tab shows |
| Settings | The gear: **Wireless debugging**, Off or On, and **Pair**; the **Fragments** folder; **Appearance**: System, Light or Dark                                                    |

## Requirements

- **Android 16** or newer, with **Developer options** on
- **Wi-Fi**: Wireless debugging works only on a Wi-Fi network, so each command needs one
- To build it yourself: **JDK 21** and the **Android SDK** command-line tools with `platforms;android-37.0` and `build-tools;37.0.0`. The project brings its own Gradle.

Developed on a **Samsung Galaxy S25 Edge** (One UI 9, Android 17), a **Lenovo Legion Tab** (ZUI 18.5, Android 17) and a **RedMagic Astra** (REDMAGIC OS 11, Android 16). Other devices should work alike, as Wireless debugging is Android's own; the pairing window opens differently per system (see [Setup](#setup)).

## Installation

Download `Tweakerz-1.4.apk` from the [latest release] and open it on the device; Android asks to allow installing apps from that source first. Or install it from a computer with the device connected over USB or wireless debugging:

```bash
adb install Tweakerz-1.4.apk
```

No permission needs granting from a computer: Tweakerz has the shell grant its one special permission as it pairs.

### Building it yourself

```bash
git clone https://github.com/Stouthart/Tweakerz.git
cd Tweakerz
echo "sdk.dir=$ANDROID_HOME" >local.properties   # the SDK's location
./gradlew assembleDebug
adb install app/build.nosync/outputs/apk/debug/app-debug.apk
```

A release build, `./gradlew assembleRelease`, needs the release key, named in a `keystore.properties` beside the project, and stops without it.

`./gradlew test` runs the unit tests, on the computer: the adb connection and the shell protocol, pairing's SPAKE2 and its curve, the adb key, the fragment files, the built-in actions, and reading and comparing settings.

Your build is signed with your own debug key, the release APK with mine. Android won't update one with the other, so uninstall the downloaded app before installing your own build, and pair again afterward.

[latest release]: https://github.com/Stouthart/Tweakerz/releases/latest

## Setup

1. Turn on **Developer options**, if they aren't: in Settings, tap the build number seven times.
2. In Tweakerz, tap the gear, then **Pair**. On Android 17, Tweakerz first asks for access to devices on the local network: it needs that to find Wireless debugging.
3. Developer options opens at **Wireless debugging**, with Tweakerz's pairing window beside it: a small window floating over Settings where the system has floating windows, as One UI and ZUI, or the other half of a split screen, as on REDMAGIC OS.
4. Turn **Wireless debugging** on, tap **Pair device with pairing code**, and type the six-digit code on the pairing window's number pad.
5. The pairing window says **Paired.** in green. The shell has granted Tweakerz the permission to switch Wireless debugging itself, which it does from then on.

Android forgets a pairing that isn't used for 7 days, unless **Disable adb authorization timeout** is on in Developer options. Tweakerz then says so, and **Pair** is back in Settings. So it is when Android takes back the access to the local network, as from an app that isn't used for months: **Pair** then asks for it again, and the pairing stays.

To edit actions and save your own, choose a folder under **Fragments** › **Choose folder**, such as `Documents/Tweakerz`. A folder without `.txt` files gets Tweakerz's own: `Actions.txt`, `Apps.txt`, `Checks.txt` and `Macros.txt`. Without a folder, those show as they are, and can't be edited. An update of Tweakerz doesn't change the files in your folder.

## Usage

- **Run:** a tap on a row runs its action. The row says **Working…**, then what came of it: **Done** or **Freed 312 MB** in green, what the commands printed in gray, **Failed (exit 1)** in red with what went wrong. One row shows a result at a time, the latest. One command runs at a time: another waits, and says so, as **Waiting for Compile apps…**.
- **Confirm first:** an action tagged so, as **Reboot**, asks in a popup before it runs.
- **A first look:** an action new in the folder, or changed outside Tweakerz, in its name, tags or commands, shows itself as its file has it before it first runs, with nothing out of sight: two empty lines or more and a long run of spaces as a count, a character that shows as nothing, or a space other than the plain one, by its code; **Run** goes on, and from then on a tap runs it at once. So does a macro whose actions or their order changed, and it shows those of its actions that are new or changed. Tweakerz's own actions run at once, and so do those written in its editor or saved from Commands, unless they hold what the editor doesn't show: those show themselves first too.
- **On one app:** an action tagged so asks which app first: **Your apps** or **All apps**, by name, to search by name or package. The result starts with the app's name, such as **Spotify: Done**.
- **Edit:** a long press on a row opens the action, to change its name, what it does, its commands and its tags, or to delete it. Tweakerz writes the change into its file, unless the file changed meanwhile.
- **Macros:** the numbered-list button in the head picks actions for a new macro: tap them in the order they should run, then **Save as macro**. A tap on a macro runs its actions one after another, as one, up to the first that fails.
- **Function key:** the bolt in the head, on Actions, runs the action or macro of your choice. The first tap asks which, from all of them, a saved command too; a long press asks again, with **None** to take it off. A tap then does what one on the action's row does, its confirm, app and first look included, and opens its card at that row for the result. It stays with its action when you rename it in Tweakerz; once that's gone, or changed outside Tweakerz where another in its file has its name, a tap asks again. Each device keeps its own.
- **This device:** the first card names the device as Settings does, with its model where that's another name, its chip and its address on Wi-Fi; under that Android's version, its name and the security update. How long it has been up is read with the gauges.
- **Gauges:** read every 5 seconds while they're in sight; a gauge is green and turns red from 90% in use. **Storage** counts caches as used: clearing them shows.
- **Commands:** type a command and tap **Run**, or Go on the keyboard. A command that went well can be saved as an action in `Saved.txt`. The ✕ in the box empties it, as in the searches.
- **System and Properties:** each list is read when its tab first shows, and anew with a tap on the tab. A tap on a setting or a property changes it; a name none has gives **Add**.

## Fragments

A fragment is a `.txt` file in the folder, a card on the Actions tab named after the file. Each action starts with a line `## Name: what it does`, with tags at its end; its commands are the lines under it, up to the next `## `. They run as `adb shell` runs them, as one script.

```text
# Model: TB323FU, SM-S937B

## Dark theme: Switch the system to dark mode [confirm]
cmd uimode night yes
```

| Tag         | What it does                                                                                                                  |
| ----------- | ----------------------------------------------------------------------------------------------------------------------------- |
| `[memory]`  | Measures the memory available before and after: **Freed 312 MB**, or **Nothing freed**                                         |
| `[storage]` | The same for the free storage                                                                                                  |
| `[confirm]` | A popup asks before it runs. A connection that drops once it has begun, as with a reboot, counts as done                       |
| `[app]`     | Asks which app first, and sets `$app` to its package name                                                                      |

- **Model lines:** a line `# Model:` before the first action keeps the file to the devices named, by model, with commas between them; Settings shows this device's model. Without one, a file is for every device.
- **Order:** the cards follow the file names. A number and an underscore before a name, as in `1_Macros.txt`, order them without showing in the title. Tweakerz's own files are numbered so: the macros, the actions they're made of, the actions on one app, then the checks.
- **`$self`** holds Tweakerz's own package name, as **Close all** and **Stop apps** use to leave it running.
- **Measured actions:** the commands' own output goes nowhere. They run in a subshell: an `exit` ends them, not the measuring.
- **Macros** live in the file titled Macros, as `1_Macros.txt`: each line under a macro's `##` line names an action. A macro confirms first when one of its actions does, and asks for an app when one of them does; its own tag measures it as a whole. A macro whose action's name is in more than one file doesn't run, nor can such an action be picked for a new one: rename one.
- **Saved.txt** holds the commands saved from the Commands tab, as actions.

### Tweakerz's own

| File          | Action             | What it does                                                                                     |
| ------------- | ------------------ | ------------------------------------------------------------------------------------------------ |
| 1_Macros.txt  | **Boost**          | Stop apps and Compact memory, measured                                                           |
|               | **Clear**          | Clear caches and Clean up ART, measured                                                          |
|               | **Optimize**       | Clean up ART, Compile apps and Trim storage, then Reboot, after a confirm                        |
| 2_Actions.txt | **Close all**      | Closes every app in Recents as a swipe there does, except Tweakerz; one that plays or downloads keeps running |
|               | **Stop apps**      | Stops every 3rd-party app and clears it from Recents, except Tweakerz and those with Unrestricted battery use, keeping their alarms and jobs |
|               | **Compact memory** | Compresses the system's memory to free up RAM, measured                                           |
|               | **Clear caches**   | Trims every app's cache files, measured                                                           |
|               | **Clean up ART**   | Removes compiled code that no app uses any more, measured                                         |
|               | **Compile apps**   | Recompiles all apps with their profiles (speed-profile), one by one                              |
|               | **Trim storage**   | Runs fstrim on the filesystem                                                                    |
|               | **Reset brightness curve** | Puts adaptive brightness back on its default curve, when what it learned is too dark or too bright, after a confirm |
|               | **Reboot**         | Restarts the device, after a confirm                                                             |
| 3_Apps.txt    | **App info**       | An app's version, updates and source, and how freely it may run                                  |
|               | **App log**        | The last 100 lines an app logged, from its processes that ended too                              |
|               | **Stop app**       | Force-stops one app, its media controls, alarms and jobs too, until it's opened again, and clears it from Recents |
|               | **Clear app cache**, **Compile app** | Each on one app                                                                  |
|               | **No background**, **Allow background** | Keeps one app from running in the background, or lets it again                             |
|               | **Disable app**, **Enable app** | Turns one app off, its icon too, after a confirm, or back on                                   |
| 4_Checks.txt  | **Device health**  | Updates, rollbacks and the freezer                                                               |
|               | **Crashes**        | The crashes and app-not-responding reports Android kept since the last restart, and the last 5 it kept, by default for 3 days: each one's time, app and error |
|               | **Memory hogs**    | The 5 processes that use the most memory right now, and what zram holds and the room it takes    |
|               | **Temperatures**   | Android's throttling, and the hottest CPU and GPU, the battery and the skin                      |
|               | **Battery**        | Its level, state, temperature, health, capacity against new and charge cycles, where the device lets the shell read them; on a Samsung phone, Samsung's own measure of its capacity |
|               | **Wake locks**     | What kept the device awake since it was last charged: the 5 longest of the apps' wake locks, the kernel's and the reasons it woke, and what holds it awake now |
|               | **Display**        | The refresh rate now and at most, the peak brightness where the display gives it, and the light high brightness starts at |
|               | **Wi-Fi check**    | The network, its standard and band, the signal, the link speed and the router's ping            |
|               | **BT Audio**       | What plays and how it reaches the headphones: its rate and depth, resampled or not, cut to 16 bits or not, the effects, underruns and gain, and a relay where one plays it on; the headphones and their codec; and the direct output to Bluetooth, which app holds it, or what keeps apps off it |

Checks only read, and change nothing; so do App info and App log. **BT Audio** reads the codec's rate, depth and bit rate from the Bluetooth stack's own dump, where the phone encodes in software, as a Galaxy does. On a Samsung phone that dump can make the music skip for a moment, so BT Audio reads it once a tap, and only with headphones connected. Where the audio chip encodes, the dump says so and no more.

## System and Properties

- **Properties:** written by `setprop`, as the shell. Android keeps most to itself, such as the `ro.` ones once set: a refusal shows in red. A property can't be deleted: emptied, it reads as one that was never set.
- **Undo:** the arrow beside the gear, on System or Properties while there's something to undo there, puts back the latest change made in that list as it was right before it, a setting added there included: deleted, or for a property emptied. Each tap goes one step further back; one Android refuses says why, and goes. The steps are kept until undone, also when Android ends Tweakerz in the background.

## Permissions

| Permission                | Why                                                                                                                                                         |
| ------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `INTERNET`                | The connection to the device's own Wireless debugging (127.0.0.1), and the search for its port                                                              |
| `ACCESS_LOCAL_NETWORK`    | On Android 17, finding Wireless debugging's pairing and connection ports by mDNS: asked as you first tap **Pair**                                          |
| `WRITE_SECURE_SETTINGS`, granted by the shell as it pairs | Switching Wireless debugging on and off, and changing global and secure settings without a round trip through the shell                   |
| `QUERY_ALL_PACKAGES`      | The list of apps to choose from, for an action on one app                                                                                                  |

## Notes

- **The key:** Tweakerz makes its own adb key on the device, as the adb tool does on a computer, and keeps it encrypted with a key in Android's keystore. It isn't in Android's backups, nor moved to a new device. Whoever has it has the shell.
- **The folder:** whoever can write into the fragments folder could have Tweakerz run commands as the shell. That's why an action new or changed there shows itself before its first run (see [Usage](#usage)). Still, choose a folder only you write to. A file over 1 MB is left out, as are those past 4 MB in all, and Actions says so. The editor won't save a change that would put the file over that limit.
- **Wireless debugging** is on only while a command runs, unless it was on already: then it stays on. Should Tweakerz end while a command has it on, it tries to switch it off at its next start. If Android refuses, Tweakerz asks you to turn it off in Developer options. While Tweakerz runs one, other devices on the Wi-Fi can see that the device offers Wireless debugging, but only a paired key gets in.
- **After a restart,** Android can keep Wireless debugging set to on without running it. Tweakerz then switches it off and on itself, once it hasn't shown in 8 seconds, which makes its first command that much slower.
- **Monitor** holds one connection to the shell while its tab shows, with Wireless debugging on, and reads the CPU and GPU through it each second with the shell's own commands, so that it starts no program but `sleep`. Another tab, Settings, or leaving the app ends it and its connection at once, and coming back starts it again; **Try again** shows only after it failed. Some devices keep a reading from the shell, as the pressure stalls or the GPU's speed: Monitor leaves out what it can't read.
- **A command** gets no input: one that reads some, as `cat` on its own, ends at once. For display, Tweakerz keeps the end of the output, with errors after normal output, and shows at most 64K characters of it. For reads it parses, it keeps up to 4 MB per stream. One that prints nothing for 30 minutes is given up, as failed.
- **Colors:** green when Tweakerz knows a result is good, gray for what a command printed, red for a failure. Tweakerz can't tell good news from bad in what a command prints.
- The screen stays upright on a phone; on a tablet, from 600dp wide, it turns.
- The text is Roboto, asked for by its own name: a device's theme can put a font of its own under Android's default name. A device without Roboto shows its system font.
- Build output goes to `build.nosync` folders, which iCloud Drive doesn't sync.

## Credits

The icons are Google's Material Icons `backspace`, `bolt`, `cancel`, `close`, `expand_more`, `format_list_numbered`, `settings` and `undo`, and the launcher icon is drawn after `tune`, under the Apache License 2.0.

## License

Copyright (C) 2026 Stouthart. All rights reserved.

_The source code in this repository is free for personal use. However, it is NOT published under a software license. This implies - as stated in the [GitHub Docs] - that standard copyright law applies, meaning the owner retains all rights to the source code and no one may reproduce, distribute, or create derivative works from this work._

[GitHub Docs]: https://docs.github.com/en/repositories/managing-your-repositorys-settings-and-features/customizing-your-repository/licensing-a-repository
