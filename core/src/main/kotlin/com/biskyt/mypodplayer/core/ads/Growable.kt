package com.biskyt.mypodplayer.core.ads

/** Arrays of numbers that grow as values come, with no boxing. */
class IntList {
    private var data = IntArray(1024)
    var size = 0
        private set

    fun add(value: Int) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    fun toArray(): IntArray = data.copyOf(size)
}

class LongList {
    private var data = LongArray(4096)
    var size = 0
        private set

    fun add(value: Long) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = value
    }

    fun toArray(): LongArray = data.copyOf(size)
}

class ShortList {
    private var data = ShortArray(1 shl 16)
    var size = 0
        private set

    fun add(values: ShortArray, count: Int) {
        if (size + count > data.size) data = data.copyOf(maxOf(data.size * 2, size + count))
        System.arraycopy(values, 0, data, size, count)
        size += count
    }

    fun toArray(): ShortArray = data.copyOf(size)
}

/** The ID3v2 tag at the start of a file. */
object Id3 {
    const val HEADER = 10

    /** The size of the whole tag, header and footer included, from its first 10 bytes. 0 when there is no tag. */
    fun tagSize(data: ByteArray, len: Int = data.size): Int {
        if (len < HEADER || data[0] != 'I'.code.toByte() || data[1] != 'D'.code.toByte() || data[2] != '3'.code.toByte()) return 0
        val footer = if (data[5].toInt() and 0x10 != 0) HEADER else 0
        return HEADER + syncsafe(data, 6) + footer
    }

    /** A 28-bit number in four bytes of 7 bits each, as ID3 stores sizes. */
    fun syncsafe(d: ByteArray, p: Int) =
        (d[p].toInt() and 0x7f shl 21) or (d[p + 1].toInt() and 0x7f shl 14) or (d[p + 2].toInt() and 0x7f shl 7) or
            (d[p + 3].toInt() and 0x7f)
}
