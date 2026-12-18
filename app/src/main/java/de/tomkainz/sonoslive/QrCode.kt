package de.tomkainz.sonoslive

/**
 * Just enough of a QR code (ISO/IEC 18004) for a web address: bytes, error correction M,
 * versions 1 to 6 (up to 106 characters). Written out here rather than adding a library
 * for one picture.
 */
class QrCode private constructor(val size: Int, private val dark: Array<BooleanArray>) {

    operator fun get(x: Int, y: Int) = dark[y][x]

    companion object {
        // For versions 1 to 6 at level M: data codewords, error correction codewords per block, blocks.
        private val DATA = intArrayOf(16, 28, 44, 64, 86, 108)
        private val CHECK = intArrayOf(10, 16, 26, 18, 24, 16)
        private val BLOCKS = intArrayOf(1, 1, 1, 2, 2, 4)

        fun of(text: String): QrCode? {
            val bytes = text.toByteArray()
            // 4 bits for the mode and 8 for the length come first.
            val version = DATA.indexOfFirst { bytes.size + 2 <= it } + 1
            if (version == 0) return null
            val words = interleave(data(bytes, DATA[version - 1]), version)
            val size = 17 + 4 * version
            val candidates = (0..7).map { mask -> build(size, version, words, mask) }
            return QrCode(size, candidates.minBy { penalty(it) })
        }

        private fun data(bytes: ByteArray, capacity: Int): IntArray {
            val bits = ArrayList<Int>()
            fun put(value: Int, count: Int) {
                for (i in count - 1 downTo 0) bits += (value shr i) and 1
            }
            put(4, 4)
            put(bytes.size, 8)
            bytes.forEach { put(it.toInt() and 0xFF, 8) }
            repeat(minOf(4, capacity * 8 - bits.size)) { bits += 0 }
            while (bits.size % 8 != 0) bits += 0
            val words = bits.chunked(8) { byte -> byte.fold(0) { a, b -> a * 2 + b } }.toMutableList()
            var pad = 0xEC
            while (words.size < capacity) {
                words += pad
                pad = pad xor 0xEC xor 0x11
            }
            return words.toIntArray()
        }

        /** Splits into blocks, gives each its check words, and deals them out in turn. */
        private fun interleave(data: IntArray, version: Int): IntArray {
            val blocks = BLOCKS[version - 1]
            val each = data.size / blocks
            val parts = (0 until blocks).map { data.copyOfRange(it * each, (it + 1) * each) }
            val checks = parts.map { remainder(it, CHECK[version - 1]) }
            val out = ArrayList<Int>()
            for (i in 0 until each) parts.forEach { out += it[i] }
            for (i in 0 until CHECK[version - 1]) checks.forEach { out += it[i] }
            return out.toIntArray()
        }

        // ---- Reed-Solomon over GF(256) with x^8 + x^4 + x^3 + x^2 + 1 --------

        private fun times(a: Int, b: Int): Int {
            var result = 0
            var x = a
            var y = b
            while (y > 0) {
                if (y and 1 == 1) result = result xor x
                x = x shl 1
                if (x and 0x100 != 0) x = x xor 0x11D
                y = y shr 1
            }
            return result
        }

        internal fun remainder(data: IntArray, count: Int): IntArray {
            // The generator (x - 1)(x - 2)(x - 4)..., without its leading 1.
            val generator = IntArray(count)
            generator[count - 1] = 1
            var root = 1
            repeat(count) {
                for (i in 0 until count) {
                    generator[i] = times(generator[i], root)
                    if (i + 1 < count) generator[i] = generator[i] xor generator[i + 1]
                }
                root = times(root, 2)
            }
            val rest = IntArray(count)
            for (word in data) {
                val factor = word xor rest[0]
                System.arraycopy(rest, 1, rest, 0, count - 1)
                rest[count - 1] = 0
                for (i in 0 until count) rest[i] = rest[i] xor times(generator[i], factor)
            }
            return rest
        }

        // ---- The picture -----------------------------------------------------

        private fun build(size: Int, version: Int, words: IntArray, mask: Int): Array<BooleanArray> {
            val dark = Array(size) { BooleanArray(size) }
            val fixed = Array(size) { BooleanArray(size) }
            fun set(x: Int, y: Int, on: Boolean) {
                if (x !in 0 until size || y !in 0 until size) return
                dark[y][x] = on
                fixed[y][x] = true
            }
            // The dotted lines, then over them the three corners with their white rim.
            for (i in 0 until size) {
                set(6, i, i % 2 == 0)
                set(i, 6, i % 2 == 0)
            }
            for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) {
                for (dy in -4..4) for (dx in -4..4) {
                    val ring = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
                    set(cx + dx, cy + dy, ring != 2 && ring != 4)
                }
            }
            // The small square at the lower right, from version 2 on.
            if (version > 1) {
                val at = size - 7
                for (dy in -2..2) for (dx in -2..2) set(at + dx, at + dy, maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != 1)
            }
            // Level M is 00, so the format is the mask with its check bits.
            var check = mask
            repeat(10) { check = (check shl 1) xor ((check shr 9) * 0x537) }
            val format = ((mask shl 10) or check) xor 0x5412
            fun bit(i: Int) = (format shr i) and 1 == 1
            for (i in 0..5) set(8, i, bit(i))
            set(8, 7, bit(6))
            set(8, 8, bit(7))
            set(7, 8, bit(8))
            for (i in 9..14) set(14 - i, 8, bit(i))
            for (i in 0..7) set(size - 1 - i, 8, bit(i))
            for (i in 8..14) set(8, size - 15 + i, bit(i))
            set(8, size - 8, true)
            // The data in columns of two, up and down from the lower right; the rest stays light.
            var at = 0
            var right = size - 1
            while (right >= 1) {
                if (right == 6) right = 5
                for (step in 0 until size) {
                    for (column in 0..1) {
                        val x = right - column
                        val y = if ((right + 1) and 2 == 0) size - 1 - step else step
                        if (fixed[y][x]) continue
                        val on = at < words.size * 8 && (words[at / 8] shr (7 - at % 8)) and 1 == 1
                        at++
                        dark[y][x] = on != masked(mask, x, y)
                    }
                }
                right -= 2
            }
            return dark
        }

