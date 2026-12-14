package com.biskyt.mypodplayer.core.feed

/**
 * The company that hosts a podcast's files, from the addresses of its audio and its feed (the owner, 2026-12-13: so
 * the user knows if a podcast is on Acast, Audioboom or another host). A tracking service can come first in an
 * address, as in `dts.podtrac.com/redirect.mp3/traffic.megaphone.fm/…`, so the whole address is searched. The audio's
 * address comes first: it is where the ads are put in.
 */
object PodcastHost {
    /** Part of an address, and the host's name. The first match wins. */
    private val HOSTS = listOf(
        "megaphone.fm" to "Megaphone",
        "acast.com" to "Acast",
        "simplecast" to "Simplecast",
        "audioboom.com" to "Audioboom",
        "omnycontent.com" to "Omny Studio",
        "omny.fm" to "Omny Studio",
        "art19.com" to "Art19",
        "libsyn.com" to "Libsyn",
        "buzzsprout.com" to "Buzzsprout",
        "podbean.com" to "Podbean",
        "spreaker.com" to "Spreaker",
        "anchor.fm" to "Spotify for Creators",
        "podcasters.spotify.com" to "Spotify for Creators",
        "captivate.fm" to "Captivate",
        "transistor.fm" to "Transistor",
        "redcircle.com" to "RedCircle",
        "podigee" to "Podigee",
        "audiomeans" to "Audiomeans",
        "iheart" to "iHeart",
        "soundcloud.com" to "SoundCloud",
        "squarespace.com" to "Squarespace",
        "substack.com" to "Substack",
        "patreon.com" to "Patreon",
        "supercast" to "Supercast",
        "bbci.co.uk" to "BBC",
        "podscribe" to "Podscribe",
        "flightcast" to "Flightcast",
        "pinecast" to "Pinecast",
        "blubrry" to "Blubrry",
        "whooshkaa" to "Whooshkaa",
    )

    /** The host of the first address that names one, or null. */
    fun name(vararg addresses: String?): String? = addresses.filterNotNull().firstNotNullOfOrNull { address ->
        val lower = address.lowercase()
        HOSTS.firstOrNull { it.first in lower }?.second
    }
}
