package org.dergigi.feather

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vitorpamplona.quartz.nip01Core.core.Event

internal data class DetailPerson(val pubkey: String?, val amount: String? = null)
internal data class DetailReaction(val sample: Event, val people: List<DetailPerson>)
internal data class NoteDetails(val reposts: List<DetailPerson> = emptyList(), val reactions: List<DetailReaction> = emptyList(),
    val zaps: List<DetailPerson> = emptyList(), val profiles: Map<String, Profile> = emptyMap(), val relays: List<String> = emptyList())

@Composable
internal fun NoteDetailsPanel(note: Event, state: FeedState, onReference: (NostrContent.Reference) -> Unit) {
    val context = LocalContext.current
    val repository = (context.applicationContext as FeatherApplication).repository
    val stream = remember(note.id, repository) { repository.noteDetails(note) }
    val details by stream.collectAsState(initial = null)
    val data = details
    val declaredClient = remember(note.id) {
        note.tags.firstNotNullOfOrNull { tag ->
            if (tag.firstOrNull() == "client") tag.getOrNull(1)?.take(128)?.trim()?.takeIf { it.isNotBlank() } else null
        }
    }
    val desktop = declaredClient.equals("Feather Desktop", ignoreCase = true)
    val client = if (desktop) "Feather Desktop" else declaredClient
    val icon = remember(client) { clientIcon(client) }
    val clientGrayscale = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) }) }
    val clipboard = LocalClipboardManager.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .65f)
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        ZapSplitRow(note) { onReference(NostrContent.Reference(it, profile = true)) }
        if (data == null) Box(Modifier.fillMaxWidth().height(32.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.dp, color = muted)
        } else {
            @Composable fun people(items: List<DetailPerson>, icon: @Composable () -> Unit) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon() }
                    LazyRow(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        items(items, key = { it.pubkey ?: "anonymous" }) { person ->
                            val profile = state.profiles[person.pubkey] ?: data.profiles[person.pubkey]
                            val name = profile?.name ?: person.pubkey?.let(FeatherRepository::shortKey)
                                ?: stringResource(R.string.ui_anonymous_zap)
                            val label = if (person.amount == null) name else "$name · ${person.amount} sats"
                            Column(Modifier.widthIn(min = 34.dp).heightIn(min = 34.dp).semantics { contentDescription = label }
                                .then(if (person.pubkey != null) Modifier.clickable(onClickLabel = label) {
                                    onReference(NostrContent.Reference(person.pubkey, profile = true))
                                } else Modifier), horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center) {
                                if (person.pubkey != null) Avatar(name, size = 28, picture = profile?.picture)
                                else Icon(Icons.Default.Person, label, Modifier.size(28.dp), tint = muted)
                                person.amount?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = muted,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp)) }
                            }
                        }
                    }
                }
            }
            if (data.reposts.isNotEmpty()) people(data.reposts) {
                Icon(painterResource(R.drawable.repost), stringResource(R.string.ui_note_reposts), Modifier.size(16.dp), tint = muted)
            }
            data.reactions.forEach { reaction -> people(reaction.people) {
                val choice = reactionChoice(reaction.sample)
                when {
                    choice?.image != null -> RemoteImage(choice.image, Modifier.size(18.dp), choice.content, crop = false)
                    else -> Text(if (reaction.sample.content.isBlank() || reaction.sample.content == "+") "🧡" else reaction.sample.content.take(12),
                        style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
            } }
            if (data.zaps.isNotEmpty()) people(data.zaps) {
                Icon(painterResource(R.drawable.zap), stringResource(R.string.ui_note_zaps), Modifier.size(16.dp), tint = muted)
            }
            if (client == null && zapSplits(note).isEmpty() && data.reposts.isEmpty() && data.reactions.isEmpty() && data.zaps.isEmpty() && data.relays.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.people), stringResource(R.string.ui_no_note_details), Modifier.size(18.dp), tint = muted)
                }
            }
        }
        val relays = data?.relays.orEmpty()
        if (relays.isNotEmpty() || client != null) BoxWithConstraints(Modifier.fillMaxWidth()) {
            val clientMaxWidth = maxWidth * (if (desktop) .75f else .45f)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (relays.isNotEmpty()) Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.storage), stringResource(R.string.ui_seen_on_relays),
                            Modifier.size(16.dp), tint = muted)
                    }
                    LazyRow(Modifier.weight(1f).padding(start = 4.dp)) {
                        items(relays, key = { it }) { relay ->
                            Text(relay.removePrefix("wss://").removePrefix("ws://").trimEnd('/'),
                                style = MaterialTheme.typography.labelSmall, color = muted, maxLines = 1,
                                modifier = Modifier.clickable(onClickLabel = relay) { clipboard.setText(AnnotatedString(relay)) }
                                    .padding(end = 12.dp, top = 4.dp, bottom = 4.dp))
                        }
                    }
                } else Spacer(Modifier.weight(1f))
                if (client != null) Row(Modifier.widthIn(max = clientMaxWidth).padding(start = 8.dp)
                    .then(if (icon != null) Modifier.clickable(onClickLabel = stringResource(R.string.ui_open_client, client)) {
                        val app = icon.appReference()
                        if (app != null) onReference(app) else context.openWebLink(icon.website)
                    } else Modifier), verticalAlignment = Alignment.CenterVertically) {
                    Text(client, style = MaterialTheme.typography.labelSmall, color = muted,
                        maxLines = if (desktop) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).padding(end = 4.dp, top = 4.dp, bottom = 4.dp))
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        if (icon != null) Image(painterResource(icon.drawable), stringResource(R.string.ui_posted_from_client),
                            modifier = Modifier.size(16.dp).alpha(if (icon.monochrome) 1f else .65f),
                            colorFilter = if (icon.monochrome) ColorFilter.tint(muted) else clientGrayscale)
                        else Icon(painterResource(R.drawable.apps), stringResource(R.string.ui_posted_from_client),
                            Modifier.size(16.dp), tint = muted)
                    }
                }
            }
        }
    }
}
