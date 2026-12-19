# SMS Hub

An Android SMS app with two sections:

- **Conversations**: all your chats (SMS, plus picture and group MMS).
- **OTP**: one-time passwords with a Copy button, deleted automatically 24 hours after they arrive.

It also auto-forwards matching messages (for example Pluxee/Sodexo OTPs) to another number.

## Install
Download the APK from the [latest release](../../releases/latest). Setup steps are in [SETUP.md](SETUP.md).

## Updates
The app checks this repository's latest GitHub release once a day (and from Settings > Check for updates).
If the release tag (for example `v2.2`) is newer than the installed version, it downloads the attached `.apk`
and asks Android to install it.

To publish an update:
1. Raise `versionCode` and `versionName` in `app/build.gradle`.
2. Build with `gradle assembleRelease` using the same signing key as before (`app-signing.jks`, kept out of this repo).
3. Create a GitHub release tagged `v<versionName>` and attach the APK.

## Build
Plain Java, no AndroidX. Android SDK 35, min SDK 24, Android Gradle Plugin 8.7.3.
Set `sdk.dir` in `local.properties`, then run `gradle assembleRelease`.
