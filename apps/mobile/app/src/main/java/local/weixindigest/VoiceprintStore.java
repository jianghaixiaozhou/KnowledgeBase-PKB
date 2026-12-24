package local.weixindigest;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * On-device speaker voiceprint store (inspired by TaoSheng):
 * stores normalized CAM++ speaker embeddings per person and matches utterances via cosine similarity.
 */
public final class VoiceprintStore {
    public static final float DEFAULT_MATCH_THRESHOLD = 0.56f;
    public static final float SEMANTIC_BOOST_THRESHOLD = 0.44f;
    private static final int MAX_SAMPLES_PER_SPEAKER = 32;
    private static final Object LOCK = new Object();

    public static final class SpeakerProfile {
        public final String name;
        public final List<float[]> embeddings;

        public SpeakerProfile(String name, List<float[]> embeddings) {
            this.name = name == null ? "" : name.trim();
            this.embeddings = embeddings == null ? new ArrayList<float[]>() : embeddings;
        }
    }

    public static final class MatchResult {
        public final String speaker;
        public final float score;
        public final float secondBestScore;

        public MatchResult(String speaker, float score) {
            this(speaker, score, 0f);
        }

        public MatchResult(String speaker, float score, float secondBestScore) {
            this.speaker = speaker == null ? "" : speaker;
            this.score = score;
            this.secondBestScore = secondBestScore;
        }
    }

    private VoiceprintStore() {}

    static File storeFile(Context ctx) {
        return new File(VoiceStore.rootDir(ctx), "voiceprints.json");
    }

    static List<SpeakerProfile> loadProfiles(Context ctx) {
        synchronized (LOCK) {
            return loadProfilesLocked(ctx);
        }
    }

    static List<String> listSpeakerNames(Context ctx) {
        synchronized (LOCK) {
            List<SpeakerProfile> profiles = loadProfilesLocked(ctx);
            List<String> names = new ArrayList<String>();
            for (SpeakerProfile p : profiles) {
                if (!p.name.isEmpty()) names.add(p.name);
            }
            return names;
        }
    }

    static void enrollSample(Context ctx, String speakerName, float[] rawEmbedding) {
        if (speakerName == null || speakerName.trim().isEmpty() || rawEmbedding == null || rawEmbedding.length == 0) {
            return;
        }
        String cleanName = speakerName.trim();
        float[] norm = l2Normalize(rawEmbedding);
        synchronized (LOCK) {
            List<SpeakerProfile> profiles = loadProfilesLocked(ctx);
            SpeakerProfile target = null;
            for (SpeakerProfile p : profiles) {
                if (p.name.equalsIgnoreCase(cleanName)) {
                    target = p;
                    break;
                }
            }
            if (target == null) {
                target = new SpeakerProfile(cleanName, new ArrayList<float[]>());
                profiles.add(target);
            }
            target.embeddings.add(norm);
            while (target.embeddings.size() > MAX_SAMPLES_PER_SPEAKER) {
                target.embeddings.remove(0);
            }
            saveProfilesLocked(ctx, profiles);
        }
    }

    /**
     * Adaptive self-learning: adds a high-confidence embedding to an existing speaker only if it
     * brings acoustic diversity (cosine similarity < 0.88 to existing samples), preventing drift.
     */
    static boolean enrollSampleIfDiverse(Context ctx, String speakerName, float[] rawEmbedding) {
        if (speakerName == null || speakerName.trim().isEmpty() || rawEmbedding == null || rawEmbedding.length == 0) {
            return false;
        }
        String cleanName = speakerName.trim();
        float[] norm = l2Normalize(rawEmbedding);
        synchronized (LOCK) {
            List<SpeakerProfile> profiles = loadProfilesLocked(ctx);
            SpeakerProfile target = null;
            for (SpeakerProfile p : profiles) {
                if (p.name.equalsIgnoreCase(cleanName)) {
                    target = p;
                    break;
                }
            }
            if (target == null) return false;
            float maxSim = -1f;
            for (float[] emb : target.embeddings) {
                if (emb != null && emb.length == norm.length) {
                    float sim = cosineDot(norm, emb);
                    if (sim > maxSim) maxSim = sim;
                }
            }
            if (maxSim >= 0.88f) return false;
            target.embeddings.add(norm);
            while (target.embeddings.size() > MAX_SAMPLES_PER_SPEAKER) {
                target.embeddings.remove(0);
            }
            saveProfilesLocked(ctx, profiles);
            return true;
        }
    }

