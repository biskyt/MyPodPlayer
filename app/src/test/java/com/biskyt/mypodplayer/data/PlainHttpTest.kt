package com.biskyt.mypodplayer.data

import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import com.biskyt.mypodplayer.PodApp
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlainHttpTest {
    /** The BBC's podcasts give their audio over plain http: the lab's download of one failed without this. */
    @Test
    fun plainHttpIsAllowed() {
        val app = ApplicationProvider.getApplicationContext<PodApp>()
        assertTrue(app.applicationInfo.flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC != 0)
    }
}
