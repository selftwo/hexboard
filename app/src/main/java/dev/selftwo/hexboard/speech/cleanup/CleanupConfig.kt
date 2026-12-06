package dev.selftwo.hexboard.speech.cleanup

import org.json.JSONArray
import org.json.JSONObject

/** Schema-3 runtime configuration parsed from `runtime.json` in `HexCleanupTagger-3-onnx`. */
internal enum class CleanupAsr(val wire: String, val punctuated: Boolean) {
    Qwen3("qwen3", true),
    Parakeet("parakeet", false),
    Apple("apple", true),
}

internal data class DecodeSettings(
    val keepBias: Double = 0.2,
    val minSpanProb: Double = 0.5,
    val minPunctEditProb: Double = 0.95,
    val minNonseamPunctEditProb: Double = 0.85,
    val minCaseEditProb: Double = 0.95,
    val deleteOpeners: Boolean = false,
    val useItn: Boolean = true,
) {
    companion object {
        fun fromJson(obj: JSONObject?, fallback: DecodeSettings = DecodeSettings()): DecodeSettings {
            if (obj == null) return fallback
            return DecodeSettings(
                keepBias = obj.optDouble("keep_bias", fallback.keepBias),
                minSpanProb = obj.optDouble("min_span_prob", fallback.minSpanProb),
                minPunctEditProb = obj.optDouble("min_punct_edit_prob", fallback.minPunctEditProb),
                minNonseamPunctEditProb = obj.optDouble("min_nonseam_punct_edit_prob", fallback.minNonseamPunctEditProb),
                minCaseEditProb = obj.optDouble("min_case_edit_prob", fallback.minCaseEditProb),
                deleteOpeners = obj.optBoolean("delete_openers", fallback.deleteOpeners),
                useItn = obj.optBoolean("use_itn", fallback.useItn),
            )
        }
    }
}

internal class PairReadout(val weight: Array<FloatArray>, val bias: FloatArray) {
    init {
        require(weight.size == 9 && bias.size == 9 && weight.all { it.size == 131 }) {
            "Invalid punct_pair dimensions"
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): PairReadout {
            val wArr = obj.getJSONArray("weight")
            val bArr = obj.getJSONArray("bias")
            val weight = Array(wArr.length()) { r ->
                val row = wArr.getJSONArray(r)
                FloatArray(row.length()) { c -> row.getDouble(c).toFloat() }
            }
            val bias = FloatArray(bArr.length()) { i -> bArr.getDouble(i).toFloat() }
            return PairReadout(weight, bias)
        }
    }
}

internal class CleanupConfig(
    val schemaVersion: Int,
    val maxSeqLen: Int,
    val actionCrf: CleanupCrf,
    val punctPair: PairReadout,
    val prefixTokens: Boolean,
    val decode: DecodeSettings,
    val decodeByAsr: Map<String, DecodeSettings>,
) {
    fun settingsFor(asr: CleanupAsr): DecodeSettings = decodeByAsr[asr.wire] ?: decode

    companion object {
        val OUTPUTS = arrayOf("action_logits", "left_punct_proj", "right_punct_proj", "case_logits", "span_logits")
        val WIDTHS = intArrayOf(15, 64, 64, 4, 11)

        fun parse(json: String): CleanupConfig {
            val root = JSONObject(json)
            val version = root.getInt("schema_version")
            val maxSeqLen = root.getInt("max_seq_len")
            require(version == 3 && maxSeqLen in 5..512) {
                "Cleanup v3 requires schema_version=3 and max_seq_len in 5..512"
            }
            val crfObj = root.getJSONObject("action_crf")
            val actionCrf = CleanupCrf(
                start = jsonToDoubleArray(crfObj.getJSONArray("start")),
                end = jsonToDoubleArray(crfObj.getJSONArray("end")),
                trans = Array(15) { i -> jsonToDoubleArray(crfObj.getJSONArray("trans").getJSONArray(i)) },
            )
            actionCrf.validate(15)
            val punctPair = PairReadout.fromJson(root.getJSONObject("punct_pair"))
            val prefixTokens = root.optBoolean("prefix_tokens", false)
            val baseDecode = DecodeSettings.fromJson(root.optJSONObject("decode"))
            val byAsr = HashMap<String, DecodeSettings>()
            root.optJSONObject("decode_by_asr")?.let { map ->
                val keys = map.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    byAsr[k] = DecodeSettings.fromJson(map.getJSONObject(k), baseDecode)
                }
            }
            return CleanupConfig(version, maxSeqLen, actionCrf, punctPair, prefixTokens, baseDecode, byAsr)
        }

        private fun jsonToDoubleArray(arr: JSONArray) = DoubleArray(arr.length()) { arr.getDouble(it) }
    }
}
