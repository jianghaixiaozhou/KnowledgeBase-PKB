package local.weixindigest;

/**
 * Pure-Java adaptive noise-floor Voice Activity Detector (VAD) used as a zero-dependency
 * fallback when Silero VAD ONNX model has not been downloaded yet, plus quiet-hours helper.
 */
public final class VoiceVadFilter {
    private double noiseFloorRms = 180.0;
    private int consecutiveSpeechFrames = 0;
    private int consecutiveSilenceFrames = 0;
    private boolean inSpeech = false;

    public void reset() {
        noiseFloorRms = 180.0;
        consecutiveSpeechFrames = 0;
        consecutiveSilenceFrames = 0;
        inSpeech = false;
    }

    /**
     * Evaluates a 16kHz 16-bit PCM frame (typically 32ms = 512 samples).
     * Returns true if the detector currently considers the stream to be in speech.
     */
    public boolean processFrame(short[] samples, int count) {
        if (samples == null || count <= 0) return inSpeech;
        int n = Math.min(count, samples.length);
        double sumSq = 0.0;
        int zeroCrossings = 0;
        short prev = samples[0];
        for (int i = 0; i < n; i++) {
            short s = samples[i];
            sumSq += (double) s * (double) s;
            if (i > 0 && ((prev >= 0 && s < 0) || (prev < 0 && s >= 0))) {
                zeroCrossings++;
            }
            prev = s;
        }
        double rms = Math.sqrt(sumSq / n);
        double zcr = (double) zeroCrossings / n;

        // Speech typically has higher RMS than ambient noise floor and moderate ZCR (0.01 - 0.35).
        double speechThreshold = Math.max(380.0, noiseFloorRms * 2.4);
        boolean frameIsSpeech = rms >= speechThreshold && zcr >= 0.008 && zcr <= 0.42;

        if (!frameIsSpeech) {
            // Slowly adapt ambient noise floor when quiet
            noiseFloorRms = noiseFloorRms * 0.96 + Math.min(rms, 1200.0) * 0.04;
            if (noiseFloorRms < 100.0) noiseFloorRms = 100.0;
        }

        if (frameIsSpeech) {
            consecutiveSpeechFrames++;
            consecutiveSilenceFrames = 0;
            if (consecutiveSpeechFrames >= 3) { // ~96ms sustained speech
                inSpeech = true;
            }
        } else {
            consecutiveSilenceFrames++;
            if (consecutiveSilenceFrames >= 2) {
                consecutiveSpeechFrames = 0;
            }
            if (inSpeech && consecutiveSilenceFrames >= 55) { // ~1.76s silence ends segment
                inSpeech = false;
            }
        }
        return inSpeech;
    }

    public boolean isInSpeech() {
        return inSpeech;
    }

    /**
     * Checks whether the given hour (0-23) falls inside a quiet-hours window [startHour, endHour).
     * Handles overnight wrap-around such as 23 -> 7.
     */
    public static boolean isWithinQuietHours(int currentHour, int startHour, int endHour) {
        int h = ((currentHour % 24) + 24) % 24;
        int s = ((startHour % 24) + 24) % 24;
        int e = ((endHour % 24) + 24) % 24;
        if (s == e) return false;
        if (s < e) {
            return h >= s && h < e;
        }
        return h >= s || h < e;
    }
}
