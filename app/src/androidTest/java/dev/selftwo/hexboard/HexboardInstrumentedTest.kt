package dev.selftwo.hexboard

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.selftwo.hexboard.keyboard.KeyColor
import dev.selftwo.hexboard.keyboard.KeyPaints
import dev.selftwo.hexboard.speech.DictationLanguage
import dev.selftwo.hexboard.speech.SpeechOptions
import dev.selftwo.hexboard.speech.SpokenText
import dev.selftwo.hexboard.speech.Style
import dev.selftwo.hexboard.speech.Whisper
import dev.selftwo.hexboard.speech.cleanup.CleanupAsr
import dev.selftwo.hexboard.speech.cleanup.CleanupModelStore
import dev.selftwo.hexboard.speech.cleanup.OnnxCleanupTagger
import dev.selftwo.hexboard.typing.KeyPoint
import dev.selftwo.hexboard.typing.SpatialDecoder
import dev.selftwo.hexboard.typing.TypingModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(AndroidJUnit4::class)
class HexboardInstrumentedTest {

    @Test
    fun materialYouPaintsResolveDistinctSystemColors() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val paints = KeyPaints(ctx, KeyColor.MaterialYou)
        assertNotEquals(0, paints.keyboard)
        assertNotEquals(0, paints.key)
        assertNotEquals(0, paints.modifier)
        assertNotEquals(0, paints.stripAccent)
        assertNotEquals(paints.keyboard, paints.key)
    }

    @Test
    fun typingModelAndSpatialDecoderLoadOnAndroid() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val model = TypingModel.sharedAsset(ctx.assets, "en")
        assertTrue(model.index("hello") >= 0)
        assertTrue(model.index("keyboard") >= 0)
        val decoder = SpatialDecoder(model)
        assertNotNull(decoder.swipe)
        assertNotNull(KeyPoint(100.0, 100.0))
    }

    @Test
    fun bundledWhisperAssetTranscribedJfkAndNeuralCleanupRunsOnAndroid() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val wavBytes = ctx.assets.open("speed-test.wav").use { it.readBytes() }
        // Standard 44-byte PCM16 mono 16kHz WAV header
        val dataBytes = wavBytes.size - 44
        val pcm = ShortArray(dataBytes / 2)
        ByteBuffer.wrap(wavBytes, 44, dataBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)

        val handle = Whisper.load(ctx.assets, null)
        assertTrue("Expected non-zero Whisper handle", handle != 0L)
        val rawTranscript = try {
            val bytes = Whisper.decode(handle, false, pcm, pcm.size, 2, "en", false, null, 1L)
            assertNotNull("Expected Whisper decode output", bytes)
            bytes!!.decodeToString().trim()
        } finally {
            Whisper.free(handle)
        }
        assertTrue(
            "Expected JFK speech keywords in Whisper output: $rawTranscript",
            rawTranscript.lowercase().contains("country") || rawTranscript.lowercase().contains("ask"),
        )

        val folder = CleanupModelStore.folder(ctx)
        if (OnnxCleanupTagger.isPresent(folder)) {
            val cleaned = SpokenText.format(
                rawTranscript,
                SpeechOptions(Style.Polished, DictationLanguage.English, clean = true, translate = false),
            ) { spoken ->
                OnnxCleanupTagger.cleanIfReady(
                    folder = folder,
                    text = spoken,
                    asr = CleanupAsr.Qwen3,
                    casual = false,
                    protectedWords = listOf("Americans"),
                )
            }
            assertTrue("Expected non-empty cleaned transcript", cleaned.isNotBlank())
            assertTrue("Expected formatted sentence ending", cleaned.endsWith(".") || cleaned.endsWith("!") || cleaned.endsWith("?"))

            val disfluent = OnnxCleanupTagger.cleanIfReady(
                folder = folder,
                text = "Um so I was going to send the notes at 2.30.",
                asr = CleanupAsr.Qwen3,
                casual = false,
                protectedWords = listOf("Hexboard"),
            )
            assertNotNull(disfluent)
            assertFalse("Expected filler removed in: $disfluent", disfluent!!.lowercase().contains("um "))
            assertTrue("Expected clock ITN in: $disfluent", disfluent.contains("2:30"))
        }
    }
}
