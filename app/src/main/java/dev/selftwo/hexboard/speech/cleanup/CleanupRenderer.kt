package dev.selftwo.hexboard.speech.cleanup

import kotlin.math.exp

/** Schema-3 decoder and delta renderer matching Hex's `v3.rs` and `v3/render.rs`. */
internal class CleanupLogits(
    val action: FloatArray = FloatArray(15),
    val left: FloatArray = FloatArray(64),
    val right: FloatArray = FloatArray(64),
    val caseLogits: FloatArray = FloatArray(4),
    val span: FloatArray = FloatArray(11),
) {
    companion object {
        fun fromHeads(heads: Array<FloatArray>, count: Int): Array<CleanupLogits> {
            require(heads.size == 5) { "Expected 5 cleanup heads" }
            for (h in heads.indices) {
                require(heads[h].size == count * CleanupConfig.WIDTHS[h]) {
                    "Cleanup head $h size mismatch"
                }
            }
            return Array(count) { i ->
                CleanupLogits(
                    action = heads[0].copyOfRange(i * 15, (i + 1) * 15),
                    left = heads[1].copyOfRange(i * 64, (i + 1) * 64),
                    right = heads[2].copyOfRange(i * 64, (i + 1) * 64),
                    caseLogits = heads[3].copyOfRange(i * 4, (i + 1) * 4),
                    span = heads[4].copyOfRange(i * 11, (i + 1) * 11),
                )
            }
        }
    }
}

internal object CleanupRenderer {
    private val SPAN_KINDS = arrayOf(
        CleanupItn.Kind.Number, CleanupItn.Kind.Email, CleanupItn.Kind.Url, CleanupItn.Kind.Code, CleanupItn.Kind.Unit,
    )
    private val CLOSERS = setOf('"', '\'', '”', '’', ')', ']', '}')
    private val PUNCT_MARKS = setOf(',', '.', '?', '!', ';', ':', '—', '–')
    private val RAW_PUNCT_END = setOf(',', '.', '?', '!', ';', ':')

    fun actionOf(state: Int): CleanupAction = when (state) {
        0 -> CleanupAction.Keep
        1, 2 -> CleanupAction.DeleteOpener
        in 3..6 -> CleanupAction.DeleteFiller
        in 7..10 -> CleanupAction.DeleteRestart
        else -> CleanupAction.DeleteCorrection
    }

    fun decode(
        atoms: Atoms,
        logits: Array<CleanupLogits>,
        config: CleanupConfig,
        asr: CleanupAsr,
        protectedTerms: ProtectedTerms,
    ): String {
        require(atoms.items.size == logits.size) { "Cleanup v3 atom count mismatch" }
        if (atoms.items.isEmpty()) return atoms.leading
        val settings = config.settingsFor(asr)
        val emissions = Array(logits.size) { i ->
            val row = logits[i].action.copyOf()
            if (!settings.deleteOpeners) {
                row[1] = Float.NEGATIVE_INFINITY
                row[2] = Float.NEGATIVE_INFINITY
            }
            row
        }
        val states = config.actionCrf.withKeepBias(settings.keepBias).gated(emissions, settings.minSpanProb)
        val spanEmissions = Array(logits.size) { i -> logits[i].span }
        val spans = CleanupCrf.spanCrf().viterbi(spanEmissions)
        val actions = Array(states.size) { i -> actionOf(states[i]) }
        val paired = BooleanArray(states.size) { i -> states[i] >= 11 }
        val words = atoms.items.map { it.core }
        CleanupSafety.enforce(words, actions, paired, protectedTerms)
        return render(atoms, logits, actions, spans, config.punctPair, settings, asr)
    }

    private fun winner(logits: FloatArray, floor: Double): Int {
        var peak = Float.NEGATIVE_INFINITY
        var best = 0
        for (i in logits.indices) {
            if (logits[i] > peak) {
                peak = logits[i]
                best = i
            }
        }
        var total = 0.0
        for (v in logits) total += exp((v - peak).toDouble())
        return if (1.0 / total >= floor) best else 0
    }

    private fun casing(raw: String, edit: Int): String {
        if (raw.isEmpty()) return ""
        return when (edit) {
            1 -> raw[0].uppercaseChar() + raw.substring(1)
            2 -> raw[0].lowercaseChar() + raw.substring(1)
            3 -> raw.uppercase()
            else -> raw
        }
    }

