<!-- 1.0 - Copyright (C) 2026 Stouthart. All rights reserved. -->

# Release notes

Highlights per version, newest first. 1.0 is the version distributed.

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
