package dev.selftwo.hexboard.speech.cleanup

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.LongBuffer

/**
 * Local ONNX Runtime runner for Hex's `HexCleanupTagger-3-onnx` (5-head INT8 tagger + CRF + ITN + safety guard).
 * Fails open (returns null) if the model is not installed or if inference encounters an error.
 */
internal class OnnxCleanupTagger private constructor(
    private val folder: File,
    private val tokenizer: BpeTokenizer,
    val config: CleanupConfig,
    private val env: OrtEnvironment,
    private val session: OrtSession,
    private val hasAttentionMask: Boolean,
) : AutoCloseable {

    fun clean(
        text: String,
        asr: CleanupAsr = CleanupAsr.Qwen3,
        casual: Boolean = false,
        protectedWords: Iterable<String> = emptyList(),
    ): String {
        val atoms = Atoms.parse(text)
        if (atoms.items.isEmpty()) return text
        val words = atoms.modelWords()
        val prefix = if (config.prefixTokens) {
            intArrayOf(
                tokenizer.prefixId("<asr:${asr.wire}>"),
                tokenizer.prefixId(if (casual) "<style:casual>" else "<style:prose>"),
            )
        } else IntArray(0)

        val maxTokens = config.maxSeqLen.coerceAtMost(256)
        val logits = Array(words.size) { CleanupLogits() }
        val margins = IntArray(words.size)

        for (window in tokenizer.overlapping(words, maxTokens, prefix, OVERLAP)) {
            val heads = runHeads(window.inputIds)
            val tokenLogits = CleanupLogits.fromHeads(heads, window.inputIds.size)
            for (local in window.first.indices) {
                val at = window.first[local]
                val idx = window.wordStart + local
                val margin = minOf(local, window.first.size - 1 - local) + 1
                if (margin > margins[idx]) {
                    logits[idx] = tokenLogits[at]
                    margins[idx] = margin
                }
            }
        }
        if (margins.any { it == 0 }) return text
        return CleanupRenderer.decode(atoms, logits, config, asr, ProtectedTerms.of(protectedWords))
    }

    private fun runHeads(inputIds: IntArray): Array<FloatArray> {
        val seqLen = inputIds.size
        val shape = longArrayOf(1L, seqLen.toLong())
        val idsBuf = LongBuffer.allocate(seqLen).apply {
            for (id in inputIds) put(id.toLong())
            rewind()
        }
        val inputs = HashMap<String, OnnxTensor>(2)
        val idTensor = OnnxTensor.createTensor(env, idsBuf, shape)
        inputs["input_ids"] = idTensor
        var maskTensor: OnnxTensor? = null
        if (hasAttentionMask) {
            val maskBuf = LongBuffer.allocate(seqLen).apply {
                for (i in 0 until seqLen) put(1L)
                rewind()
            }
            maskTensor = OnnxTensor.createTensor(env, maskBuf, shape)
            inputs["attention_mask"] = maskTensor
        }
        return try {
            session.run(inputs).use { result ->
                Array(CleanupConfig.OUTPUTS.size) { idx ->
                    val name = CleanupConfig.OUTPUTS[idx]
                    val value = result.get(name).orElseThrow {
                        IllegalStateException("Missing cleanup head output: $name")
                    } as OnnxTensor
                    val buf = value.floatBuffer
                    FloatArray(buf.remaining()).also { buf.get(it) }
                }
            }
        } finally {
            idTensor.close()
            maskTensor?.close()
        }
    }

    override fun close() {
        runCatching { session.close() }
    }

    companion object {
        private const val OVERLAP = 16
        const val MODEL_FILE = "cleanup_tagger_v3.int8.onnx"
        const val TOKENIZER_FILE = "tokenizer.json"
        const val RUNTIME_FILE = "runtime.json"

        fun isPresent(folder: File): Boolean =
            File(folder, MODEL_FILE).isFile &&
                File(folder, TOKENIZER_FILE).isFile &&
                File(folder, RUNTIME_FILE).isFile

        fun load(folder: File): OnnxCleanupTagger {
            require(isPresent(folder)) { "Cleanup v3 model files missing in ${folder.absolutePath}" }
            val config = CleanupConfig.parse(File(folder, RUNTIME_FILE).readText())
            val tokenizer = BpeTokenizer.fromJson(File(folder, TOKENIZER_FILE).readText())
            if (config.prefixTokens) {
                for (tok in listOf("<asr:qwen3>", "<asr:parakeet>", "<asr:apple>", "<style:prose>", "<style:casual>")) {
                    tokenizer.prefixId(tok)
                }
            }
            val env = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
            }
            val session = env.createSession(File(folder, MODEL_FILE).absolutePath, opts)
            val hasMask = "attention_mask" in session.inputNames
            return OnnxCleanupTagger(folder, tokenizer, config, env, session, hasMask)
        }

        @Volatile private var cached: OnnxCleanupTagger? = null
        private val lock = Any()

        fun cleanIfReady(
            folder: File?,
            text: String,
            asr: CleanupAsr,
            casual: Boolean,
            protectedWords: Iterable<String>,
        ): String? {
            if (folder == null || !isPresent(folder)) return null
            return runCatching {
                val tagger = synchronized(lock) {
                    val existing = cached
                    if (existing != null && existing.folder == folder) existing
                    else {
                        existing?.close()
                        load(folder).also { cached = it }
                    }
                }
                tagger.clean(text, asr, casual, protectedWords)
            }.getOrNull()
        }

        fun release() {
            synchronized(lock) {
                cached?.close()
                cached = null
            }
        }
    }
}
