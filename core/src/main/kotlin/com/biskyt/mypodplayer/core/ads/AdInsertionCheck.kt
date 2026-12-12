package com.biskyt.mypodplayer.core.ads

/**
 * Says what a host does with an episode, from the file sizes that it gave: two with the app's request, and two with
 * the download tool's request ("Request without ad insertion"). A host that puts adverts into the file gives a
 * different file, and so a different size, for each request.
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
        UNKNOWN,
    }

    fun verdict(appSizes: List<Long>, withoutAdsSizes: List<Long>): Verdict {
        if (appSizes.isEmpty() || withoutAdsSizes.isEmpty() || (appSizes + withoutAdsSizes).any { it <= 0 }) return Verdict.UNKNOWN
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
