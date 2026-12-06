package dev.selftwo.hexboard.speech.cleanup

import org.json.JSONObject
import java.text.Normalizer

/** Byte-level BPE tokenizer reading Hugging Face `tokenizer.json` directly via org.json.
 * Mirrors Hex's `bpe.rs` for exact parity with `HexCleanupTagger-3-onnx`. */
internal class BpeTokenizer private constructor(
    private val merges: HashMap<Long, Long>,
    private val bytes: IntArray,
    private val added: List<Pair<String, Int>>,
    val clsId: Int,
    val sepId: Int,
) {
    data class Window(val wordStart: Int, val wordEnd: Int, val inputIds: IntArray, val first: IntArray)

    fun prefixId(token: String): Int =
        added.firstOrNull { it.first == token }?.second
            ?: throw IllegalArgumentException("Cleanup tokenizer lacks special token $token")

    fun word(word: String): IntArray {
        val nfc = Normalizer.normalize(word, Normalizer.Form.NFC)
        val ids = ArrayList<Int>(8)
        var rest = nfc
        while (rest.isNotEmpty()) {
            var bestAt = -1
            var bestContent = ""
            var bestId = -1
            for ((content, id) in added) {
                val at = rest.indexOf(content)
                if (at >= 0 && (bestAt < 0 || at < bestAt || (at == bestAt && content.length > bestContent.length))) {
                    bestAt = at
                    bestContent = content
                    bestId = id
                }
            }
            if (bestAt < 0) {
                encodeText(rest, ids)
                break
            }
            if (bestAt > 0) encodeText(rest.substring(0, bestAt), ids)
            ids.add(bestId)
            rest = rest.substring(bestAt + bestContent.length)
        }
        return ids.toIntArray()
    }

    private fun encodeText(text: String, out: MutableList<Int>) {
        for (m in PIECES.findAll(text)) {
            encodePiece(m.value, out)
        }
    }

    private fun encodePiece(piece: String, out: MutableList<Int>) {
        val raw = piece.toByteArray(Charsets.UTF_8)
        val symbols = ArrayList<Int>(raw.size)
        for (b in raw) {
            val id = bytes[b.toInt() and 0xFF]
            if (id >= 0) symbols.add(id)
        }
        while (symbols.size >= 2) {
            var bestRank = Int.MAX_VALUE
            var bestAt = -1
            var bestMerged = -1
            for (i in 0 until symbols.size - 1) {
                val packed = merges[packPair(symbols[i], symbols[i + 1])] ?: continue
                val rank = (packed ushr 32).toInt()
                if (rank < bestRank) {
                    bestRank = rank
                    bestAt = i
                    bestMerged = packed.toInt()
                }
            }
            if (bestAt < 0) break
            symbols[bestAt] = bestMerged
            symbols.removeAt(bestAt + 1)
        }
        out.addAll(symbols)
    }

    fun overlapping(words: List<String>, maxTokens: Int, prefix: IntArray, overlap: Int): List<Window> {
        val room = (maxTokens - 2 - prefix.size).coerceAtLeast(1)
        val encoded = words.map { w ->
            val ids = word(w)
            if (ids.size > room) ids.copyOf(room) else ids
        }
        val windows = ArrayList<Window>()
        var start = 0
        while (start < words.size) {
            val ids = ArrayList<Int>(maxTokens)
            val first = ArrayList<Int>()
            ids.add(clsId)
            for (p in prefix) ids.add(p)
            var end = start
            var used = 0
            while (end < words.size && used + encoded[end].size <= room) {
                first.add(ids.size)
                for (id in encoded[end]) ids.add(id)
                used += encoded[end].size
                end++
            }
            ids.add(sepId)
            windows.add(Window(start, end, ids.toIntArray(), first.toIntArray()))
            if (end == words.size) break
            val stepBack = overlap.coerceAtMost((end - start - 1).coerceAtLeast(0))
            start = (end - stepBack).coerceAtLeast(start + 1)
        }
        return windows
    }

    companion object {
        private val PIECES = Regex("""'s|'t|'re|'ve|'m|'ll|'d| ?\p{L}+| ?\p{N}+| ?[^\s\p{L}\p{N}]+|\s+""")

        private fun packPair(left: Int, right: Int): Long =
            (left.toLong() shl 32) or (right.toLong() and 0xFFFFFFFFL)

        private fun packRankMerged(rank: Int, merged: Int): Long =
            (rank.toLong() shl 32) or (merged.toLong() and 0xFFFFFFFFL)

        private fun byteChars(): CharArray {
            val chars = CharArray(256)
            var next = 256
            for (b in 0..255) {
                val printable = (b in 0x21..0x7E) || (b in 0xA1..0xAC) || (b in 0xAE..0xFF)
                chars[b] = if (printable) b.toChar() else (next++).toChar()
            }
            return chars
        }

        fun fromJson(json: String): BpeTokenizer {
            val root = JSONObject(json)
            val model = root.getJSONObject("model")
            require(model.optString("type") == "BPE") { "Unsupported cleanup tokenizer model" }
            root.optJSONObject("normalizer")?.let {
                require(it.optString("type") == "NFC") { "Unsupported cleanup normalizer" }
            }
            val pre = root.optJSONObject("pre_tokenizer")
            require(
                pre != null &&
                    pre.optString("type") == "ByteLevel" &&
                    !pre.optBoolean("add_prefix_space", false) &&
                    pre.optBoolean("use_regex", true),
            ) { "Unsupported cleanup pre-tokenizer" }

            val vocabObj = model.getJSONObject("vocab")
            val vocab = HashMap<String, Int>(vocabObj.length() * 2)
            val keys = vocabObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                vocab[k] = vocabObj.getInt(k)
            }

            val chars = byteChars()
            val bytes = IntArray(256) { -1 }
            for (b in 0..255) {
                bytes[b] = vocab[chars[b].toString()] ?: -1
            }
            for (b in 0..0x7F) {
                require(bytes[b] >= 0) { "Cleanup tokenizer missing ASCII byte $b" }
            }

            val mergesArr = model.getJSONArray("merges")
            val merges = HashMap<Long, Long>(mergesArr.length() * 2)
            for (rank in 0 until mergesArr.length()) {
                val item = mergesArr.get(rank)
                val left: String
                val right: String
                if (item is org.json.JSONArray) {
                    left = item.getString(0)
                    right = item.getString(1)
                } else {
                    val s = item.toString()
                    val sp = s.indexOf(' ')
                    if (sp < 0) continue
                    left = s.substring(0, sp)
                    right = s.substring(sp + 1)
                }
                val lid = vocab[left] ?: continue
                val rid = vocab[right] ?: continue
                val mid = vocab[left + right] ?: continue
                val key = packPair(lid, rid)
                if (!merges.containsKey(key)) merges[key] = packRankMerged(rank, mid)
            }

            val addedArr = root.optJSONArray("added_tokens")
            val addedList = ArrayList<Pair<String, Int>>()
            var clsId: Int? = null
            var sepId: Int? = null
            if (addedArr != null) {
                for (i in 0 until addedArr.length()) {
                    val obj = addedArr.getJSONObject(i)
                    val content = obj.getString("content")
                    val id = obj.getInt("id")
                    if (content == "[CLS]") clsId = id
                    if (content == "[SEP]") sepId = id
                    if (content.isNotBlank()) addedList.add(content to id)
                }
            }
            require(clsId != null && sepId != null) { "Cleanup tokenizer missing [CLS] or [SEP]" }
            addedList.sortByDescending { it.first.length }
            return BpeTokenizer(merges, bytes, addedList, clsId, sepId)
        }
    }
}
