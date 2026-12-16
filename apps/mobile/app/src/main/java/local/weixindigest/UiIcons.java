package local.weixindigest;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/**
 * Crisp, resolution-independent 24x24 Lucide-inspired vector icons drawn natively on Canvas.
 * Replaces inconsistent system emojis across all buttons, tiles, search bars, and settings rows.
 */
public final class UiIcons {

    private UiIcons() {}

    public static Drawable get(Context ctx, String name, int sizeDp, int color) {
        float density = ctx.getResources().getDisplayMetrics().density;
        int sizePx = Math.max(1, Math.round(sizeDp * density));
        VectorIconDrawable d = new VectorIconDrawable(name, sizePx, color);
        d.setBounds(0, 0, sizePx, sizePx);
        return d;
    }

    private static final class VectorIconDrawable extends Drawable {
        private final String name;
        private final int sizePx;
        private final Paint strokePaint;
        private final Paint fillPaint;
        private final Path path = new Path();
        private final RectF rect = new RectF();

        VectorIconDrawable(String name, int sizePx, int color) {
            this.name = name == null ? "" : name;
            this.sizePx = sizePx;

            strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setColor(color);

            fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(color);
        }

        @Override
        public int getIntrinsicWidth() {
            return sizePx;
        }

        @Override
        public int getIntrinsicHeight() {
            return sizePx;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            float w = b.width() > 0 ? b.width() : sizePx;
            float h = b.height() > 0 ? b.height() : sizePx;
            float s = Math.min(w, h) / 24f;

            canvas.save();
            canvas.translate(b.left + (w - 24f * s) * 0.5f, b.top + (h - 24f * s) * 0.5f);
            canvas.scale(s, s);
            strokePaint.setStrokeWidth(1.9f);
            path.reset();

            if ("mic".equals(name)) {
                rect.set(9f, 2.8f, 15f, 13.2f);
                canvas.drawRoundRect(rect, 3f, 3f, strokePaint);
                rect.set(5.5f, 5.5f, 18.5f, 17f);
                canvas.drawArc(rect, 0f, 180f, false, strokePaint);
                canvas.drawLine(12f, 17f, 12f, 21f, strokePaint);
                canvas.drawLine(8.5f, 21f, 15.5f, 21f, strokePaint);
            } else if ("camera".equals(name)) {
                path.moveTo(4f, 8.5f);
                path.lineTo(7.2f, 8.5f);
                path.lineTo(9f, 5.5f);
                path.lineTo(15f, 5.5f);
                path.lineTo(16.8f, 8.5f);
                path.lineTo(20f, 8.5f);
                path.quadTo(21.2f, 8.5f, 21.2f, 9.7f);
                path.lineTo(21.2f, 18.3f);
                path.quadTo(21.2f, 19.5f, 20f, 19.5f);
                path.lineTo(4f, 19.5f);
                path.quadTo(2.8f, 19.5f, 2.8f, 18.3f);
                path.lineTo(2.8f, 9.7f);
                path.quadTo(2.8f, 8.5f, 4f, 8.5f);
                path.close();
                canvas.drawPath(path, strokePaint);
                canvas.drawCircle(12f, 13.8f, 3.2f, strokePaint);
            } else if ("image".equals(name)) {
                rect.set(3.2f, 4.2f, 20.8f, 19.8f);
                canvas.drawRoundRect(rect, 2.6f, 2.6f, strokePaint);
                canvas.drawCircle(8.6f, 9.2f, 1.4f, fillPaint);
                path.moveTo(4.2f, 17.5f);
                path.lineTo(9.5f, 12.6f);
                path.lineTo(13.2f, 16f);
                path.lineTo(16.2f, 13.2f);
                path.lineTo(20.2f, 17.5f);
                canvas.drawPath(path, strokePaint);
            } else if ("cloud".equals(name)) {
                path.moveTo(7.2f, 18.2f);
                path.lineTo(17.2f, 18.2f);
                path.cubicTo(19.8f, 18.2f, 21.4f, 16.3f, 21.4f, 13.9f);
                path.cubicTo(21.4f, 11.7f, 19.8f, 10f, 17.6f, 9.8f);
                path.cubicTo(17f, 6.7f, 14.4f, 4.6f, 11.3f, 4.6f);
                path.cubicTo(8f, 4.6f, 5.4f, 7.1f, 5.2f, 10.3f);
                path.cubicTo(3.5f, 10.9f, 2.6f, 12.4f, 2.6f, 14.2f);
                path.cubicTo(2.6f, 16.5f, 4.6f, 18.2f, 7.2f, 18.2f);
                path.close();
                canvas.drawPath(path, strokePaint);
            } else if ("send".equals(name)) {
                path.moveTo(20.5f, 3.8f);
                path.lineTo(10.6f, 13.7f);
                canvas.drawPath(path, strokePaint);
                path.reset();
                path.moveTo(20.5f, 3.8f);
                path.lineTo(14.2f, 20.5f);
                path.lineTo(10.6f, 13.7f);
                path.lineTo(3.5f, 10.1f);
                path.close();
                canvas.drawPath(path, strokePaint);
            } else if ("sparkles".equals(name)) {
                path.moveTo(11f, 3.2f);
                path.lineTo(12.8f, 8.6f);
                path.lineTo(18.2f, 10.4f);
                path.lineTo(12.8f, 12.2f);
                path.lineTo(11f, 17.6f);
                path.lineTo(9.2f, 12.2f);
                path.lineTo(3.8f, 10.4f);
                path.lineTo(9.2f, 8.6f);
                path.close();
                canvas.drawPath(path, strokePaint);
                canvas.drawLine(18.5f, 15.2f, 18.5f, 20.2f, strokePaint);
                canvas.drawLine(16f, 17.7f, 21f, 17.7f, strokePaint);
            } else if ("shield".equals(name)) {
                path.moveTo(12f, 3f);
                path.lineTo(19.2f, 6f);
                path.lineTo(19.2f, 11.6f);
                path.cubicTo(19.2f, 16.1f, 16.1f, 19.4f, 12f, 21f);
                path.cubicTo(7.9f, 19.4f, 4.8f, 16.1f, 4.8f, 11.6f);
                path.lineTo(4.8f, 6f);
                path.close();
                canvas.drawPath(path, strokePaint);
                path.reset();
                path.moveTo(9f, 12.2f);
                path.lineTo(11.1f, 14.3f);
                path.lineTo(15.2f, 10f);
                canvas.drawPath(path, strokePaint);
            } else if ("pin".equals(name)) {
                path.moveTo(6.5f, 4f);
                path.lineTo(17.5f, 4f);
                path.quadTo(18.5f, 4f, 18.5f, 5.2f);
                path.lineTo(18.5f, 20.2f);
                path.lineTo(12f, 16f);
                path.lineTo(5.5f, 20.2f);
                path.lineTo(5.5f, 5.2f);
                path.quadTo(5.5f, 4f, 6.5f, 4f);
                path.close();
                canvas.drawPath(path, strokePaint);
            } else if ("target".equals(name)) {
                canvas.drawCircle(12f, 12f, 8.2f, strokePaint);
                canvas.drawCircle(12f, 12f, 4.4f, strokePaint);
                canvas.drawCircle(12f, 12f, 1.3f, fillPaint);
            } else if ("layers".equals(name)) {
                path.moveTo(12f, 3.6f);
                path.lineTo(20.4f, 8.2f);
                path.lineTo(12f, 12.8f);
                path.lineTo(3.6f, 8.2f);
                path.close();
                canvas.drawPath(path, strokePaint);
                path.reset();
                path.moveTo(3.6f, 12.6f);
                path.lineTo(12f, 17.2f);
                path.lineTo(20.4f, 12.6f);
                canvas.drawPath(path, strokePaint);
                path.reset();
                path.moveTo(3.6f, 16.4f);
                path.lineTo(12f, 21f);
                path.lineTo(20.4f, 16.4f);
                canvas.drawPath(path, strokePaint);
            } else if ("users".equals(name)) {
                canvas.drawCircle(9.2f, 8.2f, 3.1f, strokePaint);
                path.moveTo(3.4f, 19.6f);
                path.cubicTo(3.4f, 16.3f, 6f, 14.3f, 9.2f, 14.3f);
                path.cubicTo(12.4f, 14.3f, 15f, 16.3f, 15f, 19.6f);
                canvas.drawPath(path, strokePaint);
                canvas.drawCircle(16.4f, 9.2f, 2.3f, strokePaint);
                path.reset();
                path.moveTo(16.6f, 14.6f);
                path.cubicTo(19f, 14.9f, 20.8f, 16.7f, 20.8f, 19.4f);
                canvas.drawPath(path, strokePaint);
            } else if ("type".equals(name)) {
                canvas.drawLine(4.5f, 6f, 19.5f, 6f, strokePaint);
                canvas.drawLine(12f, 6f, 12f, 19.5f, strokePaint);
                canvas.drawLine(8.5f, 19.5f, 15.5f, 19.5f, strokePaint);
                canvas.drawLine(4.5f, 6f, 4.5f, 8.4f, strokePaint);
                canvas.drawLine(19.5f, 6f, 19.5f, 8.4f, strokePaint);
            } else if ("download".equals(name)) {
                canvas.drawLine(12f, 3.8f, 12f, 14.8f, strokePaint);
                path.moveTo(7.6f, 10.6f);
                path.lineTo(12f, 15f);
                path.lineTo(16.4f, 10.6f);
                canvas.drawPath(path, strokePaint);
                path.reset();
                path.moveTo(4f, 15.6f);
                path.lineTo(4f, 18.6f);
                path.quadTo(4f, 20f, 5.4f, 20f);
                path.lineTo(18.6f, 20f);
                path.quadTo(20f, 20f, 20f, 18.6f);
                path.lineTo(20f, 15.6f);
                canvas.drawPath(path, strokePaint);
            } else if ("refresh".equals(name)) {
                rect.set(4.5f, 4.5f, 19.5f, 19.5f);
                canvas.drawArc(rect, -35f, 240f, false, strokePaint);
                path.moveTo(18.5f, 4.2f);
                path.lineTo(19.4f, 8.6f);
                path.lineTo(15f, 7.9f);
                canvas.drawPath(path, strokePaint);
            } else if ("search".equals(name)) {
                canvas.drawCircle(10.8f, 10.8f, 6.4f, strokePaint);
                canvas.drawLine(15.6f, 15.6f, 20.2f, 20.2f, strokePaint);
            } else if ("plus".equals(name)) {
                canvas.drawLine(12f, 5f, 12f, 19f, strokePaint);
                canvas.drawLine(5f, 12f, 19f, 12f, strokePaint);
            } else if ("chevron_right".equals(name)) {
                path.moveTo(9.2f, 6.2f);
                path.lineTo(15.2f, 12f);
                path.lineTo(9.2f, 17.8f);
                canvas.drawPath(path, strokePaint);
            } else if ("chevron_left".equals(name)) {
                path.moveTo(14.8f, 6.2f);
                path.lineTo(8.8f, 12f);
                path.lineTo(14.8f, 17.8f);
                canvas.drawPath(path, strokePaint);
            } else if ("check".equals(name)) {
                path.moveTo(5f, 12.6f);
                path.lineTo(9.6f, 17.2f);
                path.lineTo(19f, 7.6f);
                canvas.drawPath(path, strokePaint);
            } else if ("media".equals(name)) {
                canvas.drawRoundRect(new RectF(u * 2.5f, u * 4.5f, u * 21.5f, u * 19.5f), u * 3f, u * 3f, stroke);
                Path play = new Path();
                play.moveTo(u * 10f, u * 9f);
                play.lineTo(u * 16f, u * 12f);
                play.lineTo(u * 10f, u * 15f);
                play.close();
                canvas.drawPath(play, fill);
            } else if ("bell".equals(name)) {
                path.moveTo(6.2f, 16.5f);
                path.lineTo(17.8f, 16.5f);
                path.lineTo(16.6f, 14.2f);
                path.lineTo(16.6f, 10.2f);
                path.cubicTo(16.6f, 7.3f, 14.6f, 5f, 12f, 5f);
                path.cubicTo(9.4f, 5f, 7.4f, 7.3f, 7.4f, 10.2f);
                path.lineTo(7.4f, 14.2f);
                path.close();
                canvas.drawPath(path, strokePaint);
                canvas.drawLine(10.2f, 19.5f, 13.8f, 19.5f, strokePaint);
            }

            canvas.restore();
        }

        @Override
        public void setAlpha(int alpha) {
            strokePaint.setAlpha(alpha);
            fillPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            strokePaint.setColorFilter(colorFilter);
            fillPaint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
