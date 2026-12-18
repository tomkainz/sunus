package de.tomkainz.sonoslive

/**
 * Notices for how long a stream has carried nothing that can be heard. A phone that plays
 * nothing still delivers sound to record, only all of it silence, so the stream alone does
 * not show that nobody is listening to anything any more.
 */
class QuietWatch(startMs: Long, private val audible: Int = AUDIBLE) {

    @Volatile
    private var loudAtMs = startMs

    /** A piece went out whose loudest sample was [peak] (of 32768), at [nowMs]. */
    fun heard(peak: Int, nowMs: Long) {
        if (peak >= audible) loudAtMs = nowMs
    }

    fun quietMs(nowMs: Long) = (nowMs - loudAtMs).coerceAtLeast(0)

    companion object {
        /** -60 dB: below this it is the noise of a paused player at most, not music. */
        const val AUDIBLE = 33
    }
}