    private fun punctuation(core: String, sep: String, edit: Int, nextCore: String?): Pair<String, String> {
        if (edit == 0 || (nextCore == null && (edit == 7 || edit == 8))) return core to sep
        var end = core.length
        while (end > 0 && core[end - 1] in CLOSERS) end--
        var bareEnd = end
        while (bareEnd > 0 && core[bareEnd - 1] in PUNCT_MARKS) bareEnd--
        val bare = core.substring(0, bareEnd)
        val mark = when (edit) {
            2 -> ","
            3 -> "."
            4 -> "?"
            5 -> "!"
            6 -> ":"
            else -> ""
        }
        val out = bare + mark + core.substring(end)
        var gap = sep.filter { it != '—' && it != '–' && it != '-' }
        when (edit) {
            7 -> gap = "\n"
            8 -> gap = "\n- "
            else -> if (gap.isEmpty() && sep.isNotEmpty() && nextCore != null &&
                !nextCore.firstOrNull().let { it != null && Atoms.isCjk(it) } &&
                !bare.lastOrNull().let { it != null && Atoms.isCjk(it) }
            ) {
                gap = " "
            }
        }
        return out to gap
    }

    private fun render(
        atoms: Atoms,
        logits: Array<CleanupLogits>,
        actions: Array<CleanupAction>,
        spans: IntArray,
        pair: PairReadout,
        decode: DecodeSettings,
        asr: CleanupAsr,
    ): String {
        val kept = actions.indices.filter { !actions[it].isDelete }
        val out = StringBuilder(atoms.leading)
        var m = 0
        while (m < kept.size) {
            val start = kept[m]
            var i = start
            var core = atoms.items[i].core
            var consumed = 1
            if (decode.useItn && spans[i] % 2 == 1) {
                var end = i + 1
                while (end < actions.size && spans[end] == spans[i] + 1) end++
                val kind = SPAN_KINDS[(spans[i] - 1) / 2]
                val spanWords = atoms.items.subList(i, end).map { it.core }
                if ((i until end).all { !actions[it].isDelete }) {
                    CleanupItn.formatWithPunctuation(kind, spanWords)?.let { formatted ->
                        core = formatted
                        consumed = end - i
                        i = end - 1
                    }
                }
            }
            val atom = atoms.items[i]
            val next = kept.getOrNull(m + consumed)
            val right = next ?: actions.size
            val seam = right > i + 1
            val features = FloatArray(131)
            System.arraycopy(logits[i].left, 0, features, 0, 64)
            if (next != null) System.arraycopy(logits[next].right, 0, features, 64, 64)
            features[128] = if (seam) 1f else 0f
            features[129] = if (atom.core.endsWith(',') || '—' in atom.trailingSep || '–' in atom.trailingSep || "--" in atom.trailingSep) 1f else 0f
            features[130] = if ((i + 1 until right).any { idx ->
                    val trimmed = atoms.items[idx].core.trimEnd { it in CLOSERS }
                    trimmed.endsWith('.') || trimmed.endsWith('?') || trimmed.endsWith('!')
                }
            ) 1f else 0f

            val scores = FloatArray(9) { edit ->
                var acc = pair.bias[edit]
                val w = pair.weight[edit]
                for (f in 0 until 131) acc += w[f] * features[f]
                acc
            }
            val rawPunct = atom.core.trimEnd { it in CLOSERS }.lastOrNull()?.let { it in RAW_PUNCT_END } == true ||
                '—' in atom.trailingSep || '–' in atom.trailingSep || "--" in atom.trailingSep
            for (edit in 1 until 9) {
                val allowed = if (asr.punctuated) (seam || rawPunct) && edit in 1..4 else seam || (!rawPunct && edit in 2..4)
                if (!allowed || (next == null && (edit == 7 || edit == 8))) scores[edit] = Float.NEGATIVE_INFINITY
            }

            val locked = CleanupSafety.surfaceLocked(core) || (start..i).any { CleanupSafety.surfaceLocked(atoms.items[it].core) }
            val punct = if (locked) 0 else winner(
                scores,
                if (asr.punctuated && !seam) decode.minNonseamPunctEditProb.toDouble() else decode.minPunctEditProb,
            )
            val caseEdit = if (CleanupSafety.caseLocked(core) || (start..i).any { CleanupSafety.caseLocked(atoms.items[it].core) }) {
                0
            } else {
                winner(logits[start].caseLogits, decode.minCaseEditProb)
            }
            val cased = casing(core, caseEdit)
            val trailing = if (next == null && seam) atoms.items.last().trailingSep else atom.trailingSep
            val (finalCore, sep) = punctuation(cased, trailing, punct, next?.let { atoms.items[it].core })
            out.append(finalCore)
            out.append(sep)
            m += consumed
        }
        val rendered = out.toString()
        return if (decode.useItn) CleanupItn.formatClockText(rendered) else rendered
    }
}
