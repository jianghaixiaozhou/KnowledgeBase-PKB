package local.weixindigest;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;

/**
 * Bespoke 2.5D warm-paper Canvas chart view for ArkMind Mobile:
 * - Mode HOURLY_ACTIVITY: 24-hour voice capture activity distribution with warm terracotta bars & axis ticks.
 * - Mode SLEEP_DB: Nighttime ambient loudness dB chart with 40/60 dB reference gridlines & color-coded peaks.
 */
public final class VoiceChartView extends View {
    public static final int MODE_HOURLY_ACTIVITY = 0;
    public static final int MODE_SLEEP_DB = 1;

    private final int mode;
    private int[] values = new int[24];
    private String emptyHint = "暂无数据";

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();

    public VoiceChartView(Context ctx, int mode) {
        super(ctx);
        this.mode = mode;
        float density = ctx.getResources().getDisplayMetrics().density;

        gridPaint.setColor(0xFFE4DDD1);
        gridPaint.setStrokeWidth(Math.max(1f, density * 0.8f));
        gridPaint.setStyle(Paint.Style.STROKE);
        gridPaint.setPathEffect(new DashPathEffect(new float[]{density * 4f, density * 3f}, 0f));

        trackPaint.setColor(0xFFF0EAE0);
        trackPaint.setStyle(Paint.Style.FILL);

        barPaint.setStyle(Paint.Style.FILL);

        labelPaint.setColor(UiStyle.TEXT_MUTED);
        labelPaint.setTextSize(density * 10f);
        labelPaint.setTextAlign(Paint.Align.CENTER);

        emptyPaint.setColor(UiStyle.TEXT_SECONDARY);
        emptyPaint.setTextSize(density * 12f);
        emptyPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setValues(int[] data, String emptyMessage) {
        this.values = (data == null) ? new int[0] : data;
        if (emptyMessage != null) this.emptyHint = emptyMessage;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float density = getResources().getDisplayMetrics().density;
        float padL = density * 10f;
        float padR = density * 10f;
        float padT = density * 12f;
        float padB = density * 22f;
        float chartW = Math.max(1f, w - padL - padR);
        float chartH = Math.max(1f, h - padT - padB);
        float baselineY = padT + chartH;

        boolean hasAny = false;
        int maxVal = 1;
        for (int v : values) {
            if (v > 0) hasAny = true;
            if (v > maxVal) maxVal = v;
        }

        // Draw subtle horizontal dashed gridlines
        canvas.drawLine(padL, padT + chartH * 0.25f, w - padR, padT + chartH * 0.25f, gridPaint);
        canvas.drawLine(padL, padT + chartH * 0.62f, w - padR, padT + chartH * 0.62f, gridPaint);
        canvas.drawLine(padL, baselineY, w - padR, baselineY, gridPaint);

        if (!hasAny || values.length == 0) {
            canvas.drawText(emptyHint, w * 0.5f, padT + chartH * 0.55f, emptyPaint);
            drawAxisLabels(canvas, padL, chartW, h - density * 5f);
            return;
        }

        int n = values.length;
        float slotW = chartW / n;
        float barW = Math.max(density * 2.5f, slotW * 0.62f);
        float radius = Math.min(barW * 0.5f, density * 4f);
        int scaleMax = (mode == MODE_SLEEP_DB) ? Math.max(72, maxVal) : Math.max(3, maxVal);

        for (int i = 0; i < n; i++) {
            float cx = padL + slotW * (i + 0.5f);
            float left = cx - barW * 0.5f;
            float right = cx + barW * 0.5f;

            // Subtle background track pillar in hourly mode
            if (mode == MODE_HOURLY_ACTIVITY) {
                barRect.set(left, padT + chartH * 0.12f, right, baselineY);
                canvas.drawRoundRect(barRect, radius, radius, trackPaint);
            }

            int v = values[i];
            if (v <= 0) continue;
            float ratio = Math.min(1f, (float) v / (float) scaleMax);
            float barH = Math.max(density * 5f, chartH * ratio);
            float top = baselineY - barH;
            barRect.set(left, top, right, baselineY);

            int topColor;
            int botColor;
            if (mode == MODE_SLEEP_DB) {
                if (v >= 58) {
                    topColor = 0xFFC0483E;
                    botColor = 0xFFE38278;
                } else if (v >= 42) {
                    topColor = 0xFFD2872C;
                    botColor = 0xFFEAB76F;
                } else {
                    topColor = 0xFF5D8A72;
                    botColor = 0xFF9AC0AB;
                }
            } else {
                topColor = UiStyle.PRIMARY;
                botColor = 0xFFE5A487;
            }
            barPaint.setShader(new LinearGradient(left, top, left, baselineY, topColor, botColor, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(barRect, radius, radius, barPaint);
        }

        barPaint.setShader(null);
        drawAxisLabels(canvas, padL, chartW, h - density * 5f);
    }

    private void drawAxisLabels(Canvas canvas, float padL, float chartW, float y) {
        if (mode == MODE_HOURLY_ACTIVITY) {
            String[] ticks = new String[]{"00:00", "06:00", "12:00", "18:00", "24:00"};
            for (int i = 0; i < ticks.length; i++) {
                float x = padL + chartW * (i / 4f);
                if (i == 0) labelPaint.setTextAlign(Paint.Align.LEFT);
                else if (i == ticks.length - 1) labelPaint.setTextAlign(Paint.Align.RIGHT);
                else labelPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(ticks[i], x, y, labelPaint);
            }
        } else {
            String[] ticks = new String[]{"入睡", "深夜", "凌晨", "清晨"};
            for (int i = 0; i < ticks.length; i++) {
                float x = padL + chartW * (i / 3f);
                if (i == 0) labelPaint.setTextAlign(Paint.Align.LEFT);
                else if (i == ticks.length - 1) labelPaint.setTextAlign(Paint.Align.RIGHT);
                else labelPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText(ticks[i], x, y, labelPaint);
            }
        }
        labelPaint.setTextAlign(Paint.Align.CENTER);
    }
}
