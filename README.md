# Quill

Quill is an offline-first Android journal. Write and edit entries, resume drafts, browse by date, search your journal and explore writing and mood patterns. Open Settings from the top bar for appearance and screen lock authentication.

| Tab | What you can do |
|---|---|
| Journal | Read entries by month, resume drafts and start a new entry. |
| Calendar | Find days with entries and write for a selected date. |
| Search | Combine a phrase, date range and mood across all saved entries. |
| Stats | Compare years and months, then open the entries behind a month or mood. |

**Use synthetic data on isolated emulators for development.** The database is encrypted. Automatic locking on backgrounding is still pending. Uninstalling Quill, clearing its storage or losing its device key can make entries unrecoverable. Keep a verified backup and its passphrase safe.

## Try the editor

1. Choose **New entry** from Journal or a day in Calendar. The date, time and optional title are editable. Select moods in order and tap a selected mood again to remove it.
2. Write a few lines. **Draft saved** means the draft has reached encrypted storage. Close the editor and use **Resume** in Journal to continue.
3. Choose **Save** to commit the entry. Open it to read, then choose **Edit**. Closing a pending edit preserves the previous saved entry. Discarding a draft requires confirmation.

## Browse by date

In Journal and Calendar, swipe left for the next month or right for the previous month. Each swipe moves one month. Calendar keeps the selected day where possible and uses the last day of shorter months. The arrow buttons work the same way.

In Journal, tap the month heading to choose a month and year. Use the arrows to step between months or **Today** to return to the current month. Empty months link to the nearest populated months. Drafts remain available across months.

Calendar marks a single entry with a dot and multiple entries with a count. Select a day to see its entries in time order. On narrow screens and at large font sizes, a list shows the dates and counts.

## Search and explore

**Search** covers saved entries across the whole journal. Type a literal phrase from a title or body. Matching ignores case. Open **Filters** to choose a start date, an end date, a mood or **No mood**. Both dates are inclusive. Set them to the same day to search one date. **Reset** on the results screen clears the phrase and filters.

**Stats** shows saved entries, distinct writing days and the longest run of consecutive writing days. Choose a year to see monthly counts and mood frequencies within that year. Tap a month or mood row to open its entries in Search. An entry with two different moods contributes once to each mood and once to the entry total. Drafts are excluded from both tabs.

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

The first Gradle command builds the app and test APKs, runs JVM tests and checks lint. The final ADB command runs instrumentation tests on the selected emulator. These tests write synthetic entries. Check the runner output for failures.

The release application ID is `dev.quill.journal`. Debug builds use a separate `.debug` suffix. Each installation has its own storage. A release install cannot access a debug journal automatically. The app requests no network permission.

## Storage and recovery

Quill stores entries, ordered moods and drafts in an encrypted Room database. The debug build includes a limited USB import path for a specific DailyLife export format. The desktop provisioning tools are separate from this Android project. There is no general file importer yet.

In Quill 0.4.0, open **Settings → Backup and restore** to create an encrypted `.quill` file, compare a backup with your journal or restore to an empty installation. Keep your passphrase separate from the file. Quill cannot recover a forgotten passphrase. The same screen offers optional scheduled backups, reminders, plaintext TXT and JSON exports and review of converted DailyLife v1 files. See the [recovery guide and archive format](BACKUP.md) before transferring a journal.

With **Settings → Screen lock authentication** enabled, unlock the device shortly before launching Quill. To change this setting, unlock with your device credential and try again if prompted. Quill changes how the database key is protected in Android Keystore. It leaves the device screen lock and database encryption intact. With authentication off, anyone using your unlocked device can open the journal.

The database stays open while the app process is running. Switching away from Quill does not lock the journal. Keep independent copies of anything you need to recover.

## Planned work

Later milestones cover automatic locking, favorites, tags, recoverable deletion, richer statistics and encrypted attachments. The USB import cannot recover changes made in Quill. Keep an encrypted Quill backup for recovery.
