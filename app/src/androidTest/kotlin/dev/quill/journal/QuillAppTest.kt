package dev.quill.journal

import android.view.WindowManager
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.semantics.SemanticsActions
import dev.quill.journal.data.local.EncryptedStorage
import dev.quill.journal.feature.journal.JournalViewModel
import dev.quill.journal.feature.settings.BackupAction
import dev.quill.journal.feature.settings.BackupViewModel
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import java.util.UUID
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class QuillAppTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    private fun awaitText(text: String) {
        app.waitUntil(10000) { app.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun openDiscardDialog() {
        app.onNodeWithText("Discard draft").performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Keep draft")
    }

    @Test
    fun favoriteSurvivesEditingAndCanBeUndoneFromFilteredResults() {
        val term = UUID.randomUUID().toString().take(10)
        awaitText("New entry")
        app.onNodeWithText("New entry").performClick()
        app.onNodeWithContentDescription("Title (optional)").performTextInput(term)
        app.onNodeWithText("Save").performClick()
        // Drafts can fill the whole first Journal viewport on small screens.
        awaitText("Search")
        app.onNodeWithText("Search").performClick()
        app.onNodeWithText("Search titles and text").performTextInput(term)
        app.onNodeWithText("Search titles and text").performImeAction()
        val row = hasText(term) and hasClickAction() and !hasSetTextAction()
        app.waitUntil(15000) { app.onAllNodes(row).fetchSemanticsNodes().size == 1 }
        app.onNode(row).performClick()
        awaitText("Edit")
        val star = app.onNodeWithContentDescription("Favorite")
        star.assertIsOff()
        // Reject this row's first write on the synthetic test installation.
        val id = app.runOnIdle {
            ViewModelProvider(app.activity)[JournalViewModel::class.java].state.value.reader!!.content.entryId!!
        }
        val db = EncryptedStorage(app.activity.applicationContext).connectedDatabase()
        try {
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TRIGGER fail_star BEFORE UPDATE OF favorite ON entry " +
                "WHEN OLD.id = '${UUID.fromString(id)}' BEGIN SELECT RAISE(ABORT, 'test'); END")
            try {
                star.performClick()
                awaitText("Couldn’t update favorite")
                star.assertIsOff()
            } finally {
                sql.execSQL("DROP TRIGGER fail_star")
            }
        } finally {
            db.close()
        }
        app.onNodeWithText("Retry").performClick()
        awaitText("Added to favorites")
        star.assertIsOn()
        app.activityRule.scenario.recreate()
        star.assertIsOn()
        app.onNodeWithText("Edit").performClick()
        star.assertDoesNotExist()
        app.onNodeWithContentDescription("Entry text").performTextInput("Updated")
        app.onNodeWithText("Save").performClick()
        awaitText("Favorites")
        app.onNodeWithText("Favorites").performClick()
        awaitText("1 entry")
        app.onNodeWithText("Favorites").assertIsSelected()
        app.onNode(row).performClick()
        awaitText("Edit")
        star.assertIsOn().performClick()
        awaitText("Removed from favorites")
        star.assertIsOff()
        app.onNodeWithText("Undo").performClick()
        awaitText("Added to favorites")
        star.assertIsOn().performClick()
        awaitText("Removed from favorites")
        app.onNodeWithText("Close").performClick()
        awaitText("Clear Favorites filter")
        app.onNodeWithText("Clear Favorites filter").performClick()
        awaitText("1 entry")
        app.onNode(row).assertExists()
    }

    @Test
    fun searchSavedTextFilterAndExploreWritingFrequency() {
        val term = UUID.randomUUID().toString().take(10)
        awaitText("New entry")
        app.onNodeWithText("New entry").performClick()
        app.onNodeWithContentDescription("Entry text").performTextInput("Synthetic $term")
        app.onNodeWithText("Save").performClick()
        awaitText("Search")
        app.onNodeWithText("Search").performClick()
        app.onNodeWithText("Search titles and text").performTextInput(term)
        awaitText("1 entry")
        app.onNodeWithText("Filters").performClick()
        app.onNodeWithText("No mood").performClick()
        app.onNodeWithText("Done").performClick()
        awaitText("Synthetic $term")
        app.onNodeWithText("Synthetic $term").performClick()
        awaitText("Edit")
        app.onNodeWithText("Close").performClick()
        awaitText("1 entry")
        app.onNodeWithText("Stats").performClick()
        awaitText("Entries by year")
        app.onAllNodes(hasText(YearMonth.now().year.toString()))[0].performClick()
        awaitText("Entries by month")
    }

    @Test
    fun journalMonthPickerTodayAndEmptyMonthJump() {
        awaitText("Journal")
        val format = DateTimeFormatter.ofPattern("LLLL yyyy")
        val month = YearMonth.now()
        if (app.onAllNodes(hasText(month.format(format))).fetchSemanticsNodes().isEmpty() ||
            app.onAllNodes(hasText("No entries this month")).fetchSemanticsNodes().isNotEmpty()
        ) {
            app.onNodeWithText("New entry").performClick()
            app.onNodeWithContentDescription("Entry text").performTextInput("Synthetic calendar fixture")
            app.onNodeWithText("Save").performClick()
            awaitText("Journal")
            awaitText("Synthetic calendar fixture")
        }
        awaitText(month.format(format))
        app.onNodeWithText(month.format(format)).performTouchInput { swipeLeft() }
        awaitText(month.plusMonths(1).format(format))
        app.onNodeWithText(month.plusMonths(1).format(format)).performTouchInput { swipeRight() }
        awaitText(month.format(format))
        app.onNodeWithText(month.format(format)).performClick()
        app.onNodeWithContentDescription("Next year").performClick()
        app.onNodeWithText(month.month.getDisplayName(TextStyle.SHORT_STANDALONE, Locale.getDefault()))
            .performScrollTo().performClick()
        awaitText(month.plusYears(1).format(format))
        awaitText("No entries this month")
        app.onNodeWithText("Go to " + month.format(format)).performClick()
        awaitText(month.format(format))
        app.onNodeWithContentDescription("Previous month").performClick()
        awaitText(month.minusMonths(1).format(format))
        app.onNodeWithText("Today").performClick()
        awaitText(month.format(format))
    }

    @Test
    fun testUpgradeHasAuthenticationOff() {
        org.junit.Assume.assumeTrue(BuildConfig.TEST_UNLOCK_LEGACY)
        awaitText("Journal")
        app.onNodeWithContentDescription("Settings").performClick()
        val toggle = app.onNodeWithContentDescription("Screen lock authentication")
        toggle.assertIsOff()
        val secure = app.activity.getSystemService(android.app.KeyguardManager::class.java).isDeviceSecure
        toggle.performClick()
        if (secure) {
            awaitText("Opening the database requires a recent device unlock. Switching apps does not lock Quill.")
            toggle.assertIsOn()
            toggle.performClick()
            awaitText("Anyone using your unlocked phone can open Quill. Your journal stays encrypted.")
        } else {
            awaitText("Set up a screen lock and unlock the device with your PIN, pattern or password, then try again.")
        }
        toggle.assertIsOff()
    }

    @Test
    fun protectedWindowAndNavigationSurviveRecreation() {
        app.runOnIdle {
            val flags = app.activity.window.attributes.flags
            assertTrue(flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        }
        awaitText("Calendar")
        app.onNodeWithText("Calendar").performClick()
        app.onNodeWithContentDescription("Next month").performClick()
        app.onNodeWithText("15").performScrollTo().performClick()
        app.activityRule.scenario.recreate()
        app.onNodeWithText("15").assertIsSelected()
        app.onNodeWithText("Today").performScrollTo().performClick()
        app.runOnIdle { app.activity.onBackPressedDispatcher.onBackPressed() }
        app.onNodeWithText("Journal").assertIsSelected()
    }

    @Test
    fun passphraseVisibilityAndConfirmationFollowEdits() {
        awaitText("Journal")
        app.onNodeWithContentDescription("Settings").performClick()
        app.onNodeWithText("Backup and restore").performClick()
        app.runOnIdle {
            ViewModelProvider(app.activity)[BackupViewModel::class.java]
                .select(BackupAction.CREATE, Uri.parse("content://synthetic/unused"))
        }
        val fields = app.onAllNodes(hasSetTextAction())
        val toggle = app.onNodeWithText("Show passphrase")
        val create = app.onNodeWithText("Create backup")
        toggle.assertIsOff()
        fields[0].performTextReplacement("synthetic test")
        app.onNodeWithText("Passphrases do not match").assertDoesNotExist()
        fields[1].performTextReplacement("synthetic Test")
        app.onNodeWithText("Passphrases do not match").assertExists()
        create.assertIsNotEnabled()
        toggle.performScrollTo().performClick().assertIsOn()
        fields[1].performTextReplacement("synthetic test")
        app.onNodeWithText("Passphrases match").assertExists()
        create.assertIsEnabled()
        fields[0].performTextReplacement("short")
        app.onNodeWithText("Passphrases do not match").assertExists()
        fields[1].performTextReplacement("short")
        app.onNodeWithText("Passphrases match").assertExists()
        create.assertIsNotEnabled()
        toggle.performScrollTo().performClick().assertIsOff()
    }

    @Test
    fun recoverySettingsExplainEmptyRestoreAndKeepDraft() {
        val title = "Pending " + UUID.randomUUID().toString().take(6)
        awaitText("New entry")
        app.onNodeWithText("New entry").performClick()
        app.onNodeWithContentDescription("Title (optional)").performTextInput(title)
        app.onNodeWithText("Close").performClick()
        awaitText(title)
        app.onNodeWithContentDescription("Settings").performClick()
        app.onNodeWithText("Backup and restore").performClick()
        app.onNodeWithText("Create backup").assertIsDisplayed()
        app.onNodeWithText("Open backup to restore").performScrollTo().assertIsDisplayed()
        app.activityRule.scenario.recreate()
        app.onNodeWithText("Compare with journal").performScrollTo().assertIsDisplayed()
        app.onNodeWithText("Done").performScrollTo().performClick()
        awaitText(title)
        app.onNode(hasText("Resume") and hasAnySibling(hasText(title))).performClick()
        awaitText("Save")
        openDiscardDialog()
        app.onNodeWithText("Discard").performClick()
    }

    @Test
    fun appearancePersistsAcrossActivityRecreation() {
        awaitText("Journal")
        app.onNodeWithContentDescription("Settings").performClick()
        for (choice in listOf("Dark", "Light", "Follow system")) {
            app.onNodeWithText(choice).performScrollTo().performClick()
            app.waitUntil(5000) {
                app.onAllNodes(hasText(choice) and isSelected()).fetchSemanticsNodes().isNotEmpty()
            }
            app.onNodeWithText(choice).assertIsSelected()
            app.activityRule.scenario.recreate()
            app.waitForIdle()
            app.onNodeWithText(choice).assertIsSelected()
        }
        app.onNodeWithText("Done").performClick()
    }

    @Test
    fun writeResumeSaveAndDiscardAnEdit() {
        val title = "Synthetic " + UUID.randomUUID().toString().take(6)
        awaitText("New entry")
        app.onNodeWithText("New entry").performClick()
        app.onNodeWithContentDescription("Title (optional)").performTextInput(title)
        app.onNodeWithContentDescription("Entry text").performTextInput("Test body")
        app.onNodeWithText("Add moods").performScrollTo().performClick()
        app.onNodeWithContentDescription("😊").performClick()
        app.onNodeWithContentDescription("😌").performClick()
        app.onNodeWithText("Done").performClick()
        awaitText("Draft saved")
        app.activityRule.scenario.recreate()
        app.onNodeWithText("Close").performClick()
        awaitText("Resume")
        app.onNode(hasText("Resume") and hasAnySibling(hasText(title))).performClick()
        awaitText("Save")
        app.onNodeWithContentDescription("Mood 2, 😌").assertExists()
        app.onNodeWithText("Save").performClick()
        awaitText("Journal")
        // A draft preview can still have the same title while Room refreshes the timeline.
        val savedRow = hasText(title) and hasClickAction()
        app.waitUntil(15000) { app.onAllNodes(savedRow).fetchSemanticsNodes().size == 1 }
        app.onNode(savedRow).performClick()
        awaitText("Edit")
        app.onNodeWithText("Test body").assertIsDisplayed()
        app.onNodeWithText("Edit").performClick()
        awaitText("Save")
        app.onNodeWithContentDescription("Entry text").performTextInput("altered")
        openDiscardDialog()
        app.onNodeWithText("Discard").performClick()
        awaitText("Edit")
        app.onNodeWithText("Test body").assertIsDisplayed()
    }

    @Test
    fun calendarSwipesRetainSelectedDay() {
        awaitText("Calendar")
        app.onNodeWithText("Calendar").performClick()
        val format = DateTimeFormatter.ofPattern("LLLL yyyy")
        val month = YearMonth.now()
        app.onNodeWithText("15").performScrollTo().performClick()
        app.onNodeWithText(month.format(format)).performTouchInput { swipeRight() }
        awaitText(month.minusMonths(1).format(format))
        app.onNodeWithText("15").assertIsSelected()
        app.onNodeWithText(month.minusMonths(1).format(format)).performTouchInput { swipeLeft() }
        awaitText(month.format(format))
        app.onNodeWithText("15").assertIsSelected()
    }

    @Test
    fun calendarEntryUsesSelectedDayAndDiscardRequiresConfirmation() {
        awaitText("Calendar")
        app.onNodeWithText("Calendar").performClick()
        app.onNodeWithContentDescription("Previous month").performClick()
        app.onNodeWithText("15").performScrollTo().performClick()
        app.onNodeWithText("New entry").performScrollTo().performClick()
        val expected = java.time.LocalDate.now().minusMonths(1).withDayOfMonth(15)
            .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))
        app.onNodeWithText(expected).assertIsDisplayed()
        app.onNodeWithContentDescription("Change time").performClick()
        app.onNodeWithText("Done").performClick()
        app.onNodeWithContentDescription("Entry text").performTextInput("Synthetic date test")
        openDiscardDialog()
        app.onNodeWithText("Keep draft").performClick()
        openDiscardDialog()
        app.onNodeWithText("Discard").performClick()
        awaitText("Calendar")
        app.onNodeWithText("15").assertIsSelected()
    }
}
