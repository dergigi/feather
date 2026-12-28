package org.dergigi.feather

import android.content.res.AssetManager
import android.util.LruCache
import com.vitorpamplona.quartz.nip01Core.core.Event
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.dergigi.feather.nspam.NSpamModel

/** One cancellable worker, independent of database locks and first paint. Only use
 * verified replies already retained by the reader. Never fetch an author's history. */
internal class NSpamFilter(assets: AssetManager) {
    private val model by lazy {
        try { NSpamModel(assets) }
        catch (failure: Exception) {
            android.util.Log.w("NSpam", "Could not load reply classifier", failure)
            null
        }
    }
    private data class Score(val ids: List<String>, val probability: Float)
    private val scores = LruCache<String, Score>(1536)
    private val flagged = MutableStateFlow<Set<String>>(emptySet())
    val ids = flagged.asStateFlow()

    private data class Window(
        val owner: String?, val follows: Set<String>, val deleted: Set<String>,
        val thread: List<Event>, val inbox: List<Event>, val showInbox: Boolean
    )

    suspend fun watch(state: StateFlow<FeedState>, foreground: StateFlow<Boolean>,
        notifications: StateFlow<Boolean>, refreshThread: () -> Unit) {
        var previousFollows = state.value.followedAccounts
        combine(state, foreground, notifications) { s, active, inbox ->
            if (!active || (!inbox && s.threadId == null)) null
            else Window(s.publicKey, s.followedAccounts, s.deletedNotes, s.threadNotes,
                s.notifications.takeIf { s.notificationsFor == s.publicKey }.orEmpty(), inbox)
        }.distinctUntilChanged().collectLatest { window ->
            if (window == null) return@collectLatest
            val result = try { classify(window) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                android.util.Log.w("NSpam", "Skipping reply classification", e)
                emptySet()
            }
            currentCoroutineContext().ensureActive()
            val old = flagged.value
            flagged.value = result
            val followsChanged = previousFollows != window.follows
            previousFollows = window.follows
            if (window.thread.isNotEmpty() && (followsChanged || window.thread.any { (it.id in old) != (it.id in result) })) {
                refreshThread()
            }
        }
    }

    private suspend fun classify(window: Window): Set<String> {
        val targets = if (window.showInbox) window.thread + window.inbox else window.thread
        val authors = targets.asSequence().filter { it.kind == 1 }.map { it.pubKey }
            .filter { it != window.owner && it !in window.follows }.toSet()
        if (authors.isEmpty()) return emptySet()
        val replies = (window.thread.asSequence() + window.inbox.asSequence())
            .filter { it.kind == 1 && it.pubKey in authors && it.id !in window.deleted }
            .filter { it.content.length in 1..4096 && it.tags.size <= 128 && ThreadRelations.parent(it) != null }
            .distinctBy { it.id }.groupBy { it.pubKey }
        if (replies.isEmpty()) return emptySet()
        val classifier = model ?: return emptySet()
        val result = mutableSetOf<String>()
        for ((author, events) in replies) {
            currentCoroutineContext().ensureActive()
            val sample = events.sortedWith(compareByDescending<Event> { it.createdAt }.thenBy { it.id }).take(10)
            val ids = sample.map { it.id }
            val score = scores.get(author)?.takeIf { it.ids == ids }
                ?: Score(ids, classifier.score(sample)).also { scores.put(author, it) }
            if (score.probability >= 0.7f) events.mapTo(result) { it.id }
        }
        return result
    }
}
