<!-- 1.1 - Copyright (C) 2026 Stouthart. All rights reserved. -->

# Release notes

Highlights per version, newest first. 1.1 is the version distributed.

## 1.1 - December 2026

- **Properties:** a tab of every system property the shell may read, to search, change or add, by `setprop`. Android keeps most to itself, such as the `ro.` ones once set, and its refusal shows in red.
- **Undo, a change at a time:** on System and on Properties alike, each list with its own steps. A property added goes back to empty, as it can't be deleted; a step Android refuses says why.
- **Find changes is gone:** it compared the settings before and after leaving Tweakerz, and switching apps made that unreliable.
- **BT Audio:** a check of what plays and how it reaches the headphones: the app, its rate and depth, resampled or not, cut to 16 bits or not, the effects on it, underruns and gain, and a relay where one plays it on; the headphones and their codec, with its rate, depth, bit rate and quality where the phone encodes in software; the Bluetooth stream awake or asleep; and the direct output to Bluetooth, how high it goes, whether it takes one app at a time and which app holds it, or that `audio.offload.disable` keeps all apps off it.
- **Crashes:** a check of the crashes and app-not-responding reports Android kept since the last restart, and the last 5 it kept, each with its time, its app and its error: an ANR's subject, a native crash's abort message or signal, or the first line of a crash's stack trace. Device health keeps to updates, rollbacks and the freezer.
- **App log:** the last 100 lines an app logged, from its processes that ended too, among the actions on one app.
- **Cards in order:** the actions, the macros made of them, the actions on one app, then the checks. **App info** joins the actions on one app. The checks go from the system to what it runs on to its connections. A new folder gets the files numbered for that order.
- **This device:** Actions' first card names it in blue, with its model, chip and address on Wi-Fi, Android's version, name and security update, its date written out where there's room and short on a phone, and how long it has been up. The gauges are green, and red from 90% as before.
- **The head names the page:** the tab's after the app's name in green where the screen has room, as a tablet upright; on a phone the app's name alone, as the tabs show the page. Settings follows the app's name where it fits whole, else stands alone. The icon has its rounded corners; on Settings a tap on it goes back.
- **Save as macro** sits on frosted glass over the page's foot, as the head does over its top. The rings to pick actions with are smaller.
- **Small things:** the tabs scroll sideways where the screen has no room for them, as with a large font. With no actions to show, or a folder it can't read, Actions says why with **Choose folder** under it. One-sentence notes end without a dot. **Stop app** force-stops the app, so its media controls, alarms and jobs end too, until it's opened again; **Stop apps** still keeps theirs.
- **Leaner scripts:** App info, Device health, Memory hogs, Temperatures, Battery and the Wi-Fi check each read a dump with one `awk`, not a chain of small tools: App info starts 5 processes instead of 26, the Wi-Fi check 6 instead of 21. The actions call Android's `cmd` directly, not through the `pm` and `am` scripts. The Wi-Fi check reads Wi-Fi's status while it pings the router, and says when there's no network; Device health reads the freezer from its own small dump, not the whole of Activity Manager's; Battery calls a health it doesn't know unknown; Memory hogs gives a busy device 30 seconds to measure, and says so when it can't.

## 1.0 - December 2026

- **The shell, without a computer:** Tweakerz pairs once with the device's own Wireless debugging, by the six-digit code typed in a small window beside Settings, and from then on runs each command as adb's shell, over an encrypted connection to the device itself.
- **Wireless debugging only while needed:** switched on for a command and off after, unless it was on already. When a restart leaves it on in name only, Tweakerz switches it off and on itself.
- **Actions as text:** each `.txt` file in a folder of your choice is a card of actions, with a line `## Name: what it does` over each one's commands. Tags measure the memory or storage freed, ask before running, or ask for an app first; a `# Model:` line keeps a file to some devices. A long press edits or deletes an action; one that's new in the folder, or changed outside Tweakerz, in its name, tags or commands, shows itself before its first run.
- **Ready to use:** Stop apps, Compact memory, Clear caches, Clean up ART, Compile apps, Trim storage and Reboot; seven actions on one app, to stop, clear, compile, keep from the background or disable it; six checks that only read, as Device health, Temperatures and Wi-Fi check.
- **Macros:** pick actions in the order they should run, and save them as one. Boost, Clear and Optimize come with it. A macro stops at the first action that fails.
- **Memory and storage at a glance:** what's free, and a gauge for what's in use, read every 5 seconds and red from 90%.
- **Commands of your own:** what a command printed and its exit code, and **Save** to keep one that went well as an action.
- **Every system setting:** global, secure and system, to search, change or add. **Find changes** shows what a change in Settings changed underneath, settings, system properties and feature flags alike, and **Undo** puts back a change, made in Tweakerz or found, step by step.
- **Results in color:** green when Tweakerz knows it went well, as **Freed 312 MB**, gray for what a command printed, red for a failure.
- **Kept to the device:** nothing leaves it. The adb key is made on the device, encrypted with a key in Android's keystore, and left out of backups.
- **Small:** about 187 KB, no libraries, no service in the background, no analytics.
