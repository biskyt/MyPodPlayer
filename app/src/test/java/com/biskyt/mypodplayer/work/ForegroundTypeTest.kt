package com.biskyt.mypodplayer.work

import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/** Scans are mediaProcessing on Android 15 and later, and every older phone keeps its type (the owner, 2026-12-18). */
class ForegroundTypeTest {
    @Test
    fun scansAreMediaProcessingFromAndroid15AndDownloadsStayDataSync() {
        val sync = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING, Foreground.serviceType(35, processing = true))
        assertEquals(sync, Foreground.serviceType(35, processing = false))
        assertEquals(sync, Foreground.serviceType(34, processing = true))
        assertEquals(sync, Foreground.serviceType(29, processing = true))
        assertEquals(null, Foreground.serviceType(28, processing = true))
        assertEquals(null, Foreground.serviceType(26, processing = false))
    }
}
