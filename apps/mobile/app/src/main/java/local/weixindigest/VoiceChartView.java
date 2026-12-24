package local.weixindigest;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

import java.util.Calendar;

/**
 * Interactive 2.5D warm-paper Canvas chart view for ArkMind Mobile:
 * - Mode HOURLY_ACTIVITY: 24-hour voice capture distribution with touch-to-inspect tooltip,
 *   Y-axis scale labels, peak callout, and current-hour indicator.
 * - Mode SLEEP_DB: Nighttime ambient loudness dB chart with 40/60 dB reference gridlines,
 *   color-coded peaks, and touch-to-inspect dB tooltip.
 */
public final class VoiceChartView extends View {
    public static final int MODE_HOURLY_ACTIVITY = 0;
    public static final int MODE_SLEEP_DB = 1;

    private final int mode;
    private int[] values = new int[24];
    private String emptyHint = "暂无数据";
    public interface OnHourSelectedListener {
        void onHourSelected(int hour);
    }

    private int selectedIdx = -1;
    private OnHourSelectedListener hourSelectedListener;

    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint yLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tooltipBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tooltipTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();
    private final RectF tipRect = new RectF();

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

        yLabelPaint.setColor(UiStyle.TEXT_MUTED);
        yLabelPaint.setTextSize(density * 9.5f);
        yLabelPaint.setTextAlign(Paint.Align.LEFT);

        emptyPaint.setColor(UiStyle.TEXT_SECONDARY);
        emptyPaint.setTextSize(density * 12f);
        emptyPaint.setTextAlign(Paint.Align.CENTER);

        tooltipBgPaint.setColor(0xFF1F2330);
        tooltipBgPaint.setStyle(Paint.Style.FILL);

        tooltipTextPaint.setColor(0xFFFFFFFF);
        tooltipTextPaint.setTextSize(density * 10.5f);
        tooltipTextPaint.setFakeBoldText(true);
        tooltipTextPaint.setTextAlign(Paint.Align.CENTER);

