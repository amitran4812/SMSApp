# SMS

An Android SMS app with these main sections:

- **Conversations**: all your chats (SMS, plus picture and group MMS).
- **OTP**: one-time passwords with a Copy button, deleted automatically 24 hours after they arrive.
- **Transactions**: bank credits and debits read from SMS, plus cash or offline payments you add yourself.

It also auto-forwards matching messages (for example Pluxee/Sodexo OTPs) to another number.

## Install
Download the newest APK from [`releases/`](releases). Setup steps are in [SETUP.md](SETUP.md).

## Updates
The app reads [`update.json`](update.json) from this repository once a day (and from Settings > Check for updates).
If its `version` is newer than the installed one, it downloads the APK it points to (kept in [`releases/`](releases))
and asks Android to install it. If `update.json` is missing, it falls back to the latest GitHub release.

To publish an update:
1. Raise `versionCode` and `versionName` in `app/build.gradle`.
2. Build with `gradle assembleRelease` using the same signing key as before (`app-signing.jks`, kept out of this repo).
3. Add the APK to `releases/` and update `version`, `apk`, `size` and `notes` in `update.json`.

## Build
Plain Java, no AndroidX. Android SDK 35, min SDK 24, Android Gradle Plugin 8.7.3.
Set `sdk.dir` in `local.properties`, then run `gradle assembleRelease`.
