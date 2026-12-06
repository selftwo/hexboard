package dev.selftwo.hexboard.speech.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class HexCleanupTaggerTest {

    @Test
    fun atomsLosslessRoundtrip() {
        val cases = listOf(
            "So—um—the",
            "a--um–b",
            "--no-verify follow-up",
            "https://x.test/a--b?q=1 a@b.test",
            "  “hello,”\tworld!  ",
        )
        for (text in cases) {
            val atoms = Atoms.parse(text)
            val rebuilt = buildString {
                append(atoms.leading)
                for (a in atoms.items) {
                    append(a.core)
                    append(a.trailingSep)
                }
            }
            assertEquals(text, rebuilt)
        }
    }

    @Test
    fun itnFormatsNumbersUnitsEmailsUrlsCodeAndClocks() {
        assertEquals("$250", CleanupItn.format(CleanupItn.Kind.Number, listOf("two", "hundred", "fifty", "dollars")))
        assertEquals("42.50", CleanupItn.format(CleanupItn.Kind.Number, listOf("forty", "two", "point", "five", "oh")))
        assertEquals("250 milliseconds", CleanupItn.format(CleanupItn.Kind.Unit, listOf("two", "hundred", "fifty", "milliseconds")))
        assertEquals("priya@example.com", CleanupItn.format(CleanupItn.Kind.Email, listOf("priya", "at", "example", "dot", "com")))
        assertEquals("example.com/docs", CleanupItn.format(CleanupItn.Kind.Url, listOf("example", "dot", "com", "slash", "docs")))
        assertEquals("useState", CleanupItn.format(CleanupItn.Kind.Code, listOf("use", "state")))
        assertEquals("Let's meet at 2:30.", CleanupItn.formatClockText("Let's meet at 2.30."))
        assertEquals("Memory peaked at 2.30 GB", CleanupItn.formatClockText("Memory peaked at 2.30 GB"))
    }

    @Test
    fun safetyProtectsNegationsProtectedTermsAndQuotativeLike() {
        val words = listOf("I", "was", "like", "no", "not", "without", "Hexboard")
        val actions = Array(words.size) { CleanupAction.DeleteFiller }
        val paired = BooleanArray(words.size) { false }
        val restored = CleanupSafety.enforce(words, actions, paired, ProtectedTerms.of(listOf("Hexboard")))
        assertEquals(words.size, restored)
        assertTrue(actions.all { it == CleanupAction.Keep })
    }

    @Test
    fun crfViterbiAndGatedRespectFloor() {
        val crf = CleanupCrf.zeros(15)
        val e0 = FloatArray(15) { -5f }.apply { this[0] = 0f }
        val e1 = FloatArray(15) { -5f }.apply { this[3] = 2.0f; this[0] = 0f }
        val emissions = arrayOf(e0, e1, e0)
        val viterbi = crf.viterbi(emissions)
        assertEquals(3, viterbi[1])
        val gatedStrict = crf.gated(emissions, floor = 0.99)
        assertEquals(0, gatedStrict[1])
    }

    @Test
    fun realOnnxCleanupModelInferenceWorksIfPresent() {
        val envPath = System.getenv("HEXBOARD_CLEANUP_TEST_DIR")
        val candidate = envPath?.let(::File)
            ?: File("/home/ben/.t3/userdata/providers/antigravity/ac0a3dfd6dddb20962cecff6ee5fe65e19d3923be20e52c5ab52ff877f7e4c32/antigravity-acp/brain/b1dcb4d5-cd6a-47fc-a086-a4c215fd2429/scratch/cleanup-v3-inspect/cleanup-v3")
        assumeTrue("Skipping real ONNX test: cleanup-v3 bundle not present at ${candidate.path}", OnnxCleanupTagger.isPresent(candidate))

        OnnxCleanupTagger.load(candidate).use { tagger ->
            val fillerCleaned = tagger.clean(
                "Um so I was going to send the notes at 2.30.",
                asr = CleanupAsr.Qwen3,
                casual = false,
            )
            assertFalse("Expected filler removal in: $fillerCleaned", fillerCleaned.lowercase().contains("um "))
            assertTrue("Expected clock formatting in: $fillerCleaned", fillerCleaned.contains("2:30"))

            val negationKept = tagger.clean(
                "No I do not want to delete Hexboard.",
                asr = CleanupAsr.Qwen3,
                casual = false,
                protectedWords = listOf("Hexboard"),
            )
            assertTrue("Expected negation preserved in: $negationKept", negationKept.lowercase().contains("not"))
            assertTrue("Expected protected term preserved in: $negationKept", negationKept.contains("Hexboard"))

            val parakeetPunct = tagger.clean(
                "can you check if the build passed tomorrow",
                asr = CleanupAsr.Parakeet,
                casual = false,
            )
            assertNotNull(parakeetPunct)
            assertTrue(parakeetPunct.isNotBlank())
        }
    }
}
