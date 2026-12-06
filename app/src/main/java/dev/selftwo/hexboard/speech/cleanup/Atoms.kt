package dev.selftwo.hexboard.speech.cleanup

/** Lossless word/separator decomposition matching Hex's cleanup v3 atomization.
 * CJK scalars and full-width punctuation are individual atoms; dashes belong to the preceding
 * atom's separator; URLs, emails, and leading CLI flags stay opaque. */
internal data class Atom(val core: String, val trailingSep: String)

internal data class Atoms(val leading: String, val items: List<Atom>) {
    fun modelWords(): List<String> = items.map { it.core + it.trailingSep.trimEnd() }

    companion object {
        fun isCjk(ch: Char): Boolean {
            val code = ch.code
            return code in 0x3400..0x4DBF ||
                code in 0x4E00..0x9FFF ||
                code in 0xF900..0xFAFF ||
                code in 0x3000..0x303F ||
                code in 0xFF01..0xFF60 ||
                code in 0xFFE0..0xFFEE
        }

        fun parse(text: String): Atoms {
            val len = text.length
            var first = 0
            while (first < len && text[first].isWhitespace()) first++
            val leading = text.substring(0, first)
            val items = ArrayList<Atom>()
            var pos = first
            while (pos < len) {
                val start = pos
                var end = pos
                while (end < len && !text[end].isWhitespace()) end++
                val token = text.substring(start, end)
                val opaque = token.contains("://") || token.contains('@') || token.startsWith("--")
                if (opaque) {
                    pos = end
                } else {
                    val ch = text[pos]
                    pos++
                    if (!isCjk(ch)) {
                        while (pos < end) {
                            val next = text[pos]
                            if (isCjk(next) || next == '—' || next == '–' || text.startsWith("--", pos)) break
                            pos++
                        }
                    }
                }
                val coreEnd = pos
                while (pos < len) {
                    val ch = text[pos]
                    if (ch.isWhitespace() || ch == '—' || ch == '–') {
                        pos++
                    } else if (pos == coreEnd && text.startsWith("--", pos)) {
                        pos += 2
                    } else {
                        break
                    }
                }
                items.add(Atom(text.substring(start, coreEnd), text.substring(coreEnd, pos)))
            }
            return Atoms(leading, items)
        }
    }
}
