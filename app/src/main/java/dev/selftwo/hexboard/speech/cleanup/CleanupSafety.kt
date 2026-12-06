package dev.selftwo.hexboard.speech.cleanup

import java.text.Normalizer

internal enum class CleanupAction {
    Keep,
    DeleteOpener,
    DeleteFiller,
    DeleteRestart,
    DeleteCorrection;

    val isDelete get() = this != Keep
}

/** Custom vocabulary and learned terms protected from unpaired tagger deletions. */
internal class ProtectedTerms private constructor(private val words: Set<String>) {
    fun contains(word: String): Boolean = bare(word) in words

    companion object {
        val EMPTY = ProtectedTerms(emptySet())

        fun of(terms: Iterable<String>): ProtectedTerms {
            val out = HashSet<String>()
            for (term in terms) {
                for (w in term.split(Regex("\\s+"))) {
                    val b = bare(w)
                    if (b.length >= 2) out.add(b)
                }
            }
            return ProtectedTerms(out)
        }

        private fun bare(word: String): String {
            val lowered = Normalizer.normalize(word.lowercase(), Normalizer.Form.NFC)
            return lowered
                .trimStart { ch -> !(isWordChar(ch) || ch == '$' || ch == '#') }
                .trimEnd { ch -> !(isWordChar(ch) || ch == '%') }
        }

        private fun isWordChar(ch: Char) = ch.isLetterOrDigit() || ch == '_'
    }
}

/** Safety vetoes preventing unpaired deletions of negations, protected terms, structured tokens, or quotative "like". */
internal object CleanupSafety {
    private val CJK_PUNCT = setOf('。', '、', '，', '！', '？', '：', '；')
    private val STRUCT_CHARS = setOf('@', '/', '\\', '_', '`', '-')
    private val NEGATIONS = setOf("no", "not", "never", "none", "nothing", "nobody", "cannot", "neither", "nor", "without")
    private val QUOTATIVE_LEFT = setOf(
        "am", "is", "are", "was", "were", "be", "been",
        "i'm", "he's", "she's", "it's", "we're", "they're", "you're",
        "say", "says", "said", "go", "goes", "went",
    )
    private val QUOTATIVE_RIGHT = setOf(
        "i", "we", "you", "he", "she", "they", "it",
        "let's", "wait", "stop", "hey", "wow", "oh", "what", "why", "how",
    )

    fun surfaceLocked(word: String): Boolean {
        if (word.any { Atoms.isCjk(it) || it in CJK_PUNCT || it in STRUCT_CHARS }) return true
        if (word.startsWith("--")) return true
        if (word.any(Char::isDigit) && !CleanupItn.norm(word).all { it in '0'..'9' }) return true
        for (i in 0 until word.length - 1) {
            if (word[i].isLowerCase() && word[i + 1].isUpperCase()) return true
        }
        if ('.' in word && word.split('.').count { part -> part.any(Char::isLetterOrDigit) } > 1) return true
        return false
    }

    fun caseLocked(word: String): Boolean = surfaceLocked(word) || word.any(Char::isDigit)

    private fun isProtected(word: String, terms: ProtectedTerms): Boolean {
        val bare = CleanupItn.norm(word).replace('’', '\'')
        return terms.contains(word) ||
            caseLocked(word) ||
            word.any(Atoms::isCjk) ||
            '-' in word ||
            bare in NEGATIONS ||
            bare.endsWith("n't")
    }

    private fun isQuotative(words: List<String>, i: Int): Boolean {
        if (i == 0 || i + 1 >= words.size || CleanupItn.norm(words[i]) != "like") return false
        val left = CleanupItn.norm(words[i - 1]).replace('’', '\'')
        val right = CleanupItn.norm(words[i + 1]).replace('’', '\'')
        val next = words[i + 1]
        return left in QUOTATIVE_LEFT &&
            (next.startsWith('"') || next.startsWith('“') || next.startsWith('‘') || right in QUOTATIVE_RIGHT)
    }

    fun enforce(
        words: List<String>,
        actions: Array<CleanupAction>,
        paired: BooleanArray,
        terms: ProtectedTerms,
    ): Int {
        var restored = 0
        var start = 0
        while (start < actions.size) {
            if (!actions[start].isDelete) {
                start++
                continue
            }
            var end = start
            while (end < actions.size && actions[end].isDelete) end++
            val len = end - start

            var repeatEnd: Int? = null
            for (split in end downTo start + 1) {
                val n = split - start
                if (end + n <= words.size &&
                    (split until end).all { actions[it] == CleanupAction.DeleteFiller } &&
                    (end until end + n).all { !actions[it].isDelete } &&
                    (0 until n).all { k ->
                        val a = CleanupItn.norm(words[start + k])
                        a.isNotEmpty() && a == CleanupItn.norm(words[end + k])
                    } &&
                    !(n == 1 && CleanupItn.norm(words[start]) in setOf("no", "not", "never"))
                ) {
                    repeatEnd = split
                    break
                }
            }

            val veto = (start until end).any { i ->
                (isQuotative(words, i) && actions[i] == CleanupAction.DeleteFiller) ||
                    (!paired[i] && !(repeatEnd != null && i < repeatEnd) && isProtected(words[i], terms))
            }
            if (veto) {
                for (i in start until end) actions[i] = CleanupAction.Keep
                restored += len
            }
            start = end
        }
        if (actions.isNotEmpty() && actions.all { it.isDelete }) {
            restored += actions.size
            for (i in actions.indices) actions[i] = CleanupAction.Keep
        }
        return restored
    }
}
