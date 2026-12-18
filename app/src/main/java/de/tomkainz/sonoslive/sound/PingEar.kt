package de.tomkainz.sonoslive.sound

import kotlin.math.log10

/**
 * Notices each ping of a [TestSignal] in what the microphone records, while it records: only to
 * show it. The measurement itself is worked out afterwards, by [RoomAnalysis].
 *
 * A ping counts when the sound rises well above the quietest of the last seconds, after it had
 * gone down before, and not sooner after the last one than pings can follow.
 */
class PingEar(private val rate: Int = 48000) {
    private val window = rate * WINDOW_MS / 1000
    private var sum = 0.0
    private var filled = 0
    private var windows = 0L
    private var smooth = Double.NaN
    private val recent = ArrayDeque<Double>()
    private var peak = -200.0
    private var down = true
    private var last = -1_000L

    /** Takes the first [count] of [samples] and says how many pings began in them. */
    fun feed(samples: ShortArray, count: Int): Int {
        var pings = 0
        for (i in 0 until count) {
            val v = samples[i] / 32768.0
            sum += v * v
            if (++filled < window) continue
            if (heard(10 * log10(sum / window + 1e-10))) pings++
            sum = 0.0
            filled = 0
        }
        return pings
    }

    private fun heard(db: Double): Boolean {
        val now = windows++ * WINDOW_MS
        smooth = if (smooth.isNaN()) db else smooth + (db - smooth) * 0.5
        recent.addLast(smooth)
        if (recent.size > FLOOR_MS / WINDOW_MS) recent.removeFirst()
        val floor = recent.min()
        peak = maxOf(smooth, peak - 0.3)
        if (smooth < maxOf(floor + 5, peak - 12)) down = true
        // The stream is silent first, so what sounds before that is still the music.
        if (now < TestSignal.QUIET_S * 1000 || !down || smooth < floor + ABOVE_DB) return false
        down = false
        peak = smooth
        if (now - last < APART_MS) return false
        last = now
        return true
    }

    private companion object {
        const val WINDOW_MS = 20
        const val FLOOR_MS = 4000
        const val ABOVE_DB = 10

        /** Pings follow each other every 683 ms. */
        const val APART_MS = 520
    }
}