    static boolean deleteSpeaker(Context ctx, String speakerName) {
        if (speakerName == null || speakerName.trim().isEmpty()) return false;
        synchronized (LOCK) {
            List<SpeakerProfile> profiles = loadProfilesLocked(ctx);
            boolean removed = false;
            for (int i = profiles.size() - 1; i >= 0; i--) {
                if (profiles.get(i).name.equalsIgnoreCase(speakerName.trim())) {
                    profiles.remove(i);
                    removed = true;
                }
            }
            if (removed) saveProfilesLocked(ctx, profiles);
            return removed;
        }
    }

    static boolean renameSpeaker(Context ctx, String oldName, String newName) {
        if (oldName == null || newName == null || newName.trim().isEmpty()) return false;
        String cleanOld = oldName.trim();
        String cleanNew = newName.trim();
        synchronized (LOCK) {
            List<SpeakerProfile> profiles = loadProfilesLocked(ctx);
            SpeakerProfile src = null;
            SpeakerProfile dst = null;
            for (SpeakerProfile p : profiles) {
                if (p.name.equalsIgnoreCase(cleanOld)) src = p;
                if (p.name.equalsIgnoreCase(cleanNew)) dst = p;
            }
            if (src == null) return false;
            if (dst != null && dst != src) {
                dst.embeddings.addAll(src.embeddings);
                while (dst.embeddings.size() > MAX_SAMPLES_PER_SPEAKER) {
                    dst.embeddings.remove(0);
                }
                profiles.remove(src);
            } else {
                profiles.remove(src);
                profiles.add(new SpeakerProfile(cleanNew, src.embeddings));
            }
            saveProfilesLocked(ctx, profiles);
            return true;
        }
    }

    static MatchResult identify(Context ctx, float[] rawEmbedding, float threshold) {
        if (rawEmbedding == null || rawEmbedding.length == 0) {
            return new MatchResult("", 0f);
        }
        synchronized (LOCK) {
            return identifyInProfiles(loadProfilesLocked(ctx), rawEmbedding, threshold);
        }
    }

    /**
     * Scores a raw embedding directly against a specific enrolled speaker profile.
     * Returns -1f if the speaker is not yet enrolled.
     */
    static float scoreForSpeaker(Context ctx, String speakerName, float[] rawEmbedding) {
        if (ctx == null || speakerName == null || speakerName.trim().isEmpty()
                || rawEmbedding == null || rawEmbedding.length == 0) {
            return -1f;
        }
        String clean = speakerName.trim();
        float[] query = l2Normalize(rawEmbedding);
        synchronized (LOCK) {
            List<SpeakerProfile> profiles = loadProfilesLocked(ctx);
            for (SpeakerProfile p : profiles) {
                if (p == null || !p.name.equalsIgnoreCase(clean) || p.embeddings.isEmpty()) continue;
                float profileMax = -1f;
                float sum = 0f;
                int valid = 0;
                for (float[] emb : p.embeddings) {
                    if (emb == null || emb.length != query.length) continue;
                    float sim = cosineDot(query, emb);
                    if (sim > profileMax) profileMax = sim;
                    sum += sim;
                    valid++;
                }
                if (valid == 0) return -1f;
                return profileMax * 0.65f + (sum / valid) * 0.35f;
            }
        }
        return -1f;
    }

    /**
     * Checks if the embedding acoustically resembles the user ("我") to prevent attributing
     * the user's own follow-up sentence to the person they just addressed.
     */
    static boolean isLikelyUserSelf(Context ctx, float[] rawEmbedding) {
        float selfScore = scoreForSpeaker(ctx, "我", rawEmbedding);
        return selfScore >= 0.50f;
    }

