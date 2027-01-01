package dev.quill.journal

import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import java.util.UUID
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class QuillAppTest {
    @get:Rule
    val app = createAndroidComposeRule<MainActivity>()

    private fun awaitText(text: String) {
        app.waitUntil(10000) { app.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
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
    fun appearancePersistsAcrossActivityRecreation() {
        awaitText("Journal")
        app.onNodeWithContentDescription("Appearance").performClick()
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
        app.onNode(hasText("Resume") and hasAnyAncestor(hasAnyDescendant(hasText(title)))).performClick()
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
        app.onNodeWithText("Discard draft").performScrollTo().performClick()
        app.onNodeWithText("Discard").performClick()
        awaitText("Edit")
        app.onNodeWithText("Test body").assertIsDisplayed()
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
        app.onNodeWithText("Discard draft").performScrollTo().performClick()
        app.onNodeWithText("Keep draft").performClick()
        app.onNodeWithText("Discard draft").performScrollTo().performClick()
        app.onNodeWithText("Discard").performClick()
        awaitText("Calendar")
        app.onNodeWithText("15").assertIsSelected()
    }
}
