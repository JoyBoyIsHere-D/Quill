# Quill

Quill is an offline-first Android journal in development. It supports writing, reading and editing local entries, automatic drafts, ordered moods and date selection from Calendar. Choose system, light or dark appearance from the top bar.

**Use synthetic data on isolated emulators for development.** The database is encrypted. App locking, portable backups and recovery are still pending. Uninstalling Quill, clearing its storage or losing its device key can make entries unrecoverable.

## Try the editor

1. Choose **New entry** from Journal or a day in Calendar. The date, time and optional title are editable. Select moods in order and tap a selected mood again to remove it.
2. Write a few lines. **Draft saved** means the draft has reached encrypted storage. Close the editor and use **Resume** in Journal to continue.
3. Choose **Save** to commit the entry. Open it to read, then choose **Edit**. Closing a pending edit preserves the previous saved entry. Discarding a draft requires confirmation.

## Run the Android app

Open this repository in Android Studio with JDK 17, Android SDK Platform 37 and Build Tools 36.0.0. Let Studio create the ignored `local.properties` file or set `ANDROID_HOME` to your Android SDK. Gradle downloads dependencies on the first build.

From PowerShell at the repository root, run

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleDebugAndroidTest
```

Use a fresh API 37 emulator with airplane mode enabled and Wi-Fi off. Choose that emulator explicitly in Android Studio, or substitute its serial below. Verify the AVD name before installing either APK.

```powershell
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
$serial = "emulator-5586"
& $adb -s $serial emu avd name
& $adb -s $serial install -r app/build/outputs/apk/debug/app-debug.apk
& $adb -s $serial shell am start -W -n dev.quill.journal.debug/dev.quill.journal.MainActivity
& $adb -s $serial install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
& $adb -s $serial shell am instrument -w dev.quill.journal.debug.test/androidx.test.runner.AndroidJUnitRunner
```

The release application ID is `dev.quill.journal`. Debug builds use a separate `.debug` suffix. The app requests no network permission. Device tests use synthetic data and should only run on an isolated emulator.

On a device with a secure screen lock, unlock the device immediately before launching Quill. The Android Keystore key requires recent device authentication when opening the database. A credential-free debug emulator can use a development key without that requirement. Release builds require a secure screen lock.
