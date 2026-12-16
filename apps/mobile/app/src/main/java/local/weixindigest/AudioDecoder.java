package local.weixindigest;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/**
 * Decodes external audio files (M4A, MP3, AAC, OGG, WAV) into 16kHz 16-bit mono WAV
 * using Android's built-in MediaExtractor + MediaCodec so imported recordings (including
 * phone call recordings or TaoSheng exports) can be transcribed by local SenseVoice and CAM++.
 */
public final class AudioDecoder {
    private static final int TARGET_SAMPLE_RATE = 16000;
    private static final int MAX_DECODE_SECONDS = 300; // cap 5 min per imported clip

    private AudioDecoder() {}

    static File decodeUriToWav16kMono(Context ctx, Uri uri, File outWav) throws IOException {
        File tmpSrc = File.createTempFile("arkmind_import_", ".audio", ctx.getCacheDir());
        try {
            copyUriToFile(ctx, uri, tmpSrc);
            return decodeFileToWav16kMono(tmpSrc, outWav);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmpSrc.delete();
        }
    }

    static File decodeFileToWav16kMono(File srcFile, File outWav) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        MediaCodec codec = null;
        try {
            extractor.setDataSource(srcFile.getAbsolutePath());
            int audioTrack = -1;
            MediaFormat format = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    audioTrack = i;
                    format = f;
                    break;
                }
            }
            if (audioTrack < 0 || format == null) {
                throw new IOException("未在文件中找到有效音频轨");
            }
            extractor.selectTrack(audioTrack);
            String mime = format.getString(MediaFormat.KEY_MIME);
            int srcSampleRate = format.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? format.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 16000;
            int srcChannels = format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 1;

            // Fast path: raw PCM WAV
            if ("audio/raw".equals(mime)) {
                ByteArrayOutputStream rawPcm = new ByteArrayOutputStream();
                ByteBuffer buf = ByteBuffer.allocate(16384);
                int maxBytes = srcSampleRate * srcChannels * 2 * MAX_DECODE_SECONDS;
                while (rawPcm.size() < maxBytes) {
                    int n = extractor.readSampleData(buf, 0);
                    if (n < 0) break;
                    byte[] arr = new byte[n];
                    buf.position(0);
                    buf.get(arr, 0, n);
                    rawPcm.write(arr);
                    extractor.advance();
                }
                short[] mono16k = resamplePcm16To16kMono(rawPcm.toByteArray(), srcSampleRate, srcChannels);
                VoiceStore.writeWav16kMono(outWav, mono16k, mono16k.length);
                return outWav;
            }

            codec = MediaCodec.createDecoderByType(mime);
            codec.configure(format, null, null, 0);
            codec.start();

            ByteArrayOutputStream decodedPcm = new ByteArrayOutputStream();
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean inputDone = false;
            boolean outputDone = false;
            int maxDecodedBytes = srcSampleRate * srcChannels * 2 * MAX_DECODE_SECONDS;

            while (!outputDone && decodedPcm.size() < maxDecodedBytes) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(10_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = codec.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            int sampleSize = extractor.readSampleData(inBuf, 0);
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                inputDone = true;
                            } else {
                                long pts = extractor.getSampleTime();
                                codec.queueInputBuffer(inIdx, 0, sampleSize, pts, 0);
                                extractor.advance();
                            }
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 10_000);
                if (outIdx >= 0) {
                    ByteBuffer outBuf = codec.getOutputBuffer(outIdx);
                    if (outBuf != null && info.size > 0) {
                        byte[] chunk = new byte[info.size];
                        outBuf.position(info.offset);
                        outBuf.get(chunk);
                        decodedPcm.write(chunk);
                    }
                    codec.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat outFmt = codec.getOutputFormat();
                    if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                        srcSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    }
                    if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                        srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    }
                }
            }

            short[] mono16k = resamplePcm16To16kMono(decodedPcm.toByteArray(), srcSampleRate, srcChannels);
            if (mono16k.length < 800) {
                throw new IOException("音频解码为空或时长过短");
            }
            VoiceStore.writeWav16kMono(outWav, mono16k, mono16k.length);
            return outWav;
        } finally {
            if (codec != null) {
                try { codec.stop(); } catch (Throwable ignored) {}
                try { codec.release(); } catch (Throwable ignored) {}
            }
            try { extractor.release(); } catch (Throwable ignored) {}
        }
    }

    /**
     * Pure-logic linear resampler + multi-channel downmixer to 16kHz mono PCM16.
     */
    public static short[] resamplePcm16To16kMono(byte[] pcmBytes, int srcRate, int srcChannels) {
        if (pcmBytes == null || pcmBytes.length < 2) return new short[0];
        int ch = Math.max(1, srcChannels);
        int rate = Math.max(8000, srcRate);
        int totalFrames = pcmBytes.length / (2 * ch);
        if (totalFrames <= 0) return new short[0];

        short[] mono = new short[totalFrames];
        for (int i = 0; i < totalFrames; i++) {
            int sum = 0;
            for (int c = 0; c < ch; c++) {
                int off = (i * ch + c) * 2;
                int lo = pcmBytes[off] & 0xff;
                int hi = pcmBytes[off + 1];
                sum += (short) ((hi << 8) | lo);
            }
            mono[i] = (short) (sum / ch);
        }

        if (rate == TARGET_SAMPLE_RATE) {
            return mono;
        }
        int outLen = (int) ((long) totalFrames * TARGET_SAMPLE_RATE / rate);
        if (outLen <= 0) return new short[0];
        short[] out = new short[outLen];
        double ratio = (double) rate / TARGET_SAMPLE_RATE;
        for (int i = 0; i < outLen; i++) {
            double srcPos = i * ratio;
            int idx = (int) srcPos;
            double frac = srcPos - idx;
            int s0 = mono[Math.min(idx, totalFrames - 1)];
            int s1 = mono[Math.min(idx + 1, totalFrames - 1)];
            out[i] = (short) Math.round(s0 + (s1 - s0) * frac);
        }
        return out;
    }

    private static void copyUriToFile(Context ctx, Uri uri, File dst) throws IOException {
        InputStream is = ctx.getContentResolver().openInputStream(uri);
        if (is == null) throw new IOException("无法读取所选音频文件");
        FileOutputStream fos = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) >= 0) {
                fos.write(buf, 0, n);
            }
            fos.flush();
        } finally {
            try { fos.close(); } catch (Exception ignored) {}
            try { is.close(); } catch (Exception ignored) {}
        }
    }
}
