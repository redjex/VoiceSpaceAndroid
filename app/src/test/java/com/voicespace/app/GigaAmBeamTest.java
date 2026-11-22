package com.voicespace.app;

import static org.junit.Assert.*;
import org.junit.Test;

public class GigaAmBeamTest {
    private static float[] logits(double... probabilities) {
        float[] out = new float[probabilities.length];
        for (int i = 0; i < out.length; i++) out[i] = (float) Math.log(probabilities[i]);
        return out;
    }

    @Test public void combinesAlignmentsAndRetainsBestEmissionFrame() throws Exception {
        GigaAmRecognizer.Beam<Integer> beam = new GigaAmRecognizer.Beam<>(0, 4, 1);
        beam.step(0, n -> n == 0 ? logits(.30, .70) : logits(.00001, .99999), (n, token) -> n + 1);
        assertNull(beam.best());
        beam.step(1, n -> n == 0 ? logits(.40, .60) : logits(.00001, .99999), (n, token) -> n + 1);
        // Empty (.42) beats either individual emission alignment (~.30 and .28), but not their sum.
        assertEquals(0, beam.best().token);
        assertEquals(0, beam.best().frame);
        assertNull(beam.best().previous);
    }

    @Test public void runnerUpWithBetterContinuationWins() throws Exception {
        GigaAmRecognizer.Beam<String> beam = new GigaAmRecognizer.Beam<>("", 4, 2);
        beam.step(0, prefix -> {
            if (prefix.isEmpty()) return logits(.51, .48, .01);
            if (prefix.equals("0")) return logits(.33, .33, .34);
            return logits(.001, .001, .998);
        }, (prefix, id) -> prefix + id);
        assertEquals(1, beam.best().token);
        assertNull(beam.best().previous);
    }

    @Test public void repeatsWithinOneFrameAndCapsExpansion() throws Exception {
        GigaAmRecognizer.Beam<Integer> beam = new GigaAmRecognizer.Beam<>(0, 4, 1);
        beam.step(7, n -> n == 3 ? logits(.01, .99) : logits(.99, .01), (n, id) -> {
            assertEquals(0, id);
            assertTrue(n < 3);
            return n + 1;
        });
        int count = 0;
        for (GigaAmRecognizer.Trace p = beam.best(); p != null; p = p.previous) {
            assertEquals(7, p.frame);
            count++;
        }
        assertEquals(3, count);
    }

    @Test public void greedyBlankBiasOnlyInsideRunningSpeechOnLongWindows() {
        int live = AsrBoundary.LIVE_MAX;
        assertEquals(0.75f, GigaAmRecognizer.blankBias(live + 1, 10, 10), 0f); // further tokens of the same frame
        assertEquals(0.75f, GigaAmRecognizer.blankBias(live + 1, 14, 10), 0f);
        assertEquals(0f, GigaAmRecognizer.blankBias(live + 1, 15, 10), 0f); // 200 ms without a token: next one is an onset
        assertEquals(0f, GigaAmRecognizer.blankBias(live + 1, 0, -1), 0f); // nothing emitted yet in this window
        assertEquals(0f, GigaAmRecognizer.blankBias(live + 1, 3, -1), 0f);
        assertEquals(0f, GigaAmRecognizer.blankBias(live, 11, 10), 0f); // live-sized windows stay unbiased
    }

    @Test public void unsupportedWidthRejectedBeforeLoadingModels() {
        assertThrows(IllegalArgumentException.class, () -> new GigaAmRecognizer(null, 2));
    }
}
