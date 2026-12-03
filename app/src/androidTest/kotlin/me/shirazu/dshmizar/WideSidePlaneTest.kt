package me.shirazu.dshmizar

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onFirst
import androidx.compose.runtime.mutableStateOf
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.shirazu.dshmizar.ui.MizarTheme
import me.shirazu.dshmizar.ui.shell.WideSidePlane
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The wide side plane's three pages.
 *
 * The plane itself is ordinary Compose: no connection, no view model, just a UiState.
 * That makes it cheap to pin the part a phone cannot show without a tablet.
 */
@RunWith(AndroidJUnit4::class)
class WideSidePlaneTest {

    @get:Rule
    val rule = createComposeRule()

    private fun text(id: Int): String =
        ApplicationProvider.getApplicationContext<Context>().getString(id)

    @Test
    fun thePlaneOffersTurnsSubagentsAndSessionInfo() {
        var titlesAsked = false
        val state = mutableStateOf(UiState(selectedSessionId = "parent"))
        rule.setContent {
            MizarTheme {
                WideSidePlane(
                    state = state.value,
                    preview = me.shirazu.dshmizar.FilePreviewUiState(),
                    onScreen = emptySet(),
                    onPick = {},
                    onLoadSubagentTitles = { titlesAsked = true },
                )
            }
        }
        // The page content may repeat a label ("轮次" heads the turns page too), so
        // these assert that each switcher segment exists rather than that the string
        // is unique on screen.
        rule.onAllNodesWithText(text(R.string.side_page_turns)).onFirst().assertExists()
        rule.onAllNodesWithText(text(R.string.side_page_subagents)).onFirst().assertExists()
        rule.onAllNodesWithText(text(R.string.side_page_session_info)).onFirst().assertExists()

        rule.onAllNodesWithText(text(R.string.side_page_session_info)).onFirst().performClick()
        // A selected id with no loaded metadata is still a selected session. Its cards
        // show Unknown values instead of claiming that nothing is selected.
        rule.onNodeWithText(text(R.string.session_info_environment)).assertExists()
        rule.onNodeWithText(text(R.string.session_info_context)).assertExists()
        rule.onNodeWithText(text(R.string.session_info_usage)).assertExists()

        rule.runOnIdle {
            state.value = state.value.copy(selectedSessionId = null)
        }
        rule.onAllNodesWithText(text(R.string.session_info_no_session)).onFirst().assertExists()

        rule.onAllNodesWithText(text(R.string.side_page_subagents)).onFirst().performClick()
        rule.onNodeWithText(text(R.string.subagents_empty)).assertExists()
    }
}
