package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import kotlin.random.Random

class SpeechPhraseBufferTest {
    private class Baseline {
        private var phrase = FloatArray(480000)
        private var length = 0

        fun append(samples: FloatArray) {
            val n = samples.size
            if (length + n > phrase.size) phrase = phrase.copyOf(phrase.size * 2)
            System.arraycopy(samples, 0, phrase, length, n)
            length += n
        }

        fun keepLast(keep: Int) {
            if (length > keep) {
                System.arraycopy(phrase, length - keep, phrase, 0, keep)
                length = keep
            }
        }

        fun snapshot(): FloatArray = phrase.copyOf(length)

        fun clear() {
            length = 0
        }
    }

    private fun pair(): Pair<Baseline, SpeechPhraseBuffer> = Baseline() to SpeechPhraseBuffer(8512, 480000)

    private fun assertBits(expected: FloatArray, actual: FloatArray) {
        assertEquals(expected.size, actual.size)
        for (i in expected.indices) if (expected[i].toRawBits() != actual[i].toRawBits()) fail("sample $i")
    }

    @Test fun exactPrerollIncludingTheWindowWhereSpeechStarts() {
        val (old, new) = pair()
        repeat(500) { i ->
            val samples = FloatArray(if (i%7==0) 173 else 512) { j -> (i*512+j).toFloat() }
            old.append(samples)
            new.append(samples)
            old.keepLast(8000)
            new.keepLast(8000)
            if (i%19==0) assertBits(old.snapshot(), new.snapshot())
        }
        val firstSpeech = FloatArray(512) { -it.toFloat() }
        old.append(firstSpeech)
        new.append(firstSpeech)
        assertEquals(8512, new.snapshot().size)
        assertBits(old.snapshot(), new.snapshot())
        old.clear()
        new.clear()
        assertBits(old.snapshot(), new.snapshot())
    }

    @Test fun growthBeyondThirtySecondsPreservesWrappedSamplesAndSnapshotIndependence() {
        val (old, new) = pair()
        repeat(120) { i ->
            val samples = FloatArray(512) { j -> (i*512+j).toFloat() }
            old.append(samples)
            new.append(samples)
            old.keepLast(8000)
            new.keepLast(8000)
        }
        val heldOld = old.snapshot()
        val heldNew = new.snapshot()
        repeat(1050) { i ->
            val samples = FloatArray(512) { j -> Float.fromBits((i*512+j) xor 0x80000000.toInt()) }
            old.append(samples)
            new.append(samples)
            if (i in listOf(0, 921, 1049)) assertBits(old.snapshot(), new.snapshot())
        }
        assertBits(heldOld, heldNew)
        old.clear()
        new.clear()
        val special = floatArrayOf(-0.0f, 0.0f, Float.fromBits(0x7fc12345), Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)
        old.append(special)
        new.append(special)
        assertBits(old.snapshot(), new.snapshot())
        assertBits(heldOld, heldNew)
    }

    @Test fun mixedVadControlTraceMatchesEveryPartialFinalAndFlushSnapshot() {
        val (old, new) = pair()
        var speaking = false
        val oldWaiting = ArrayList<FloatArray>()
        val newWaiting = ArrayList<FloatArray>()
        val random = Random(7492)
        repeat(2000) { i ->
            if (i%149==0) {
                old.clear()
                new.clear()
                oldWaiting.clear()
                newWaiting.clear()
                speaking = false
            }
            val samples = FloatArray(random.nextInt(1, 513)) { Float.fromBits(random.nextInt()) }
            old.append(samples)
            new.append(samples)
            val detected = i%97 in 25..58
            if (detected) speaking = true else if (!speaking) {
                old.keepLast(8000)
                new.keepLast(8000)
            }
            if (speaking && i%5==0) assertBits(old.snapshot(), new.snapshot())
            if (i%97==68 || i%137==14) {
                oldWaiting += old.snapshot()
                newWaiting += new.snapshot()
                old.clear()
                new.clear()
                speaking = false
            }
            if (i%113==0) {
                assertEquals(oldWaiting.size, newWaiting.size)
                for (j in oldWaiting.indices) assertBits(oldWaiting[j], newWaiting[j])
                oldWaiting.clear()
                newWaiting.clear()
            }
            if (i%43==0) assertBits(old.snapshot(), new.snapshot())
        }
        assertEquals(oldWaiting.size, newWaiting.size)
        for (j in oldWaiting.indices) assertBits(oldWaiting[j], newWaiting[j])
        assertBits(old.snapshot(), new.snapshot())
    }
}