        private fun masked(mask: Int, x: Int, y: Int) = when (mask) {
            0 -> (x + y) % 2 == 0
            1 -> y % 2 == 0
            2 -> x % 3 == 0
            3 -> (x + y) % 3 == 0
            4 -> (x / 3 + y / 2) % 2 == 0
            5 -> x * y % 2 + x * y % 3 == 0
            6 -> (x * y % 2 + x * y % 3) % 2 == 0
            else -> ((x + y) % 2 + x * y % 3) % 2 == 0
        }

        /** How hard the picture would be to read; the mask with the least wins. */
        private fun penalty(d: Array<BooleanArray>): Int {
            val n = d.size
            var sum = 0
            for (turned in listOf(false, true)) {
                fun at(line: Int, i: Int) = if (turned) d[i][line] else d[line][i]
                for (line in 0 until n) {
                    var run = 1
                    for (i in 1..n) {
                        if (i < n && at(line, i) == at(line, i - 1)) run++ else {
                            if (run >= 5) sum += run - 2
                            run = 1
                        }
                    }
                    for (i in 0..n - 11) {
                        val bits = (0..10).fold(0) { a, k -> a * 2 + if (at(line, i + k)) 1 else 0 }
                        if (bits == 0b10111010000 || bits == 0b00001011101) sum += 40
                    }
                }
            }
            for (y in 0 until n - 1) for (x in 0 until n - 1) {
                if (d[y][x] == d[y][x + 1] && d[y][x] == d[y + 1][x] && d[y][x] == d[y + 1][x + 1]) sum += 3
            }
            val share = d.sumOf { row -> row.count { it } } * 100 / (n * n)
            return sum + kotlin.math.abs(share - 50) / 5 * 10
        }
    }
}
