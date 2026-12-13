package com.biskyt.mypodplayer.core.ads

/**
 * Says what a host does with an episode, from the file sizes that it gave: some with the app's request, and some with
 * the download tool's request ("Ask the provider not to insert ads"). A host that puts adverts into the file gives a
 * different file, and so a different size, for each request. Each request goes on a new connection: on the same
 * connection, hosts gave the same copy again (2026-12-13).
 */
object AdInsertionCheck {
    enum class Verdict {
        /** The app's request gets inserted adverts. The other request gets the same smaller file each time: the app can block them. */
        BLOCKED,

        /** Both requests get inserted adverts. */
        INSERTED_BOTH_WAYS,

        /** The sizes do not change: the host inserted no adverts in these requests. */
        NONE_FOUND,

        /** The host gave no sizes. */
        UNKNOWN;

        /** The ad insertion choice to suggest: asking works, else a compare finds the adverts, else none is needed. */
        val best: AdSettings.Insertion? get() = when (this) {
            BLOCKED -> AdSettings.Insertion.ASK
            INSERTED_BOTH_WAYS -> AdSettings.Insertion.DETECT
            NONE_FOUND -> AdSettings.Insertion.OFF
            UNKNOWN -> null
        }
    }

    /** A size of 0 is a request that failed: the verdict comes from the others. */
    fun verdict(app: List<Long>, withoutAds: List<Long>): Verdict {
        val appSizes = app.filter { it > 0 }
        val withoutAdsSizes = withoutAds.filter { it > 0 }
        if (appSizes.size < 2) return Verdict.UNKNOWN
        // The host refused every request without adverts: a compare of the app's requests is the only way.
        if (withoutAdsSizes.isEmpty()) return if (appSizes.distinct().size > 1) Verdict.INSERTED_BOTH_WAYS else Verdict.NONE_FOUND
        val withoutAdsSteady = withoutAdsSizes.distinct().size == 1
        val appSteady = appSizes.distinct().size == 1
        return when {
            // Only a changing size shows inserted adverts: a steady, smaller file is another file, not one without adverts.
            !appSteady && withoutAdsSteady && withoutAdsSizes[0] < appSizes.min() -> Verdict.BLOCKED
            !withoutAdsSteady -> Verdict.INSERTED_BOTH_WAYS
            // Neither size changes: no inserted adverts, also when the host sends another file to each request.
            appSteady -> Verdict.NONE_FOUND
            // The app's request varies, and the steady file of the other request is no smaller: it has adverts too.
            else -> Verdict.INSERTED_BOTH_WAYS
        }
    }
}
