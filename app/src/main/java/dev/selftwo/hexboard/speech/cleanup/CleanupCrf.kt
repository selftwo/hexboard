package dev.selftwo.hexboard.speech.cleanup

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/** Linear-chain CRF for schema-3 action tagging (15 states) and BIO span decoding (11 states). */
internal class CleanupCrf(
    val start: DoubleArray,
    val end: DoubleArray,
    val trans: Array<DoubleArray>,
) {
    val states get() = start.size

    fun validate(expected: Int) {
        require(
            start.size == expected &&
                end.size == expected &&
                trans.size == expected &&
                trans.all { it.size == expected } &&
                start.all { it.isFinite() } &&
                end.all { it.isFinite() } &&
                trans.all { r -> r.all { it.isFinite() } },
        ) { "Invalid cleanup CRF dimensions or non-finite weights" }
    }

    fun withKeepBias(keepBias: Double): CleanupCrf {
        val nextStart = start.copyOf()
        val nextTrans = Array(states) { i -> trans[i].copyOf() }
        nextStart[0] += keepBias
        for (i in 0 until states) nextTrans[i][0] += keepBias
        return CleanupCrf(nextStart, end.copyOf(), nextTrans)
    }

    fun viterbi(emissions: Array<FloatArray>): IntArray {
        if (emissions.isEmpty()) return IntArray(0)
        val n = emissions.size
        val k = states
        var prev = DoubleArray(k) { j -> start[j] + emissions[0][j] }
        val back = Array(n) { IntArray(k) }
        for (t in 1 until n) {
            val next = DoubleArray(k)
            val row = emissions[t]
            for (j in 0 until k) {
                var bestFrom = 0
                var bestScore = NEG
                for (i in 0 until k) {
                    val s = prev[i] + trans[i][j]
                    if (s > bestScore) {
                        bestScore = s
                        bestFrom = i
                    }
                }
                back[t][j] = bestFrom
                next[j] = bestScore + row[j]
            }
            prev = next
        }
        val path = IntArray(n)
        var lastBest = 0
        var lastScore = NEG
        for (i in 0 until k) {
            val s = prev[i] + end[i]
            if (s > lastScore) {
                lastScore = s
                lastBest = i
            }
        }
        path[n - 1] = lastBest
        for (t in n - 1 downTo 1) path[t - 1] = back[t][path[t]]
        return path
    }

    private fun forward(row: FloatArray, prev: DoubleArray, deletedOnly: Boolean): DoubleArray {
        val k = states
        return DoubleArray(k) { j ->
            if (deletedOnly && j == 0) NEG
            else {
                var acc = NEG
                for (i in 0 until k) acc = lse2(acc, prev[i] + trans[i][j])
                row[j].toDouble() + acc
            }
        }
    }

    fun gated(emissions: Array<FloatArray>, floor: Double): IntArray {
        val path = viterbi(emissions)
        if (path.isEmpty()) return path
        val n = path.size
        val k = states
        val alpha = Array(n) { DoubleArray(k) { NEG } }
        for (j in 0 until k) alpha[0][j] = start[j] + emissions[0][j]
        for (t in 1 until n) alpha[t] = forward(emissions[t], alpha[t - 1], deletedOnly = false)

        val beta = Array(n) { DoubleArray(k) { NEG } }
        beta[n - 1] = end.copyOf()
        for (t in n - 2 downTo 0) {
            val nextRow = emissions[t + 1]
            val nextBeta = beta[t + 1]
            for (i in 0 until k) {
                var acc = NEG
                for (j in 0 until k) acc = lse2(acc, trans[i][j] + nextRow[j] + nextBeta[j])
                beta[t][i] = acc
            }
        }

        var z = NEG
        for (i in 0 until k) z = lse2(z, alpha[n - 1][i] + end[i])
        if (!z.isFinite()) return IntArray(n)

        var a = 0
        while (a < n) {
            if (path[a] == 0) {
                a++
                continue
            }
            var b = a
            while (b < n && path[b] != 0) b++
            var restricted = alpha[a].copyOf()
            restricted[0] = NEG
            for (t in a + 1 until b) restricted = forward(emissions[t], restricted, deletedOnly = true)
            var mass = NEG
            for (j in 1 until k) mass = lse2(mass, restricted[j] + beta[b - 1][j])
            if (exp(mass - z) < floor) {
                for (t in a until b) path[t] = 0
            }
            a = b
        }
        return path
    }

    companion object {
        private const val NEG = Double.NEGATIVE_INFINITY

        private fun lse2(a: Double, b: Double): Double = when {
            a == NEG -> b
            b == NEG -> a
            a >= b -> a + ln(1.0 + exp(b - a))
            else -> b + ln(1.0 + exp(a - b))
        }

        fun zeros(n: Int) = CleanupCrf(DoubleArray(n), DoubleArray(n), Array(n) { DoubleArray(n) })

        fun spanCrf(): CleanupCrf = zeros(11)
    }
}
