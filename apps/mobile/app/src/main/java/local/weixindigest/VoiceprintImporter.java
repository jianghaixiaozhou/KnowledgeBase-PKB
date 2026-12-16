package local.weixindigest;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.util.Base64;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Imports speaker voiceprints from:
 * 1) Incremental volume ZIP archives (e.g. resound-YYYY-MM-DD.zip -> resound-state.zip -> rows.jsonl),
 *    supporting both plain and RESOUND-ENC-1 encrypted archives;
 * 2) Direct state ZIP (resound-state.zip -> rows.jsonl) or raw rows.jsonl;
 * 3) Legacy ZIP containing databases/capture.db or raw SQLite .db;
 * 4) ArkMind voiceprints.json.
 */
public final class VoiceprintImporter {
    private static final byte[] ENC_MAGIC = "RESOUND-ENC-1\n".getBytes(StandardCharsets.US_ASCII);
    private static final int ENC_HEADER_LEN = ENC_MAGIC.length + 16 + 12; // magic + 16B salt + 12B nonce
    private static final int PBKDF2_ITERS = 210_000;
    private static final float DEDUP_COSINE_THRESHOLD = 0.995f;

    public static final class ImportResult {
        public final boolean ok;
        public final boolean needPassphrase;
        public final int peopleCount;
        public final int samplesAdded;
        public final List<String> speakerNames;
        public final String message;

        private ImportResult(
                boolean ok, boolean needPassphrase, int peopleCount,
                int samplesAdded, List<String> speakerNames, String message) {
            this.ok = ok;
            this.needPassphrase = needPassphrase;
            this.peopleCount = peopleCount;
            this.samplesAdded = samplesAdded;
            this.speakerNames = speakerNames == null ? new ArrayList<String>() : speakerNames;
            this.message = message == null ? "" : message;
        }

        static ImportResult success(int people, int samples, List<String> names) {
            StringBuilder sb = new StringBuilder();
            sb.append("成功导入 ").append(people).append(" 位人物，共 ").append(samples).append(" 条声纹样本");
            if (names != null && !names.isEmpty()) {
                sb.append("（");
                for (int i = 0; i < Math.min(6, names.size()); i++) {
                    if (i > 0) sb.append("、");
                    sb.append(names.get(i));
                }
                if (names.size() > 6) sb.append(" 等");
                sb.append("）");
            }
            return new ImportResult(true, false, people, samples, names, sb.toString());
        }

        static ImportResult needPassphrase(String msg) {
            return new ImportResult(false, true, 0, 0, null, msg);
        }

        static ImportResult error(String msg) {
            return new ImportResult(false, false, 0, 0, null, msg);
        }
    }

    private VoiceprintImporter() {}

    /** Pure-logic check for RESOUND-ENC-1 encrypted archive magic header. */
    public static boolean isEncryptedHeader(byte[] headerBytes) {
        if (headerBytes == null || headerBytes.length < ENC_MAGIC.length) return false;
        for (int i = 0; i < ENC_MAGIC.length; i++) {
            if (headerBytes[i] != ENC_MAGIC[i]) return false;
        }
        return true;
    }

