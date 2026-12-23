package com.biskyt.mypodplayer.core.whisper

/**
 * 16-bit floats (IEEE half precision), as Qualcomm's NPU models take and give them. Java has these conversions only
 * from Java 20, and Android 8 does not.
 */
object Half {
    /** [f] as a half, rounded to the nearest. Too large values become infinity, too small ones 0. */
    fun fromFloat(f: Float): Short {
        val bits = java.lang.Float.floatToRawIntBits(f)
        val sign = (bits ushr 16) and 0x8000
        val magnitude = bits and 0x7fffffff
        val rounded = magnitude + 0x1000 // Round to the nearest on the 13 bits that go.
        val half = when {
            magnitude > 0x7f800000 -> 0x7e00 // NaN stays NaN.
            rounded >= 0x47800000 -> 0x7c00 // Too large: infinity.
            rounded >= 0x38800000 -> (rounded - 0x38000000) ushr 13
            rounded < 0x33000000 -> 0 // Too small: zero.
            else -> {
                // A subnormal half.
                val exponent = magnitude ushr 23
                (((magnitude and 0x7fffff) or 0x800000) + (0x800000 ushr (exponent - 102))) ushr (126 - exponent)
            }
        }
        return (sign or half).toShort()
    }

    /** Every half as a float. The decoder gives 51,865 halves at each step: a look-up is quicker than the sums. */
    private val floats = FloatArray(1 shl 16) { toFloat(it.toShort()) }

    /** [halves] as floats, into [out]. */
    fun toFloats(halves: ShortArray, out: FloatArray) {
        for (i in halves.indices) out[i] = floats[halves[i].toInt() and 0xffff]
    }

    fun toFloat(h: Short): Float {
        val bits = h.toInt() and 0xffff
        val sign = (bits and 0x8000) shl 16
        val exponent = (bits ushr 10) and 0x1f
        val mantissa = bits and 0x3ff
        return when (exponent) {
            0 -> {
                // Zero or a subnormal half.
                val v = mantissa / 1024f * (1f / 16384f)
                if (sign != 0) -v else v
            }
            0x1f -> java.lang.Float.intBitsToFloat(sign or 0x7f800000 or (mantissa shl 13))
            else -> java.lang.Float.intBitsToFloat(sign or ((exponent + 112) shl 23) or (mantissa shl 13))
        }
    }
}
