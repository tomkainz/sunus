package de.tomkainz.sonoslive.sound

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class FilterKind { PEAK, LOW_SHELF, HIGH_SHELF, HIGH_PASS }

/** One filter of the chain: where, how much and how wide. */
data class FilterSpec(val kind: FilterKind, val hz: Double, val gainDb: Double, val q: Double) {
    fun responseDb(hz: Double, rate: Int): Double = Biquad.of(this, rate).gainDbAt(hz, rate)
}

/**
 * A second-order filter, with the coefficients from Robert Bristow-Johnson's
 * "Audio EQ Cookbook", normalised so that a0 is 1.
 */
class Biquad(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {

    /** What the filter does to a tone of [hz], in dB. */
    fun gainDbAt(hz: Double, rate: Int): Double {
        val w = 2 * PI * hz / rate
        val c1 = cos(w)
        val c2 = cos(2 * w)
        val top = b0 * b0 + b1 * b1 + b2 * b2 + 2 * (b0 * b1 + b1 * b2) * c1 + 2 * b0 * b2 * c2
        val bottom = 1 + a1 * a1 + a2 * a2 + 2 * (a1 + a1 * a2) * c1 + 2 * a2 * c2
        return 10 * log10((top / bottom).coerceAtLeast(1e-12))
    }

    companion object {
        fun of(spec: FilterSpec, rate: Int): Biquad {
            // Above about 0.45 of the rate the formulas fall apart.
            val hz = spec.hz.coerceIn(10.0, rate * 0.45)
            val q = spec.q.coerceIn(0.1, 20.0)
            val a = 10.0.pow(spec.gainDb / 40)
            val w = 2 * PI * hz / rate
            val cs = cos(w)
            val alpha = sin(w) / (2 * q)
            return when (spec.kind) {
                FilterKind.PEAK -> norm(
                    1 + alpha * a, -2 * cs, 1 - alpha * a,
                    1 + alpha / a, -2 * cs, 1 - alpha / a
                )
                FilterKind.LOW_SHELF -> {
                    val r = 2 * sqrt(a) * alpha
                    norm(
                        a * ((a + 1) - (a - 1) * cs + r), 2 * a * ((a - 1) - (a + 1) * cs), a * ((a + 1) - (a - 1) * cs - r),
                        (a + 1) + (a - 1) * cs + r, -2 * ((a - 1) + (a + 1) * cs), (a + 1) + (a - 1) * cs - r
                    )
                }
                FilterKind.HIGH_SHELF -> {
                    val r = 2 * sqrt(a) * alpha
                    norm(
                        a * ((a + 1) + (a - 1) * cs + r), -2 * a * ((a - 1) + (a + 1) * cs), a * ((a + 1) + (a - 1) * cs - r),
                        (a + 1) - (a - 1) * cs + r, 2 * ((a - 1) - (a + 1) * cs), (a + 1) - (a - 1) * cs - r
                    )
                }
                FilterKind.HIGH_PASS -> norm(
                    (1 + cs) / 2, -(1 + cs), (1 + cs) / 2,
                    1 + alpha, -2 * cs, 1 - alpha
                )
            }
        }

        private fun norm(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) =
            Biquad(b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0)
    }
}

/** A row of filters over one channel. Keeps what it needs between calls. */
class FilterChain(specs: List<FilterSpec>, rate: Int) {
    private val filters = specs.map { Biquad.of(it, rate) }
    private val z1 = DoubleArray(filters.size)
    private val z2 = DoubleArray(filters.size)

    val size get() = filters.size

    fun step(input: Double): Double {
        var x = input
        for (i in filters.indices) {
            val f = filters[i]
            val y = f.b0 * x + z1[i]
            z1[i] = f.b1 * x - f.a1 * y + z2[i]
            z2[i] = f.b2 * x - f.a2 * y
            x = y
        }
        return x
    }

    /** Takes over the memory of [other], so swapping the settings does not click. */
    fun continueFrom(other: FilterChain) {
        if (other.size != size) return
        other.z1.copyInto(z1)
        other.z2.copyInto(z2)
    }
}
