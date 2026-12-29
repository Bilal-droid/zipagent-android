package dev.zipagent.android;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

final class LiquidGlassDrawable extends Drawable {
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float idleRadius;
    private final float activeRadius;
    private final float baseStroke;
    private float morph;

    LiquidGlassDrawable(float idleRadiusPx, float activeRadiusPx, float density) {
        idleRadius = idleRadiusPx;
        activeRadius = activeRadiusPx;
        baseStroke = 1.1f * density;
        borderPaint.setStyle(Paint.Style.STROKE);
    }

    void setMorph(float value) {
        morph = Math.max(0f, Math.min(1f, value));
        invalidateSelf();
    }

    private float currentRadius() {
        return idleRadius + (activeRadius - idleRadius) * morph;
    }

    @Override
    public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        float halfStroke = (baseStroke + 0.7f * morph) / 2f;
        rect.set(bounds.left + halfStroke, bounds.top + halfStroke, bounds.right - halfStroke, bounds.bottom - halfStroke);
        float radius = currentRadius();

        int top = blend(0xCC2A2352, 0xE62E245E, morph);
        int middle = blend(0xD9332866, 0xF23A2A7A, morph);
        int bottom = blend(0xE63D2F7A, 0xFF4B3595, morph);
        fillPaint.setShader(new LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
                new int[]{top, middle, bottom}, new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, radius, radius, fillPaint);

        sheenPaint.setShader(new RadialGradient(
                rect.left + rect.width() * 0.24f, rect.top + rect.height() * 0.08f,
                rect.width() * 0.58f,
                new int[]{blend(0x40FFFFFF, 0x58FFFFFF, morph), 0x00FFFFFF},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, radius, radius, sheenPaint);

        glossPaint.setShader(new LinearGradient(rect.left, rect.top, rect.left, rect.bottom,
                new int[]{blend(0x40FFFFFF, 0x58FFFFFF, morph), 0x10FFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rect, radius, radius, glossPaint);

        borderPaint.setStrokeWidth(baseStroke + 0.7f * morph);
        borderPaint.setColor(blend(0x66FFFFFF, 0xD9B39DFF, morph));
        canvas.drawRoundRect(rect, radius, radius, borderPaint);
    }

    @Override
    public void getOutline(Outline outline) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        float inset = (baseStroke + 0.7f * morph) / 2f;
        outline.setRoundRect(
                Math.round(bounds.left + inset), Math.round(bounds.top + inset),
                Math.round(bounds.right - inset), Math.round(bounds.bottom - inset),
                currentRadius());
    }

    @Override
    public void setAlpha(int alpha) {
        fillPaint.setAlpha(alpha);
        glossPaint.setAlpha(alpha);
        sheenPaint.setAlpha(alpha);
        borderPaint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        fillPaint.setColorFilter(colorFilter);
        invalidateSelf();
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    private static int blend(int from, int to, float t) {
        int a = Math.round(Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t);
        int r = Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * t);
        int g = Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * t);
        int b = Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t);
        return Color.argb(a, r, g, b);
    }
}
