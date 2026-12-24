package local.weixindigest;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Automatic clustering of unidentified speaker embeddings from all-day voice capture.
 *
 * Groups recurring unknown voices by cosine similarity, accumulates conversational semantic
 * name hints (from SpeakerSemanticResolver), surfaces high-signal clusters as actionable
 * claim cards inside the Todo tab, and on user confirmation:
 * 1. Enrolls all diverse cluster embeddings into VoiceprintStore (strengthening future accuracy).
 * 2. Retroactively labels all historical segments in that cluster with the claimed speaker name.
 * 3. Re-checks remaining unknown clusters and auto-merges any newly matching ones.
 */
public final class VoiceprintClusterStore {
    private static final float CLUSTER_MERGE_THRESHOLD = 0.54f;
    private static final int MIN_SAMPLES_FOR_TODO_PROMPT = 2;
    private static final int MAX_CLUSTERS = 30;
    private static final int MAX_EMBEDDINGS_PER_CLUSTER = 8;
    private static final int MAX_SAMPLES_PER_CLUSTER = 24;
    private static final Object LOCK = new Object();

    public static final class SampleRef {
        public final String day;
        public final String segId;
        public final long timestampMs;
        public final int durationMs;
        public final String audioPath;
        public final String text;

        public SampleRef(String day, String segId, long timestampMs, int durationMs, String audioPath, String text) {
            this.day = day == null ? "" : day;
            this.segId = segId == null ? "" : segId;
            this.timestampMs = timestampMs;
            this.durationMs = Math.max(0, durationMs);
            this.audioPath = audioPath == null ? "" : audioPath;
            this.text = text == null ? "" : text;
        }

        JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("day", day);
                o.put("segId", segId);
                o.put("timestampMs", timestampMs);
                o.put("durationMs", durationMs);
                o.put("audioPath", audioPath);
                o.put("text", text);
            } catch (Exception ignored) {
            }
            return o;
        }

        static SampleRef fromJson(JSONObject o) {
            if (o == null) return null;
            return new SampleRef(
                    o.optString("day", ""),
                    o.optString("segId", ""),
                    o.optLong("timestampMs", 0L),
                    o.optInt("durationMs", 0),
                    o.optString("audioPath", ""),
                    o.optString("text", ""));
        }
    }

    public static final class UnknownCluster {
        public final String id;
        public long createdMs;
        public long lastSeenMs;
        public boolean dismissed;
        public float[] centroid;
        public final List<float[]> embeddings;
        public final List<SampleRef> samples;
        public final Map<String, Integer> nameVotes;
        public String hintReason;

        public UnknownCluster(
                String id,
                long createdMs,
                long lastSeenMs,
                boolean dismissed,
                float[] centroid,
                List<float[]> embeddings,
                List<SampleRef> samples,
                Map<String, Integer> nameVotes,
                String hintReason) {
            this.id = id == null ? "" : id;
            this.createdMs = createdMs;
            this.lastSeenMs = lastSeenMs;
            this.dismissed = dismissed;
            this.centroid = centroid == null ? new float[0] : centroid;
            this.embeddings = embeddings == null ? new ArrayList<float[]>() : embeddings;
            this.samples = samples == null ? new ArrayList<SampleRef>() : samples;
            this.nameVotes = nameVotes == null ? new HashMap<String, Integer>() : nameVotes;
            this.hintReason = hintReason == null ? "" : hintReason;
        }

        public String topSuggestedName() {
            String bestName = "";
            int bestVotes = 0;
            for (Map.Entry<String, Integer> e : nameVotes.entrySet()) {
                if (e.getKey() == null || e.getKey().trim().isEmpty()) continue;
                int v = e.getValue() != null ? e.getValue() : 0;
                if (v > bestVotes) {
                    bestVotes = v;
                    bestName = e.getKey().trim();
                }
            }
            return bestName;
        }

        public int topSuggestedVotes() {
            String top = topSuggestedName();
            if (top.isEmpty()) return 0;
            Integer v = nameVotes.get(top);
            return v != null ? v : 0;
        }

        /** Picks the clearest playable sample (valid WAV file, longest speech) for user preview. */
        public SampleRef bestPreviewSample() {
            SampleRef bestPlayable = null;
            SampleRef bestAny = null;
            for (int i = samples.size() - 1; i >= 0; i--) {
                SampleRef s = samples.get(i);
                if (s == null) continue;
                if (bestAny == null || s.text.length() > bestAny.text.length()) {
                    bestAny = s;
                }
                if (s.audioPath != null && !s.audioPath.isEmpty() && new File(s.audioPath).isFile()) {
                    if (bestPlayable == null || s.durationMs > bestPlayable.durationMs) {
                        bestPlayable = s;
                    }
                }
            }
            return bestPlayable != null ? bestPlayable : bestAny;
        }

        public String bestPreviewAudioPath() {
            SampleRef s = bestPreviewSample();
            if (s != null && s.audioPath != null && !s.audioPath.isEmpty() && new File(s.audioPath).isFile()) {
                return s.audioPath;
            }
            return "";
        }

        public String bestPreviewExcerpt() {
            SampleRef s = bestPreviewSample();
            if (s == null || s.text == null || s.text.trim().isEmpty()) return "（点击试听原声确认说话人）";
            String t = s.text.trim().replace('\n', ' ');
            return t.length() > 42 ? (t.substring(0, 42) + "…") : t;
        }
    }

    public static final class ClaimResult {
        public final int labeledSegments;
        public final int enrolledSamples;
        public final int mergedClusters;

        public ClaimResult(int labeledSegments, int enrolledSamples, int mergedClusters) {
            this.labeledSegments = labeledSegments;
            this.enrolledSamples = enrolledSamples;
            this.mergedClusters = mergedClusters;
        }
    }

    private VoiceprintClusterStore() {}

    private static File storeFile(Context ctx) {
        return new File(VoiceStore.rootDir(ctx), "unknown_voice_clusters.json");
    }

    public static void recordUnknownEmbedding(
            Context ctx,
            String day,
            String segId,
            long timestampMs,
            int durationMs,
            String audioPath,
            String text,
            float[] rawEmbedding) {
        recordUnknownEmbedding(ctx, day, segId, timestampMs, durationMs, audioPath, text, rawEmbedding, "", "");
    }

    /**
     * Records an unidentified speaker's CAM++ embedding (plus optional conversational semantic
     * candidate hint) and merges it into the closest existing unknown cluster.
     */
    public static void recordUnknownEmbedding(
            Context ctx,
            String day,
            String segId,
            long timestampMs,
            int durationMs,
            String audioPath,
            String text,
            float[] rawEmbedding,
            String suggestedName,
            String hintReason) {
        if (ctx == null || rawEmbedding == null || rawEmbedding.length == 0) return;
        // Skip ultra-short clips (< 1.2s) whose voiceprint embeddings are noisy
        if (durationMs > 0 && durationMs < 1200) return;
        float[] norm = VoiceprintStore.l2Normalize(rawEmbedding);
        if (norm.length == 0) return;
        String cleanHint = suggestedName == null ? "" : suggestedName.trim();
        String cleanReason = hintReason == null ? "" : hintReason.trim();

        synchronized (LOCK) {
            List<UnknownCluster> clusters = loadLocked(ctx);
            UnknownCluster best = null;
            float bestSim = -1f;
            for (UnknownCluster c : clusters) {
                if (c.centroid == null || c.centroid.length != norm.length) continue;
                float sim = VoiceprintStore.cosineDot(norm, c.centroid);
                if (sim > bestSim) {
                    bestSim = sim;
                    best = c;
                }
            }

            SampleRef ref = new SampleRef(day, segId, timestampMs, durationMs, audioPath, text);
            if (best != null && bestSim >= CLUSTER_MERGE_THRESHOLD) {
                boolean exists = false;
                for (SampleRef s : best.samples) {
                    if (s.segId.equals(segId) && s.day.equals(day)) {
                        exists = true;
                        break;
                    }
                }
                if (!exists) {
                    best.samples.add(ref);
                    while (best.samples.size() > MAX_SAMPLES_PER_CLUSTER) {
                        best.samples.remove(0);
                    }
                }
                best.lastSeenMs = Math.max(best.lastSeenMs, timestampMs);
                if (best.embeddings.size() < MAX_EMBEDDINGS_PER_CLUSTER) {
                    best.embeddings.add(norm);
                } else {
                    best.embeddings.remove(0);
                    best.embeddings.add(norm);
                }
                best.centroid = computeCentroid(best.embeddings);
                if (!cleanHint.isEmpty()) {
                    Integer cur = best.nameVotes.get(cleanHint);
                    best.nameVotes.put(cleanHint, (cur != null ? cur : 0) + 1);
                    if (!cleanReason.isEmpty()) best.hintReason = cleanReason;
                }
            } else {
                List<float[]> embs = new ArrayList<float[]>();
                embs.add(norm);
                List<SampleRef> refs = new ArrayList<SampleRef>();
                refs.add(ref);
                Map<String, Integer> votes = new HashMap<String, Integer>();
                if (!cleanHint.isEmpty()) {
                    votes.put(cleanHint, 1);
                }
                String cid = "unk_" + timestampMs + "_" + (int) (Math.random() * 1000);
                clusters.add(new UnknownCluster(
                        cid, timestampMs, timestampMs, false, norm, embs, refs, votes, cleanReason));
            }

            while (clusters.size() > MAX_CLUSTERS) {
                int evictIdx = 0;
                long oldest = Long.MAX_VALUE;
                for (int i = 0; i < clusters.size(); i++) {
                    UnknownCluster c = clusters.get(i);
                    boolean actionable = !c.dismissed
                            && (c.samples.size() >= MIN_SAMPLES_FOR_TODO_PROMPT || !c.topSuggestedName().isEmpty());
                    long score = c.lastSeenMs + (actionable ? 86400000L * 3L : 0L);
                    if (score < oldest) {
                        oldest = score;
                        evictIdx = i;
                    }
                }
                clusters.remove(evictIdx);
            }
            saveLocked(ctx, clusters);
        }
    }

    /**
     * Returns unknown voice clusters ready to be claimed in the Todo tab:
     * either recurring voices (>= 2 merged clips) or any voice with a clear semantic name hint.
     */
    public static List<UnknownCluster> listActionableClusters(Context ctx) {
        if (ctx == null) return new ArrayList<UnknownCluster>();
        synchronized (LOCK) {
            List<UnknownCluster> all = loadLocked(ctx);
            List<UnknownCluster> out = new ArrayList<UnknownCluster>();
            for (UnknownCluster c : all) {
                if (c.dismissed) continue;
                if (c.samples.size() >= MIN_SAMPLES_FOR_TODO_PROMPT || !c.topSuggestedName().isEmpty()) {
                    out.add(c);
                }
            }
            Collections.sort(out, new Comparator<UnknownCluster>() {
                @Override
                public int compare(UnknownCluster a, UnknownCluster b) {
                    int aHint = a.topSuggestedName().isEmpty() ? 0 : 1;
                    int bHint = b.topSuggestedName().isEmpty() ? 0 : 1;
                    if (aHint != bHint) return Integer.compare(bHint, aHint);
                    int cmp = Integer.compare(b.samples.size(), a.samples.size());
                    if (cmp != 0) return cmp;
                    return Long.compare(b.lastSeenMs, a.lastSeenMs);
                }
            });
            return out;
        }
    }

    /**
     * Claims an unknown cluster as a named speaker (new or existing):
     * enrolls all cluster embeddings into VoiceprintStore, retroactively labels all
     * segments in the cluster, and auto-absorbs any other unknown clusters that now match.
     */
    public static ClaimResult claimCluster(Context ctx, String clusterId, String speakerName) {
        if (ctx == null || clusterId == null || speakerName == null || speakerName.trim().isEmpty()) {
            return new ClaimResult(0, 0, 0);
        }
        String cleanName = speakerName.trim();
        List<SampleRef> toBackfill = new ArrayList<SampleRef>();
        int enrolled = 0;
        int merged = 0;

        synchronized (LOCK) {
            List<UnknownCluster> clusters = loadLocked(ctx);
            UnknownCluster target = null;
            for (UnknownCluster c : clusters) {
                if (clusterId.equals(c.id)) {
                    target = c;
                    break;
                }
            }
            if (target == null) return new ClaimResult(0, 0, 0);

            for (float[] emb : target.embeddings) {
                if (emb != null && emb.length > 0) {
                    VoiceprintStore.enrollSample(ctx, cleanName, emb);
                    enrolled++;
                }
            }
            toBackfill.addAll(target.samples);
            clusters.remove(target);
            merged = 1;

            for (int i = clusters.size() - 1; i >= 0; i--) {
                UnknownCluster other = clusters.get(i);
                if (other.centroid == null || other.centroid.length == 0) continue;
                VoiceprintStore.MatchResult mr = VoiceprintStore.identify(
                        ctx, other.centroid, VoiceprintStore.DEFAULT_MATCH_THRESHOLD);
                if (cleanName.equalsIgnoreCase(mr.speaker)) {
                    for (float[] emb : other.embeddings) {
                        if (emb != null && emb.length > 0) {
                            VoiceprintStore.enrollSampleIfDiverse(ctx, cleanName, emb);
                        }
                    }
                    toBackfill.addAll(other.samples);
                    clusters.remove(i);
                    merged++;
                }
            }
            saveLocked(ctx, clusters);
        }

        int labeled = 0;
        for (SampleRef s : toBackfill) {
            if (s == null || s.day.isEmpty() || s.segId.isEmpty()) continue;
            try {
                VoiceStore.updateMediaPlayback(ctx, s.day, s.segId, false);
                VoiceStore.updateSpeaker(ctx, s.day, s.segId, cleanName);
                labeled++;
            } catch (Throwable ignored) {
            }
        }
        return new ClaimResult(labeled, enrolled, merged);
    }

    public static void dismissCluster(Context ctx, String clusterId, boolean markAsMedia) {
        if (ctx == null || clusterId == null) return;
        List<SampleRef> mediaSamples = new ArrayList<SampleRef>();
        synchronized (LOCK) {
            List<UnknownCluster> clusters = loadLocked(ctx);
            for (UnknownCluster c : clusters) {
                if (clusterId.equals(c.id)) {
                    c.dismissed = true;
                    if (markAsMedia) {
                        mediaSamples.addAll(c.samples);
                    }
                    break;
                }
            }
            saveLocked(ctx, clusters);
        }
        if (markAsMedia) {
            for (SampleRef s : mediaSamples) {
                if (s == null || s.day.isEmpty() || s.segId.isEmpty()) continue;
                try {
                    VoiceStore.updateMediaPlayback(ctx, s.day, s.segId, true);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static int reconcileWithKnownProfiles(Context ctx) {
        if (ctx == null) return 0;
        List<SampleRef> matchedRefs = new ArrayList<SampleRef>();
        List<String> matchedNames = new ArrayList<String>();
        synchronized (LOCK) {
            List<UnknownCluster> clusters = loadLocked(ctx);
            boolean changed = false;
            for (int i = clusters.size() - 1; i >= 0; i--) {
                UnknownCluster c = clusters.get(i);
                if (c.dismissed || c.centroid == null || c.centroid.length == 0) continue;
                VoiceprintStore.MatchResult mr = VoiceprintStore.identify(
                        ctx, c.centroid, VoiceprintStore.DEFAULT_MATCH_THRESHOLD);
                if (!mr.speaker.isEmpty()) {
                    for (SampleRef s : c.samples) {
                        matchedRefs.add(s);
                        matchedNames.add(mr.speaker);
                    }
                    clusters.remove(i);
                    changed = true;
                }
            }
            if (changed) saveLocked(ctx, clusters);
        }
        int labeled = 0;
        for (int i = 0; i < matchedRefs.size(); i++) {
            SampleRef s = matchedRefs.get(i);
            String name = matchedNames.get(i);
            if (s == null || s.day.isEmpty() || s.segId.isEmpty()) continue;
            try {
                VoiceStore.updateMediaPlayback(ctx, s.day, s.segId, false);
                VoiceStore.updateSpeaker(ctx, s.day, s.segId, name);
                labeled++;
            } catch (Throwable ignored) {
            }
        }
        return labeled;
    }

    private static float[] computeCentroid(List<float[]> embs) {
        if (embs == null || embs.isEmpty()) return new float[0];
        int dim = embs.get(0).length;
        float[] sum = new float[dim];
        int count = 0;
        for (float[] e : embs) {
            if (e == null || e.length != dim) continue;
            for (int i = 0; i < dim; i++) sum[i] += e[i];
            count++;
        }
        if (count == 0) return new float[0];
        for (int i = 0; i < dim; i++) sum[i] /= count;
        return VoiceprintStore.l2Normalize(sum);
    }

    private static List<UnknownCluster> loadLocked(Context ctx) {
        List<UnknownCluster> out = new ArrayList<UnknownCluster>();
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
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String id = o.optString("id", "");
                if (id.isEmpty()) continue;
                long created = o.optLong("createdMs", 0L);
                long lastSeen = o.optLong("lastSeenMs", created);
                boolean dismissed = o.optBoolean("dismissed", false);
                float[] centroid = parseFloatArray(o.optJSONArray("centroid"));
                List<float[]> embs = new ArrayList<float[]>();
                JSONArray ea = o.optJSONArray("embeddings");
                if (ea != null) {
                    for (int j = 0; j < ea.length(); j++) {
                        float[] v = parseFloatArray(ea.optJSONArray(j));
                        if (v.length > 0) embs.add(v);
                    }
                }
                List<SampleRef> samples = new ArrayList<SampleRef>();
                JSONArray sa = o.optJSONArray("samples");
                if (sa != null) {
                    for (int j = 0; j < sa.length(); j++) {
                        SampleRef sr = SampleRef.fromJson(sa.optJSONObject(j));
                        if (sr != null) samples.add(sr);
                    }
                }
                Map<String, Integer> votes = new HashMap<String, Integer>();
                JSONObject vo = o.optJSONObject("nameVotes");
                if (vo != null) {
                    Iterator<String> keys = vo.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        int cnt = vo.optInt(k, 0);
                        if (k != null && !k.trim().isEmpty() && cnt > 0) {
                            votes.put(k.trim(), cnt);
                        }
                    }
                }
                String hintReason = o.optString("hintReason", "");
                if (centroid.length == 0 && !embs.isEmpty()) {
                    centroid = computeCentroid(embs);
                }
                out.add(new UnknownCluster(
                        id, created, lastSeen, dismissed, centroid, embs, samples, votes, hintReason));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void saveLocked(Context ctx, List<UnknownCluster> clusters) {
        JSONArray arr = new JSONArray();
        try {
            for (UnknownCluster c : clusters) {
                JSONObject o = new JSONObject();
                o.put("id", c.id);
                o.put("createdMs", c.createdMs);
                o.put("lastSeenMs", c.lastSeenMs);
                o.put("dismissed", c.dismissed);
                o.put("centroid", toJsonArray(c.centroid));
                JSONArray ea = new JSONArray();
                for (float[] v : c.embeddings) ea.put(toJsonArray(v));
                o.put("embeddings", ea);
                JSONArray sa = new JSONArray();
                for (SampleRef s : c.samples) sa.put(s.toJson());
                o.put("samples", sa);
                JSONObject vo = new JSONObject();
                for (Map.Entry<String, Integer> e : c.nameVotes.entrySet()) {
                    if (e.getKey() != null && !e.getKey().trim().isEmpty() && e.getValue() != null) {
                        vo.put(e.getKey().trim(), e.getValue().intValue());
                    }
                }
                o.put("nameVotes", vo);
                o.put("hintReason", c.hintReason == null ? "" : c.hintReason);
                arr.put(o);
            }
            File target = storeFile(ctx);
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            File tmp = new File(parent, target.getName() + ".tmp");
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
        } catch (Throwable ignored) {
        }
    }

    private static float[] parseFloatArray(JSONArray ja) {
        if (ja == null || ja.length() == 0) return new float[0];
        float[] out = new float[ja.length()];
        for (int i = 0; i < ja.length(); i++) {
            out[i] = (float) ja.optDouble(i, 0.0);
        }
        return out;
    }

    private static JSONArray toJsonArray(float[] v) {
        JSONArray ja = new JSONArray();
        if (v != null) {
            for (float x : v) {
                try {
                    ja.put((double) x);
                } catch (Exception ignored) {
                }
            }
        }
        return ja;
    }
}
