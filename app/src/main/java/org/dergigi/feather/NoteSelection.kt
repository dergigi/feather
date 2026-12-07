package org.dergigi.feather

import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuData
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuDropdownProvider
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.vitorpamplona.quartz.nip01Core.core.Event

internal val LocalSelectionReply = staticCompositionLocalOf<(Event, String) -> Unit> { { _, _ -> } }
internal val LocalSelectionMute = staticCompositionLocalOf<((String) -> Boolean)?> { null }
private data object MuteSelectionAction
private data object TranslateSelectionAction
private data object ReplySelectionAction

/** Keep the platform toolbar and callbacks, but give Reply its first available action slot. */
private class ReplyFirstMenuProvider(private val delegate: TextContextMenuProvider) : TextContextMenuProvider {
    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        delegate.showTextContextMenu(object : TextContextMenuDataProvider by dataProvider {
            override fun data(): TextContextMenuData {
                val data = dataProvider.data()
                val reply = data.components.firstOrNull { it.key == ReplySelectionAction } ?: return data
                return TextContextMenuData(listOf(reply) + data.components.filterNot { it.key == ReplySelectionAction })
            }
        })
    }
}

/** Keep the platform's selection actions alongside Feather's note actions. */
@Composable
internal fun NoteSelection(note: Event, content: @Composable () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    key(note.id) {
        val selection = rememberSelectionState()
        fun selectedMutePhrase(): String? {
            val parts = selection.selectedTexts
            val length = parts.sumOf { it.length.toLong() } + parts.size - 1
            if (length !in 1L..MAX_MUTED_WORD_LENGTH.toLong()) return null
            val phrase = normalizeMutedWord(parts.joinToString("\n") { it.text })
            // Generated link labels and translations can differ from the text Feather filters.
            return phrase.takeIf { it.isNotEmpty() && it.length <= MAX_MUTED_WORD_LENGTH && note.containsMutePhrase(it) }
        }
        val reply = LocalSelectionReply.current
        val replyLabel = stringResource(R.string.ui_reply)
        val mute = LocalSelectionMute.current
        val muteLabel = stringResource(R.string.ui_mute_selection)
        val translations = LocalTranslations.current
        val translateLabel = stringResource(R.string.ui_translate)
        val shorterTranslation = stringResource(R.string.ui_translate_shorter)
        val shorterQuote = stringResource(R.string.ui_shorter_quote)
        val toolbar = LocalTextContextMenuToolbarProvider.current
        val dropdown = LocalTextContextMenuDropdownProvider.current
        val replyFirstToolbar = remember(toolbar) { toolbar?.let(::ReplyFirstMenuProvider) }
        val replyFirstDropdown = remember(dropdown) { dropdown?.let(::ReplyFirstMenuProvider) }
        CompositionLocalProvider(LocalTextContextMenuToolbarProvider provides replyFirstToolbar,
            LocalTextContextMenuDropdownProvider provides replyFirstDropdown) {
        SelectionContainer(state = selection, modifier = Modifier.appendTextContextMenuComponents {
            if (selection.selectedTexts.any { it.text.isNotBlank() }) {
                if (translations != null && translations.pending == null) item(TranslateSelectionAction, translateLabel, R.drawable.translate) {
                    val parts = selection.selectedTexts
                    if (parts.sumOf { it.length.toLong() } + (parts.size - 1).coerceAtLeast(0) > 20_000) {
                        AppMessages.notify(context, shorterTranslation)
                    } else {
                        val text = parts.joinToString("\n") { it.text }
                        close()
                        selection.clear()
                        translations.translate(note, text)
                    }
                }
                if (mute != null && note.kind in readableKinds && selectedMutePhrase() != null) {
                    item(MuteSelectionAction, muteLabel, R.drawable.muted_words) {
                        val phrase = selectedMutePhrase() ?: return@item
                        if (mute(phrase)) {
                            close()
                            selection.clear()
                        }
                    }
                }
                item(ReplySelectionAction, replyLabel, R.drawable.reply) {
                    // Bound the copy before joining potentially large article selections on main.
                    val parts = selection.selectedTexts
                    val length = parts.sumOf { it.length.toLong() } + (parts.size - 1).coerceAtLeast(0)
                    if (length > 8000) {
                        AppMessages.notify(context, shorterQuote)
                        return@item
                    }
                    val text = parts.joinToString("\n") { it.text }
                    if (text.isNotBlank()) {
                        close()
                        selection.clear()
                        reply(note, text)
                    }
                }
            }
        }, content = content)
        }
    }
}
