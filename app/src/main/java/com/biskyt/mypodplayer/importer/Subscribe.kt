package com.biskyt.mypodplayer.importer

import com.biskyt.mypodplayer.AppContainer
import com.biskyt.mypodplayer.core.feed.Opml
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * Subscribes to many feeds, [PARALLEL] at a time. Gives the app's show id for each key that worked, and the titles of
 * the feeds that could not be read.
 */
internal suspend fun subscribeAll(
    container: AppContainer,
    feeds: List<Pair<Long, Opml.Entry>>,
    addNewest: Boolean,
    onShow: (String) -> Unit,
): Pair<Map<Long, Long>, List<String>> {
    val limit = Semaphore(PARALLEL)
    val results = coroutineScope {
        feeds.map { (key, entry) ->
            async {
                limit.withPermit {
                    onShow(entry.title)
                    Triple(key, entry.title, runCatching { container.feeds.subscribe(entry.feedUrl, addNewest) })
                }
            }
        }.awaitAll()
    }
    val ids = results.mapNotNull { (key, _, result) -> result.getOrNull()?.let { key to it } }.toMap()
    val failed = results.filter { it.third.isFailure }.map { it.second }
    return ids to failed
}

private const val PARALLEL = 4