    /** Pure-logic little-endian float32 BLOB decoder (192-dim CAM++ embeddings). */
    public static float[] decodeFloatVectorLE(byte[] blob) {
        if (blob == null || blob.length < 64 * 4 || (blob.length % 4) != 0) {
            return null;
        }
        int dims = blob.length / 4;
        ByteBuffer buf = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN);
        float[] vec = new float[dims];
        double sumSq = 0.0;
        for (int i = 0; i < dims; i++) {
            float v = buf.getFloat();
            if (Float.isNaN(v) || Float.isInfinite(v)) return null;
            vec[i] = v;
            sumSq += (double) v * (double) v;
        }
        if (sumSq < 1e-10) return null;
        return vec;
    }

    /**
     * Pure-logic parser for rows.jsonl (voiceprint_people + voiceprint_samples with base64 blob).
     * Returns map of speakerName -> list of decoded float[] vectors.
     */
    public static Map<String, List<float[]>> parseRowsJsonlText(String jsonlText) {
        Map<String, List<float[]>> out = new LinkedHashMap<String, List<float[]>>();
        if (jsonlText == null || jsonlText.trim().isEmpty()) return out;

        Map<Long, String> personNames = new HashMap<Long, String>();
        personNames.put(0L, "我");
        List<JSONObject> sampleObjs = new ArrayList<JSONObject>();

        String[] lines = jsonlText.split("\\r?\\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || !trimmed.startsWith("{")) continue;
            try {
                JSONObject obj = new JSONObject(trimmed);
                String table = obj.optString("table", "");
                JSONObject vals = obj.optJSONObject("values");
                if (vals == null) continue;
                if ("voiceprint_people".equals(table)) {
                    long id = vals.optLong("id", -1L);
                    String name = vals.optString("name", "").trim();
                    if (id >= 0 && !name.isEmpty()) {
                        personNames.put(id, name);
                    }
                } else if ("voiceprint_samples".equals(table)) {
                    sampleObjs.add(vals);
                }
            } catch (Exception ignored) {
            }
        }

        for (JSONObject vals : sampleObjs) {
            long pid = vals.optLong("personId", 0L);
            String b64 = null;
            Object vecObj = vals.opt("vector");
            if (vecObj instanceof JSONObject) {
                b64 = ((JSONObject) vecObj).optString("blob", "");
            } else if (vecObj instanceof String) {
                b64 = (String) vecObj;
            }
            if (b64 == null || b64.isEmpty()) continue;
            byte[] raw = decodeBase64Flexible(b64);
            float[] vec = decodeFloatVectorLE(raw);
            if (vec == null) continue;
            String name = personNames.get(pid);
            if (name == null || name.isEmpty()) {
                name = (pid == 0L) ? "我" : ("人物" + pid);
            }
            List<float[]> list = out.get(name);
            if (list == null) {
                list = new ArrayList<float[]>();
                out.put(name, list);
            }
            list.add(vec);
        }
        return out;
    }

    /** Works on both Android runtime and pure-JVM unit tests. */
    private static byte[] decodeBase64Flexible(String b64) {
        try {
            return Base64.decode(b64, Base64.DEFAULT);
        } catch (Throwable t) {
            try {
                Class<?> cls = Class.forName("java.util.Base64");
                Object decoder = cls.getMethod("getDecoder").invoke(null);
                return (byte[]) decoder.getClass().getMethod("decode", String.class).invoke(decoder, b64);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    public static ImportResult importFromUri(Context ctx, Uri uri, String optionalPassphrase) {
        if (ctx == null || uri == null) {
            return ImportResult.error("未选择有效文件");
        }
        File tempIn = new File(ctx.getCacheDir(), "vp_import_in_" + System.currentTimeMillis() + ".bin");
        File tempDecrypted = null;
        File tempStateZip = null;
        File tempStateDec = null;
        File tempJsonl = null;
        File tempDb = null;
        File tempJson = null;
        try {
            copyUriToFile(ctx, uri, tempIn);
            if (!tempIn.isFile() || tempIn.length() < 16) {
                return ImportResult.error("所选文件为空或无法读取");
            }

            File working = tempIn;
            byte[] head = readHeadBytes(working, 32);
            if (isEncryptedHeader(head)) {
                if (optionalPassphrase == null || optionalPassphrase.isEmpty()) {
                    return ImportResult.needPassphrase("该声纹包已加密，请输入备份口令以解密导入");
                }
                tempDecrypted = new File(ctx.getCacheDir(), "vp_import_dec_" + System.currentTimeMillis() + ".zip");
                try {
                    decryptResoundArchive(working, tempDecrypted, optionalPassphrase);
                } catch (AEADBadTagException bad) {
                    return ImportResult.needPassphrase("备份口令不正确，请重新输入");
                } catch (Exception e) {
                    return ImportResult.error("解密失败：" + e.getMessage());
                }
                working = tempDecrypted;
                head = readHeadBytes(working, 32);
            }

            // Case 1: ZIP archive (PK\x03\x04)
            if (isZipHeader(head)) {
                long ts = System.currentTimeMillis();
                tempStateZip = new File(ctx.getCacheDir(), "vp_state_" + ts + ".zip");
                tempJsonl = new File(ctx.getCacheDir(), "vp_rows_" + ts + ".jsonl");
                tempDb = new File(ctx.getCacheDir(), "vp_capture_" + ts + ".db");
                tempJson = new File(ctx.getCacheDir(), "vp_export_" + ts + ".json");

                String foundKind = inspectAndExtractZip(working, tempStateZip, tempJsonl, tempDb, tempJson);
                if ("state_zip".equals(foundKind)) {
                    File innerZip = tempStateZip;
                    byte[] innerHead = readHeadBytes(innerZip, 32);
                    if (isEncryptedHeader(innerHead)) {
                        if (optionalPassphrase == null || optionalPassphrase.isEmpty()) {
                            return ImportResult.needPassphrase("该声纹包已加密，请输入备份口令以解密导入");
                        }
                        tempStateDec = new File(ctx.getCacheDir(), "vp_state_dec_" + ts + ".zip");
                        try {
                            decryptResoundArchive(innerZip, tempStateDec, optionalPassphrase);
                        } catch (AEADBadTagException bad) {
                            return ImportResult.needPassphrase("备份口令不正确，请重新输入");
                        } catch (Exception e) {
                            return ImportResult.error("解密失败：" + e.getMessage());
                        }
                        innerZip = tempStateDec;
                    }
                    String innerKind = inspectAndExtractZip(innerZip, null, tempJsonl, tempDb, tempJson);
                    if ("jsonl".equals(innerKind)) {
                        return importFromRowsJsonlFile(ctx, tempJsonl);
                    } else if ("db".equals(innerKind)) {
                        return importFromSqliteDb(ctx, tempDb);
                    } else if ("json".equals(innerKind)) {
                        return importFromJsonFile(ctx, tempJson);
                    }
                    return ImportResult.error("状态包内未找到声纹数据（rows.jsonl）");
                } else if ("jsonl".equals(foundKind)) {
                    return importFromRowsJsonlFile(ctx, tempJsonl);
                } else if ("db".equals(foundKind)) {
                    return importFromSqliteDb(ctx, tempDb);
                } else if ("json".equals(foundKind)) {
                    return importFromJsonFile(ctx, tempJson);
                } else {
                    return ImportResult.error("压缩包内未找到声纹数据（rows.jsonl / capture.db）");
                }
            }

            // Case 2: Raw SQLite database ("SQLite format 3\0")
            String headAscii = new String(head, 0, Math.min(16, head.length), StandardCharsets.US_ASCII);
            if (headAscii.startsWith("SQLite format 3")) {
                return importFromSqliteDb(ctx, working);
            }

            // Case 3: Raw JSONL or JSON voiceprints export
            String trimmedStart = new String(head, StandardCharsets.UTF_8).trim();
            if (trimmedStart.startsWith("{")) {
                return importFromRowsJsonlFile(ctx, working);
            }
            if (trimmedStart.startsWith("[")) {
                return importFromJsonFile(ctx, working);
            }

            return ImportResult.error("不支持的文件格式，请选择导出的 .zip 声纹压缩包");
        } catch (Exception e) {
            return ImportResult.error("导入声纹失败：" + e.getMessage());
        } finally {
            safeDelete(tempIn);
            safeDelete(tempDecrypted);
            safeDelete(tempStateZip);
            safeDelete(tempStateDec);
            safeDelete(tempJsonl);
            safeDelete(tempJson);
            if (tempDb != null) {
                safeDelete(tempDb);
                safeDelete(new File(tempDb.getAbsolutePath() + "-wal"));
                safeDelete(new File(tempDb.getAbsolutePath() + "-shm"));
            }
        }
    }

    private static boolean isZipHeader(byte[] head) {
        return head != null && head.length >= 4
                && head[0] == 'P' && head[1] == 'K' && head[2] == 3 && head[3] == 4;
    }

    private static void safeDelete(File f) {
        if (f != null && f.exists()) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    private static void decryptResoundArchive(File src, File dst, String passphrase) throws Exception {
        FileInputStream fis = new FileInputStream(src);
        try {
            DataInputStream dis = new DataInputStream(fis);
            byte[] header = new byte[ENC_HEADER_LEN];
            dis.readFully(header);
            if (!isEncryptedHeader(header)) {
                throw new IOException("非有效加密格式");
            }
            byte[] salt = new byte[16];
            byte[] nonce = new byte[12];
            System.arraycopy(header, ENC_MAGIC.length, salt, 0, 16);
            System.arraycopy(header, ENC_MAGIC.length + 16, nonce, 0, 12);

            PBEKeySpec spec = new PBEKeySpec(passphrase.toCharArray(), salt, PBKDF2_ITERS, 256);
            byte[] keyBytes;
            try {
                keyBytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                        .generateSecret(spec).getEncoded();
            } finally {
                spec.clearPassword();
            }
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            try {
                cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(keyBytes, "AES"), new GCMParameterSpec(128, nonce));
                cipher.updateAAD(header);
            } finally {
                java.util.Arrays.fill(keyBytes, (byte) 0);
            }

            FileOutputStream fos = new FileOutputStream(dst);
            try {
                byte[] buf = new byte[32768];
                int n;
                while ((n = fis.read(buf)) >= 0) {
                    if (n == 0) continue;
                    byte[] out = cipher.update(buf, 0, n);
                    if (out != null && out.length > 0) fos.write(out);
                }
                byte[] fin = cipher.doFinal();
                if (fin != null && fin.length > 0) fos.write(fin);
                fos.flush();
            } finally {
                fos.close();
            }
        } finally {
            fis.close();
        }
    }

    private static String inspectAndExtractZip(
            File zipFile, File outStateZip, File outJsonl, File outDb, File outJson) throws IOException {
        ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile));
        try {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/');
                String lower = name.toLowerCase();
                if (outStateZip != null && (lower.equals("resound-state.zip") || lower.endsWith("/resound-state.zip"))) {
                    writeStreamToFile(zis, outStateZip);
                    return "state_zip";
                }
                if (outJsonl != null && (lower.equals("rows.jsonl") || lower.endsWith("/rows.jsonl"))) {
                    writeStreamToFile(zis, outJsonl);
                    return "jsonl";
                }
                if (outDb != null && (lower.endsWith("capture.db") || lower.endsWith(".db"))) {
                    writeStreamToFile(zis, outDb);
                    return "db";
                }
                if (outJson != null && lower.endsWith("voiceprints.json")) {
                    writeStreamToFile(zis, outJson);
                    return "json";
                }
            }
        } finally {
            zis.close();
        }
        return "";
    }

    private static ImportResult importFromRowsJsonlFile(Context ctx, File jsonlFile) {
        try {
            StringBuilder sb = new StringBuilder();
            BufferedReader br = new BufferedReader(
                    new InputStreamReader(new FileInputStream(jsonlFile), StandardCharsets.UTF_8));
            try {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            } finally {
                br.close();
            }
            Map<String, List<float[]>> parsed = parseRowsJsonlText(sb.toString());
            if (parsed.isEmpty()) {
                return ImportResult.error("声纹数据文件中暂无有效的声纹样本记录");
            }
            return mergeImportedVectors(ctx, parsed);
        } catch (Exception e) {
            return ImportResult.error("解析声纹数据失败：" + e.getMessage());
        }
    }

    private static ImportResult mergeImportedVectors(Context ctx, Map<String, List<float[]>> parsed) {
        List<VoiceprintStore.SpeakerProfile> existing = VoiceprintStore.loadProfiles(ctx);
        Map<String, List<float[]>> seenByPerson = new HashMap<String, List<float[]>>();
        for (VoiceprintStore.SpeakerProfile ep : existing) {
            seenByPerson.put(ep.name.toLowerCase(), new ArrayList<float[]>(ep.embeddings));
        }

        int addedSamples = 0;
        Set<String> importedPeople = new LinkedHashSet<String>();
        for (Map.Entry<String, List<float[]>> entry : parsed.entrySet()) {
            String name = entry.getKey();
            List<float[]> vectors = entry.getValue();
            if (name == null || name.isEmpty() || vectors == null || vectors.isEmpty()) continue;

            String key = name.toLowerCase();
            List<float[]> seen = seenByPerson.get(key);
            if (seen == null) {
                seen = new ArrayList<float[]>();
                seenByPerson.put(key, seen);
            }
            for (float[] vec : vectors) {
                float[] norm = VoiceprintStore.l2Normalize(vec);
                boolean dup = false;
                for (float[] prev : seen) {
                    if (prev != null && prev.length == norm.length
                            && VoiceprintStore.cosineDot(prev, norm) >= DEDUP_COSINE_THRESHOLD) {
                        dup = true;
                        break;
                    }
                }
                if (dup) {
                    importedPeople.add(name);
                    continue;
                }
                VoiceprintStore.enrollSample(ctx, name, norm);
                seen.add(norm);
                addedSamples++;
                importedPeople.add(name);
            }
        }
        if (importedPeople.isEmpty()) {
            return ImportResult.error("未找到有效的声纹样本记录");
        }
        return ImportResult.success(importedPeople.size(), addedSamples, new ArrayList<String>(importedPeople));
    }

    private static ImportResult importFromSqliteDb(Context ctx, File dbFile) {
        SQLiteDatabase db = null;
        try {
            db = SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
            Map<Long, String> personNames = new HashMap<Long, String>();
            personNames.put(0L, "我");

            if (tableExists(db, "voiceprint_people")) {
                Cursor pc = db.rawQuery("SELECT id, name FROM voiceprint_people", null);
                try {
                    while (pc.moveToNext()) {
                        long pid = pc.getLong(0);
                        String pname = pc.isNull(1) ? "" : pc.getString(1).trim();
                        if (!pname.isEmpty()) {
                            personNames.put(pid, pname);
                        }
                    }
                } finally {
                    pc.close();
                }
            }

            if (!tableExists(db, "voiceprint_samples")) {
                return ImportResult.error("数据库中未找到声纹样本表（voiceprint_samples）");
            }

            boolean hasPersonIdCol = columnExists(db, "voiceprint_samples", "personId");
            String sql = hasPersonIdCol
                    ? "SELECT personId, vector FROM voiceprint_samples WHERE vector IS NOT NULL ORDER BY id DESC"
                    : "SELECT 0, vector FROM voiceprint_samples WHERE vector IS NOT NULL ORDER BY id DESC";

            Map<String, List<float[]>> parsed = new LinkedHashMap<String, List<float[]>>();
            Cursor sc = db.rawQuery(sql, null);
            try {
                while (sc.moveToNext()) {
                    long pid = sc.isNull(0) ? 0L : sc.getLong(0);
                    byte[] blob = sc.getBlob(1);
                    float[] vec = decodeFloatVectorLE(blob);
                    if (vec == null) continue;
                    String name = personNames.get(pid);
                    if (name == null || name.isEmpty()) {
                        name = (pid == 0L) ? "我" : ("人物" + pid);
                    }
                    List<float[]> list = parsed.get(name);
                    if (list == null) {
                        list = new ArrayList<float[]>();
                        parsed.put(name, list);
                    }
                    list.add(vec);
                }
            } finally {
                sc.close();
            }

            if (parsed.isEmpty()) {
                return ImportResult.error("该备份包中暂无有效的声纹样本记录");
            }
            return mergeImportedVectors(ctx, parsed);
        } catch (Exception e) {
            return ImportResult.error("读取声纹数据库失败：" + e.getMessage());
        } finally {
            if (db != null) {
                try { db.close(); } catch (Exception ignored) {}
            }
        }
    }

    private static ImportResult importFromJsonFile(Context ctx, File jsonFile) {
        try {
            FileInputStream fis = new FileInputStream(jsonFile);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = fis.read(buf)) >= 0) baos.write(buf, 0, n);
            } finally {
                fis.close();
            }
            String raw = new String(baos.toByteArray(), StandardCharsets.UTF_8).trim();
            JSONArray arr = new JSONArray(raw);
            Map<String, List<float[]>> parsed = new LinkedHashMap<String, List<float[]>>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String name = obj.optString("name", "").trim();
                JSONArray embs = obj.optJSONArray("embeddings");
                if (name.isEmpty() || embs == null) continue;
                List<float[]> list = parsed.get(name);
                if (list == null) {
                    list = new ArrayList<float[]>();
                    parsed.put(name, list);
                }
                for (int j = 0; j < embs.length(); j++) {
                    JSONArray v = embs.optJSONArray(j);
                    if (v == null || v.length() < 64) continue;
                    float[] fv = new float[v.length()];
                    for (int k = 0; k < v.length(); k++) fv[k] = (float) v.optDouble(k, 0.0);
                    list.add(fv);
                }
            }
            if (parsed.isEmpty()) return ImportResult.error("JSON 文件中未包含有效声纹数据");
            return mergeImportedVectors(ctx, parsed);
        } catch (Exception e) {
            return ImportResult.error("解析声纹 JSON 失败：" + e.getMessage());
        }
    }

    private static boolean tableExists(SQLiteDatabase db, String table) {
        Cursor c = db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? LIMIT 1",
                new String[]{table});
        try {
            return c.moveToFirst();
        } finally {
            c.close();
        }
    }

    private static boolean columnExists(SQLiteDatabase db, String table, String col) {
        Cursor c = db.rawQuery("PRAGMA table_info(" + table + ")", null);
        try {
            while (c.moveToNext()) {
                String name = c.getString(1);
                if (col.equalsIgnoreCase(name)) return true;
            }
            return false;
        } finally {
            c.close();
        }
    }

    private static void copyUriToFile(Context ctx, Uri uri, File dst) throws IOException {
        InputStream in = ctx.getContentResolver().openInputStream(uri);
        if (in == null) throw new IOException("无法打开所选文件");
        try {
            writeStreamToFile(in, dst);
        } finally {
            in.close();
        }
    }

    private static void writeStreamToFile(InputStream in, File dst) throws IOException {
        FileOutputStream out = new FileOutputStream(dst);
        try {
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) >= 0) {
                if (n > 0) out.write(buf, 0, n);
            }
            out.flush();
        } finally {
            out.close();
        }
    }

    private static byte[] readHeadBytes(File f, int maxLen) throws IOException {
        FileInputStream fis = new FileInputStream(f);
        try {
            byte[] buf = new byte[maxLen];
            int n = fis.read(buf);
            if (n <= 0) return new byte[0];
            if (n == maxLen) return buf;
            byte[] trimmed = new byte[n];
            System.arraycopy(buf, 0, trimmed, 0, n);
            return trimmed;
        } finally {
            fis.close();
        }
    }
}
