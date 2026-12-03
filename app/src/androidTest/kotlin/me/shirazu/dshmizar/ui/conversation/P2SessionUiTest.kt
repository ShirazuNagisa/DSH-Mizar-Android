package me.shirazu.dshmizar.ui.conversation

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import me.shirazu.dshmizar.FilePreviewKind
import me.shirazu.dshmizar.FilePreviewUiState
import me.shirazu.dshmizar.Phase
import me.shirazu.dshmizar.R
import me.shirazu.dshmizar.UiState
import me.shirazu.dshmizar.ui.MizarTheme
import me.shirazu.dshmizar.ui.shell.WideSidePlane
import me.shirazu.mizar.kit.ConversationItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * AVD acceptance for the P2 session surface. These tests use real Compose layout,
 * system semantics and the modal sheet host; they do not need Firebase or a host.
 */
@RunWith(AndroidJUnit4::class)
class P2SessionUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private fun text(id: Int): String = context.getString(id)

    @Test
    fun sessionInfoPageShowsTheThreeCardsAndExplicitUnknowns() {
        rule.setContent {
            MizarTheme {
                WideSidePlane(
                    state = UiState(
                        phase = Phase.READY,
                        selectedSessionId = "session-a",
                        sessions = emptyList(),
                    ),
                    preview = FilePreviewUiState(),
                    onScreen = emptySet(),
                    onPick = {},
                )
            }
        }

        rule.onAllNodesWithText(text(R.string.side_page_session_info)).onFirst().performClick()
        rule.onNodeWithText(text(R.string.session_info_environment)).assertExists()
        rule.onNodeWithText(text(R.string.session_info_context)).assertExists()
        rule.onNodeWithText(text(R.string.session_info_usage)).assertExists()
        rule.onAllNodesWithText(text(R.string.session_info_unknown)).onFirst().assertExists()
    }

    @Test
    fun previewSheetKeepsHeaderActionsAndTextContentAddressable() {
        val source = File(context.cacheDir, "p2-preview-test.txt").apply {
            writeText("# Preview\n\nBody")
        }
        var closed = false
        rule.setContent {
            MizarTheme {
                FilePreviewSheet(
                    preview = FilePreviewUiState(
                        open = true,
                        sessionId = "session-a",
                        path = "docs/notes.txt",
                        name = "notes.txt",
                        kind = FilePreviewKind.TEXT,
                        text = source.readText(),
                        sourceFile = source,
                        byteSize = source.length(),
                    ),
                    onDismiss = { closed = true },
                    onRetry = {},
                    onShare = {},
                    onLoadPdfPage = {},
                )
            }
        }

        rule.onNodeWithText("notes.txt").assertExists()
        rule.onNodeWithContentDescription(text(R.string.file_preview_share)).assertExists()
        rule.onNodeWithContentDescription(text(R.string.file_preview_close)).performClick()
        assertTrue(closed)
    }

    @Test
    fun userPromptLongPressOffersTheConfirmedFourActionsAndEditsTheDraft() {
        var edited: String? = null
        rule.setContent {
            MizarTheme {
                ConversationItemView(
                    item = ConversationItem.Message(
                        id = "prompt",
                        role = ConversationItem.Role.USER,
                        text = "Review this change",
                        atMillis = null,
                    ),
                    isLastPrompt = true,
                    onCopy = {},
                    onEditPrompt = { edited = it },
                )
            }
        }

        rule.onNodeWithText("Review this change").performTouchInput { longClick() }
        rule.onNodeWithText(text(R.string.message_copy)).assertExists()
        rule.onNodeWithText(text(R.string.message_edit)).assertExists()
        rule.onNodeWithText(text(R.string.message_select)).assertExists()
        rule.onNodeWithText(text(R.string.message_share)).assertExists()
        rule.onNodeWithText(text(R.string.message_edit)).performClick()
        assertEquals("Review this change", edited)
    }
}
