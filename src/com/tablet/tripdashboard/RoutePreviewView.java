package com.tablet.tripdashboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/**
 * Lightweight speed-colored 2D Canvas route preview (no Maps SDK overhead).
 */
public class RoutePreviewView extends View {

    private final Paint segPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint startPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint endPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float[] latLon = null;
    private float[] speedsKmh = null;

    public RoutePreviewView(Context context) {
        super(context);
        bgPaint.setColor(Color.parseColor("#14171C"));
        segPaint.setStyle(Paint.Style.STROKE);
        segPaint.setStrokeWidth(6f);
        segPaint.setStrokeCap(Paint.Cap.ROUND);

        startPaint.setColor(Color.parseColor("#4CAF50"));
        endPaint.setColor(Color.parseColor("#FF5252"));

        textPaint.setColor(Color.parseColor("#8A93A2"));
        textPaint.setTextSize(28f);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setRoute(float[] latLon, float[] speedsKmh) {
        this.latLon = latLon;
        this.speedsKmh = speedsKmh;
        invalidate();
    }

    private int colorForSpeed(float spd) {
        if (spd < 5f) return Color.parseColor("#FF5252");   // Stopped / heavy traffic
        if (spd < 40f) return Color.parseColor("#FFD740");  // City
        if (spd < 80f) return Color.parseColor("#00E5FF");  // Cruising
        return Color.parseColor("#69F0AE");                 // Highway fast
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        canvas.drawRect(0, 0, w, h, bgPaint);

        if (latLon == null || latLon.length < 4) {
            canvas.drawText("Select a trip to preview route", w / 2f, h / 2f + 10f, textPaint);
            return;
        }

        float minLat = Float.MAX_VALUE, maxLat = -Float.MAX_VALUE;
        float minLon = Float.MAX_VALUE, maxLon = -Float.MAX_VALUE;
        for (int i = 0; i < latLon.length; i += 2) {
            float lat = latLon[i];
            float lon = latLon[i + 1];
            if (lat < minLat) minLat = lat;
            if (lat > maxLat) maxLat = lat;
            if (lon < minLon) minLon = lon;
            if (lon > maxLon) maxLon = lon;
        }

        float spanLat = Math.max(0.0005f, maxLat - minLat);
        float spanLon = Math.max(0.0005f, maxLon - minLon);
        float pad = 28f;
        float drawW = Math.max(1f, w - 2 * pad);
        float drawH = Math.max(1f, h - 2 * pad);
        float scale = Math.min(drawW / spanLon, drawH / spanLat);
        float offsetX = (w - spanLon * scale) / 2f;
        float offsetY = (h - spanLat * scale) / 2f;

        float prevX = 0, prevY = 0, startX = 0, startY = 0, endX = 0, endY = 0;
        int ptCount = latLon.length / 2;
        for (int p = 0; p < ptCount; p++) {
            float x = offsetX + (latLon[p * 2 + 1] - minLon) * scale;
            float y = h - (offsetY + (latLon[p * 2] - minLat) * scale);
            if (p == 0) {
                startX = x;
                startY = y;
            } else {
                float spd = (speedsKmh != null && p < speedsKmh.length) ? speedsKmh[p] : 30f;
                segPaint.setColor(colorForSpeed(spd));
                canvas.drawLine(prevX, prevY, x, y, segPaint);
            }
            prevX = x;
            prevY = y;
            endX = x;
            endY = y;
        }

        canvas.drawCircle(startX, startY, 9f, startPaint);
        canvas.drawCircle(endX, endY, 9f, endPaint);
    }
}
