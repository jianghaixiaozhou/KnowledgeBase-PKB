package local.weixindigest;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

final class MealImageProcessor {
    static final int MAX_IMAGES_PER_ENTRY = 4;
    static final int DEFAULT_MAX_DIM_PX = 1024;
    static final int DEFAULT_JPEG_QUALITY = 78;

    private MealImageProcessor() {}

    private static int computeSampleSize(int width, int height, int maxDimPx) {
        int sample = 1;
        int maxSide = Math.max(width, height);
        while (maxSide / (sample * 2) >= maxDimPx) {
            sample *= 2;
        }
        return Math.max(1, sample);
    }

    private static int readExifOrientation(Context context, Uri uri) {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return ExifInterface.ORIENTATION_NORMAL;
            ExifInterface exif = new ExifInterface(in);
            return exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        } catch (Exception ignored) {
            return ExifInterface.ORIENTATION_NORMAL;
        }
    }

    private static Bitmap applyExifAndScale(Bitmap src, int orientation, int maxDimPx) {
        Matrix matrix = new Matrix();
        switch (orientation) {
            case ExifInterface.ORIENTATION_ROTATE_90:
                matrix.postRotate(90f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_180:
                matrix.postRotate(180f);
                break;
            case ExifInterface.ORIENTATION_ROTATE_270:
                matrix.postRotate(270f);
                break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                matrix.postScale(1f, -1f);
                break;
            case ExifInterface.ORIENTATION_TRANSPOSE:
                matrix.postRotate(90f);
                matrix.postScale(-1f, 1f);
                break;
            case ExifInterface.ORIENTATION_TRANSVERSE:
                matrix.postRotate(270f);
                matrix.postScale(-1f, 1f);
                break;
            default:
                break;
        }

        boolean swap = (orientation == ExifInterface.ORIENTATION_ROTATE_90
                || orientation == ExifInterface.ORIENTATION_ROTATE_270
                || orientation == ExifInterface.ORIENTATION_TRANSPOSE
                || orientation == ExifInterface.ORIENTATION_TRANSVERSE);
        int effectiveW = swap ? src.getHeight() : src.getWidth();
        int effectiveH = swap ? src.getWidth() : src.getHeight();
        int maxSide = Math.max(effectiveW, effectiveH);
        if (maxSide > maxDimPx && maxSide > 0) {
            float scale = (float) maxDimPx / (float) maxSide;
            matrix.postScale(scale, scale);
        }
        if (matrix.isIdentity()) {
            return src;
        }
        Bitmap transformed = Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), matrix, true);
        if (transformed != src) {
            src.recycle();
        }
        return transformed;
    }

    static String encodeUriToBase64Jpeg(
            Context context, Uri uri, int maxDimPx, int jpegQuality) throws Exception {
        if (uri == null) {
            throw new IllegalArgumentException("图片地址为空");
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("无法读取所选图片");
            }
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("所选文件不是有效图片");
        }

        int orientation = readExifOrientation(context, uri);
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxDimPx);
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;

        Bitmap decoded;
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("无法读取所选图片");
            }
            decoded = BitmapFactory.decodeStream(in, null, opts);
        }
        if (decoded == null) {
            throw new IOException("解码图片失败");
        }

        Bitmap prepared = null;
        try {
            prepared = applyExifAndScale(decoded, orientation, maxDimPx);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            if (!prepared.compress(Bitmap.CompressFormat.JPEG, jpegQuality, baos)) {
                throw new IOException("压缩图片失败");
            }
            return Base64.getEncoder().encodeToString(baos.toByteArray());
        } finally {
            if (prepared != null && !prepared.isRecycled()) {
                prepared.recycle();
            } else if (!decoded.isRecycled()) {
                decoded.recycle();
            }
        }
    }

    static String buildMealSystemPrompt() {
        return "你是一个精简务实的饮食记录助手。你会收到用户上传的一顿饮食照片（以及可选的文字补充），请直接提炼记录这顿吃了什么、喝了什么。\n\n"
                + "要求：\n"
                + "1. 用简洁自然的中文输出 1-2 句文本：列出具体食物/饮品、大致份量（如 1 碗、半份），如果能看清可附一句简短热量或营养估测（如约 550 kcal，偏碳水/高蛋白）。\n"
                + "2. 只描述图片与补充说明中明确可见或提及的食物，不猜测、不编造。\n"
                + "3. 不要输出 Markdown 标题、项目符号、代码块或多余客套话。";
    }

    static String buildMealUserPrompt(String mealType, String userNote) {
        String label = EventQueue.MealRecord.mealTypeLabel(mealType);
        StringBuilder sb = new StringBuilder();
        sb.append("餐别：").append(label).append('\n');
        String cleanNote = DigestFormatter.plain(userNote);
        if (!cleanNote.isEmpty()) {
            sb.append("用户补充说明：").append(cleanNote).append('\n');
        }
        sb.append("请直接提炼这顿吃了什么（仅输出精简记录文字）：");
        return sb.toString();
    }

    static String analyzeImages(
            Context context, String mealType, List<Uri> uris, String userNote) throws Exception {
        AppConfig cfg = AppConfig.get(context);
        if (!cfg.hasVisionConfigured()) {
            throw new IllegalStateException("请先在「设置」中配置视觉大模型（或先保存主 AI 模型配置）");
        }
        if (uris == null || uris.isEmpty()) {
            throw new IllegalArgumentException("请先拍摄或选择至少一张饮食图片");
        }
        int limit = Math.min(MAX_IMAGES_PER_ENTRY, uris.size());
        List<String> jpegs = new ArrayList<String>(limit);
        for (int i = 0; i < limit; i++) {
            jpegs.add(encodeUriToBase64Jpeg(
                    context, uris.get(i), DEFAULT_MAX_DIM_PX, DEFAULT_JPEG_QUALITY));
        }
        String raw = LlmClient.completeVision(
                cfg.getEffectiveVisionBaseUrl(),
                cfg.getEffectiveVisionModel(),
                cfg.getEffectiveVisionApiKey(),
                cfg.getEffectiveVisionApiFormat(),
                buildMealSystemPrompt(),
                buildMealUserPrompt(mealType, userNote),
                jpegs,
                600);
        String clean = DigestFormatter.plain(LlmClient.stripCodeFences(raw));
        if (clean.isEmpty()) {
            throw new IOException("视觉模型未返回有效饮食内容");
        }
        return clean;
    }
}
