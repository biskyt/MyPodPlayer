package com.biskyt.mypodplayer.core.ads

import java.text.Normalizer

/**
 * BERT's WordPiece tokenizer, for the MiniLM text model (all-MiniLM-L6-v2, lower case): lower case, no accents, each
 * punctuation mark a word, then the longest pieces of the word list from the start of each word. It gives the same ids
 * as the Python version that made the advert classifier (speech lab, 2026-12-13).
 */
class WordPiece(vocab: List<String>) {
    private val ids = vocab.withIndex().filter { it.value.isNotEmpty() }.associate { it.value to it.index.toLong() }
    private val cls = ids.getValue("[CLS]")
    private val sep = ids.getValue("[SEP]")
    private val unknown = ids.getValue("[UNK]")

    /** The ids of [text], with [CLS] first and [SEP] last, at most [max] in all. */
    fun encode(text: String, max: Int): LongArray {
        val out = ArrayList<Long>()
        out += cls
        for (word in words(text)) {
            for (piece in pieces(word)) {
                if (out.size >= max - 1) return (out + sep).toLongArray()
                out += piece
            }
        }
        return (out + sep).toLongArray()
    }

    private fun pieces(word: String): List<Long> {
        if (word.length > MAX_WORD) return listOf(unknown)
        val out = ArrayList<Long>()
        var start = 0
        while (start < word.length) {
            var end = word.length
            var found: Long? = null
            while (start < end) {
                val piece = (if (start > 0) "##" else "") + word.substring(start, end)
                found = ids[piece]
                if (found != null) break
                end--
            }
            if (found == null) return listOf(unknown)
            out += found
            start = end
        }
        return out
    }

    private fun words(text: String): List<String> {
        val plain = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
        val out = ArrayList<String>()
        val word = StringBuilder()
        fun end() {
            if (word.isNotEmpty()) out += word.toString()
            word.clear()
        }
        for (c in plain) {
            when {
                c.isWhitespace() -> end()
                isPunctuation(c) -> {
                    end()
                    out += c.toString()
                }
                else -> word.append(c)
            }
        }
        end()
        return out
    }

    private fun isPunctuation(c: Char): Boolean {
        val code = c.code
        if (code in 33..47 || code in 58..64 || code in 91..96 || code in 123..126) return true
        return when (Character.getType(c).toByte()) {
            Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
            Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
            Character.OTHER_PUNCTUATION,
            -> true
            else -> false
        }
    }

    private companion object {
        const val MAX_WORD = 100
    }
}
