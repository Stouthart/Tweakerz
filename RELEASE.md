<!-- 1.4 - Copyright (C) 2026 Stouthart. All rights reserved. -->

# Release notes

Highlights per version, newest first. 1.4 is the version distributed.

## 1.4 - January 2027

- **Function key:** a bolt in the head, on Actions, runs the action or macro you choose for it with one tap. The first tap asks which, a long press asks again. It does what a tap on the action's row does, its confirm included, and opens its card at that row for the result.
- **Small things:** an `exit` in a measured action no longer loses the measurement. An action whose name is there twice is refused as you pick it for a macro, not when the macro runs. The editor saves once, also with a second Done on the keyboard, and says so when an action has nothing but comments, which didn't show once saved. **Pair** is back when Android took away the access to the local network. `Macros.TXT` counts as the file of macros too.

## 1.3 - December 2026

- **Monitor:** a fifth tab with the battery's temperature, level, state, current, power and voltage, and Android's throttling with how near severe it is; and the CPU and the GPU, read through the shell: the CPU's load with a gauge, each cluster's cores with their loads and speed against its top speed, the load average and the pressure stalls; the GPU's load and speed. All each second while the tab shows: one connection serves it, and it ends at once with another tab or the app going.
- **Wake locks:** a check of what kept the device awake since it was last charged, the apps' wake locks, the kernel's and the reasons it woke, the 5 longest of each, and what holds it awake now.
- **Display:** a check of the refresh rate now and at most, the peak brightness where the display gives it, and the light high brightness starts at.
- **Reset brightness curve:** an action for every device that puts adaptive brightness back on its default curve, when what it learned from the slider is too dark or too bright, after a confirm.
- **Close all:** an action that closes every app in Recents as its Close all does, except Tweakerz: each card goes, and its app with it, unless it plays music or downloads. Unlike Stop apps it stops nothing, and an app with Unrestricted battery use goes too.
- **Macros first:** Tweakerz's own cards, and a new folder's files, now start with the macros, then the actions they're made of.
- **Safer first look:** an action new in the folder shows a space other than the plain one, and a letter that shows as nothing, by its code, as it did a control character; and the editor no longer counts one holding them as seen. The folder is read up to 4 MB in all.
- **More in two checks:** **Memory hogs** says what zram holds and the room it takes; **Battery**, the capacity against new, or on a Samsung phone Samsung's own measure of it.

## 1.2 - December 2026

- **This device, quieter:** the card's name is as large as the words Memory and Storage, which keep their size; everything else on it is smaller, what's free included, so the security update's date is written out on a phone too. Its two lines sit 2dp under the name, as a line under a line; the name, Memory and Storage stand 20dp apart, as a card's parts.
- **Stopped apps leave Recents:** **Stop apps** and **Stop app** clear the cards of the apps they stop, as a swipe there does, so what they closed shows. The apps with Unrestricted battery use, which Stop apps leaves running, keep theirs, as does Tweakerz.
- **No word prediction:** the boxes on Commands, System and Properties, and those for an app's search and a setting's value, take what's typed letter by letter. Samsung Keyboard predicted and underlined the word in progress there, although each box asked it not to.
- **One column:** on all four tabs every card holds its text 20dp in from its edges, the first card's box and its line, a fragment's head and rows, and the rows of System and Properties alike; a card's parts stand 20dp apart, and the cards 16dp. A box's line sits 6dp under its text, as a gauge under its name, and a box keeps no room of its own around them, in the popups too. The boxes are the same on each device. The lines between rows are as thick on Actions as on System and Properties.
- **Popups in the middle:** on every device, One UI included, which put them at the foot. In the editor the tags stand 28dp apart, as settings do; the commands box is 15sp, as every box, and predicts nothing. A button keeps to one line, and a row of choices fits its words at a large font size, smaller down to 11sp, then cut short.
- **Results that stay:** what an action said stays in sight when its folder changed while it ran. An action runs on, and says what came of it, when the screen is made anew, as for dark mode or another font size. Commands, System and Properties say which action they wait for, as **Waiting for Compile apps…**.
- **Done when it's done:** a dropped connection counts as done for an action that confirms, as **Reboot**, only once it has begun. **Optimize** said **Done** when the connection dropped during Compile apps.
- **The pairing holds:** only adbd's refusal of the key has Tweakerz forget the pairing, not a connection that drops as it starts. The adb key is made anew only when the stored one can't be read at all, and is written whole or not at all.
- **Wireless debugging:** switched off at the next start when Tweakerz ended while a command had it on; if Android refuses, Tweakerz says so, and tries again before the next action. One that's on gets 8 seconds to show, not 3, before Tweakerz switches it off and on, which would cut a computer's session with it.
- **Recents, every user:** **Stop apps** also clears the cards of an app that's in a work profile or Secure Folder too, which it missed; **Stop app** clears its cards there as well.
- **Nothing out of sight:** an action new in the folder, or changed outside Tweakerz, shows two empty lines or more and a long run of spaces as a count, and a character that shows as nothing or turns the text around by its code. Its editor says it's new or changed. **Run** in a popup ignores a tap through another app's window over it.
- **Small things:** Commands and a row show up to 64K characters from the end of what a command printed: more froze the screen. **Undo**'s steps are kept when Android ends Tweakerz in the background. A file over 1 MB in the folder is left out, and the editor won't save a change that would make a file that big. Tweakerz's own actions as 1.0 and 1.1 wrote them into a folder run at once, not as changed outside Tweakerz. TalkBack says which actions are picked for a macro, reads a result as it comes, and calls a row's long press **Edit**.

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