        dotPaint.setColor(UiStyle.PRIMARY);
        dotPaint.setStyle(Paint.Style.FILL);
    }

    public void setOnHourSelectedListener(OnHourSelectedListener listener) {
        this.hourSelectedListener = listener;
    }

    public void setSelectedIndex(int idx) {
        this.selectedIdx = idx;
        invalidate();
    }

    public void setValues(int[] data, String emptyMessage) {
        this.values = (data == null) ? new int[0] : data;
        if (emptyMessage != null) this.emptyHint = emptyMessage;
        if (this.selectedIdx >= this.values.length) {
            this.selectedIdx = -1;
        }
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (values == null || values.length == 0) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            float density = getResources().getDisplayMetrics().density;
            float padL = density * 28f;
            float padR = density * 10f;
            float chartW = Math.max(1f, getWidth() - padL - padR);
            float relX = event.getX() - padL;
            int idx = (int) Math.floor((relX / chartW) * values.length);
            if (idx < 0) idx = 0;
            if (idx >= values.length) idx = values.length - 1;
            if (action == MotionEvent.ACTION_DOWN && idx == selectedIdx && mode == MODE_HOURLY_ACTIVITY) {
                selectedIdx = -1;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                invalidate();
                if (hourSelectedListener != null) hourSelectedListener.onHourSelected(-1);
            } else if (idx != selectedIdx) {
                selectedIdx = idx;
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                invalidate();
                if (mode == MODE_HOURLY_ACTIVITY && hourSelectedListener != null) {
                    hourSelectedListener.onHourSelected(selectedIdx);
                }
            }
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(action == MotionEvent.ACTION_MOVE);
            }
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float density = getResources().getDisplayMetrics().density;
        float padL = density * 28f;
        float padR = density * 10f;
        float padT = density * 24f;
        float padB = density * 22f;
        float chartW = Math.max(1f, w - padL - padR);
        float chartH = Math.max(1f, h - padT - padB);
        float baselineY = padT + chartH;

        boolean hasAny = false;
        int maxVal = 1;
        int peakIdx = -1;
        for (int i = 0; i < values.length; i++) {
            int v = values[i];
            if (v > 0) hasAny = true;
            if (v > maxVal || (peakIdx < 0 && v > 0)) {
                maxVal = Math.max(1, v);
                if (v > 0) peakIdx = i;
            }
        }
        int scaleMax = (mode == MODE_SLEEP_DB) ? Math.max(72, maxVal) : Math.max(3, maxVal);

        // Draw subtle horizontal dashed gridlines + crisp Y-axis labels
        float yTop = padT + chartH * 0.16f;
        float yMid = padT + chartH * 0.58f;
        canvas.drawLine(padL, yTop, w - padR, yTop, gridPaint);
        canvas.drawLine(padL, yMid, w - padR, yMid, gridPaint);
        canvas.drawLine(padL, baselineY, w - padR, baselineY, gridPaint);

        if (mode == MODE_SLEEP_DB) {
            canvas.drawText("60dB", density * 2f, yTop + density * 3f, yLabelPaint);
            canvas.drawText("40dB", density * 2f, yMid + density * 3f, yLabelPaint);
        } else {
            canvas.drawText(String.valueOf(scaleMax), density * 4f, yTop + density * 3f, yLabelPaint);
            canvas.drawText(String.valueOf(Math.max(1, scaleMax / 2)), density * 4f, yMid + density * 3f, yLabelPaint);
        }
        canvas.drawText("0", density * 4f, baselineY + density * 3f, yLabelPaint);

        if (!hasAny || values.length == 0) {
            canvas.drawText(emptyHint, padL + chartW * 0.5f, padT + chartH * 0.55f, emptyPaint);
            drawAxisLabels(canvas, padL, chartW, h - density * 5f, density);
            return;
        }

        int n = values.length;
        float slotW = chartW / n;
        float barW = Math.max(density * 2.5f, slotW * 0.62f);
        float radius = Math.min(barW * 0.5f, density * 4f);

        for (int i = 0; i < n; i++) {
            float cx = padL + slotW * (i + 0.5f);
            float left = cx - barW * 0.5f;
            float right = cx + barW * 0.5f;
            boolean isSelected = (i == selectedIdx);

            if (mode == MODE_HOURLY_ACTIVITY) {
                barRect.set(left, padT + chartH * 0.12f, right, baselineY);
                trackPaint.setColor(isSelected ? 0xFFE5DFD3 : 0xFFF0EAE0);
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
                if (v >= 60) {
                    topColor = 0xFFD94A38;
                    botColor = 0xFFF08A7A;
                } else if (v >= 45) {
                    topColor = 0xFFE08B2B;
                    botColor = 0xFFF2BE76;
                } else {
                    topColor = 0xFF3E4AD6;
                    botColor = 0xFF7B85E8;
                }
            } else {
                topColor = isSelected ? 0xFF2831A6 : 0xFF3E4AD6;
                botColor = isSelected ? 0xFF5461E8 : 0xFF838CEB;
            }
            barPaint.setShader(new LinearGradient(
                    0f, top, 0f, baselineY, topColor, botColor, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(barRect, radius, radius, barPaint);
            barPaint.setShader(null);
        }

        // Draw floating tooltip for tapped bar (or subtle peak badge if none selected)
        int tipIdx = selectedIdx >= 0 ? selectedIdx : peakIdx;
        if (tipIdx >= 0 && tipIdx < n) {
            int val = values[tipIdx];
            String tip;
            if (mode == MODE_SLEEP_DB) {
                String lvl = val >= 60 ? "响亮" : (val >= 45 ? "偏响" : "安静");
                tip = val + " dB · " + lvl;
            } else {
                String hr = (tipIdx < 10 ? "0" : "") + tipIdx + ":00";
                tip = (selectedIdx >= 0 ? (hr + " · " + val + " 段") : ("峰值 " + hr + " (" + val + "段)"));
            }
            float cx = padL + slotW * (tipIdx + 0.5f);
            float tw = tooltipTextPaint.measureText(tip) + density * 14f;
            float th = density * 18f;
            float tx = Math.max(padL, Math.min(w - padR - tw, cx - tw * 0.5f));
            float ty = density * 2f;
            tipRect.set(tx, ty, tx + tw, ty + th);
            tooltipBgPaint.setColor(selectedIdx >= 0 ? 0xFF1F2330 : 0xFFEAEFF8);
            tooltipTextPaint.setColor(selectedIdx >= 0 ? 0xFFFFFFFF : UiStyle.PRIMARY_TEXT);
            canvas.drawRoundRect(tipRect, th * 0.5f, th * 0.5f, tooltipBgPaint);
            canvas.drawText(tip, tipRect.centerX(), tipRect.centerY() + density * 3.8f, tooltipTextPaint);
        }

        drawAxisLabels(canvas, padL, chartW, h - density * 5f, density);
    }

    private void drawAxisLabels(Canvas canvas, float padL, float chartW, float y, float density) {
        if (mode == MODE_SLEEP_DB) {
            canvas.drawText("入睡", padL + density * 8f, y, labelPaint);
            canvas.drawText("深夜", padL + chartW * 0.5f, y, labelPaint);
            canvas.drawText("清晨", padL + chartW - density * 8f, y, labelPaint);
        } else {
            int[] ticks = new int[]{0, 6, 12, 18, 23};
            for (int t : ticks) {
                float cx = padL + chartW * ((t + 0.5f) / 24f);
                String text = (t < 10 ? "0" : "") + t + "h";
                canvas.drawText(text, cx, y, labelPaint);
            }
            // Subtle primary dot marking current hour on X-axis
            int nowHour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
            float nowX = padL + chartW * ((nowHour + 0.5f) / 24f);
            canvas.drawCircle(nowX, y - density * 12f, density * 2.3f, dotPaint);
        }
    }

    /**
     * Sleek horizontal proportional sleep-stage bar (Deep / Light / REM / Awake).
     */
    public static final class SleepStageBarView extends View {
        private int deepMin;
        private int lightMin;
        private int remMin;
        private int awakeMin;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF segRect = new RectF();

        public SleepStageBarView(Context ctx) {
            super(ctx);
            paint.setStyle(Paint.Style.FILL);
        }

        public void setStages(int deep, int light, int rem, int awake) {
            this.deepMin = Math.max(0, deep);
            this.lightMin = Math.max(0, light);
            this.remMin = Math.max(0, rem);
            this.awakeMin = Math.max(0, awake);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            float r = h * 0.5f;
            int total = deepMin + lightMin + remMin + awakeMin;
            if (total <= 0) {
                paint.setColor(0xFFEBE5DA);
                segRect.set(0f, 0f, w, h);
                canvas.drawRoundRect(segRect, r, r, paint);
                return;
            }

            float density = getResources().getDisplayMetrics().density;
            float gap = density * 2.5f;
            int[] mins = new int[]{deepMin, lightMin, remMin, awakeMin};
            int[] colors = new int[]{0xFF3E4AD6, 0xFF838CEB, 0xFFE08B2B, 0xFFD96858};
            int nonZero = 0;
            for (int m : mins) if (m > 0) nonZero++;
            float availW = Math.max(1f, w - gap * Math.max(0, nonZero - 1));

            float x = 0f;
            for (int i = 0; i < mins.length; i++) {
                if (mins[i] <= 0) continue;
                float sw = Math.max(density * 6f, availW * ((float) mins[i] / (float) total));
                if (x + sw > w) sw = Math.max(0f, w - x);
                paint.setColor(colors[i]);
                segRect.set(x, 0f, x + sw, h);
                canvas.drawRoundRect(segRect, r, r, paint);
                x += sw + gap;
            }
        }
    }
}