    /**
     * Pure-logic cosine similarity matcher across speaker profiles (unit-testable).
     */
    public static MatchResult identifyInProfiles(
            List<SpeakerProfile> profiles, float[] rawEmbedding, float threshold) {
        if (profiles == null || profiles.isEmpty() || rawEmbedding == null || rawEmbedding.length == 0) {
            return new MatchResult("", 0f);
        }
        float[] query = l2Normalize(rawEmbedding);
        String bestName = "";
        float bestScore = -1f;
        float secondScore = -1f;
        for (SpeakerProfile p : profiles) {
            if (p == null || p.embeddings.isEmpty()) continue;
            float profileMax = -1f;
            float sum = 0f;
            int valid = 0;
            for (float[] emb : p.embeddings) {
                if (emb == null || emb.length != query.length) continue;
                float sim = cosineDot(query, emb);
                if (sim > profileMax) profileMax = sim;
                sum += sim;
                valid++;
            }
            if (valid == 0) continue;
            // Blend best sample & mean sample so multi-sample speakers stay accurate and stable
            float score = profileMax * 0.65f + (sum / valid) * 0.35f;
            if (score > bestScore) {
                secondScore = bestScore;
                bestScore = score;
                bestName = p.name;
            } else if (score > secondScore) {
                secondScore = score;
            }
        }
        if (bestScore >= threshold) {
            return new MatchResult(bestName, bestScore, Math.max(0f, secondScore));
        }
        return new MatchResult("", Math.max(0f, bestScore), Math.max(0f, secondScore));
    }

    public static float[] l2Normalize(float[] v) {
        if (v == null) return new float[0];
        double sumSq = 0.0;
        for (float x : v) sumSq += (double) x * (double) x;
        double norm = Math.sqrt(sumSq);
        float[] out = new float[v.length];
        if (norm < 1e-12) return out;
        for (int i = 0; i < v.length; i++) {
            out[i] = (float) (v[i] / norm);
        }
        return out;
    }

    public static float cosineDot(float[] a, float[] b) {
        int n = Math.min(a.length, b.length);
        double dot = 0.0;
        for (int i = 0; i < n; i++) {
            dot += (double) a[i] * (double) b[i];
        }
        return (float) dot;
    }

    private static List<SpeakerProfile> loadProfilesLocked(Context ctx) {
        List<SpeakerProfile> out = new ArrayList<SpeakerProfile>();
        File f = storeFile(ctx);
        if (!f.isFile()) return out;
        try {
            FileInputStream fis = new FileInputStream(f);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try {
                byte[] buf = new byte[4096];
                int n;
                while ((n = fis.read(buf)) >= 0) baos.write(buf, 0, n);
            } finally {
                fis.close();
            }
            String raw = new String(baos.toByteArray(), StandardCharsets.UTF_8);
            if (raw.trim().isEmpty()) return out;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String name = obj.optString("name", "").trim();
                JSONArray embsJson = obj.optJSONArray("embeddings");
                if (name.isEmpty() || embsJson == null) continue;
                List<float[]> embs = new ArrayList<float[]>();
                for (int j = 0; j < embsJson.length(); j++) {
                    JSONArray vec = embsJson.optJSONArray(j);
                    if (vec == null || vec.length() == 0) continue;
                    float[] fv = new float[vec.length()];
                    for (int k = 0; k < vec.length(); k++) {
                        fv[k] = (float) vec.optDouble(k, 0.0);
                    }
                    embs.add(fv);
                }
                if (!embs.isEmpty()) {
                    out.add(new SpeakerProfile(name, embs));
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void saveProfilesLocked(Context ctx, List<SpeakerProfile> profiles) {
        JSONArray arr = new JSONArray();
        try {
            for (SpeakerProfile p : profiles) {
                JSONObject obj = new JSONObject();
                obj.put("name", p.name);
                JSONArray embsJson = new JSONArray();
                for (float[] fv : p.embeddings) {
                    JSONArray vec = new JSONArray();
                    for (float x : fv) {
                        vec.put((double) x);
                    }
                    embsJson.put(vec);
                }
                obj.put("embeddings", embsJson);
                arr.put(obj);
            }
            File target = storeFile(ctx);
            File tmp = new File(target.getParentFile(), target.getName() + ".tmp");
            FileOutputStream fos = new FileOutputStream(tmp);
            try {
                fos.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                fos.flush();
            } finally {
                fos.close();
            }
            if (!tmp.renameTo(target)) {
                FileOutputStream fos2 = new FileOutputStream(target);
                try {
                    fos2.write(arr.toString().getBytes(StandardCharsets.UTF_8));
                    fos2.flush();
                } finally {
                    fos2.close();
                }
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Exception ignored) {
        }
    }
}
