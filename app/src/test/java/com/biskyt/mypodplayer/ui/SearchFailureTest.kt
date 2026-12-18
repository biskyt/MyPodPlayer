package com.biskyt.mypodplayer.ui

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Discover's search: a real failure is shown, but the stop of an old search as the user types on is not one. */
class SearchFailureTest {
    @Test
    fun aCancellationIsNotShownAsAFailedSearch() = runBlocking {
        assertEquals("No network", failureOf<Int> { throw IOException("No network") }.exceptionOrNull()?.message)
        assertEquals(3, failureOf { 3 }.getOrNull())
        // Before 1.1.3, this became "The search did not work: The coroutine scope left the composition".
        val stopped = runCatching { failureOf<Int> { throw CancellationException("The coroutine scope left the composition") } }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
    }
}
