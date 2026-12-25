package com.tablet.tripdashboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/**
 * Lightweight speed-colored 2D Canvas route preview with Start/End/Stop pins and replay cursor.
 */
public class RoutePreviewView extends View {

    private final Paint segPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint startPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint endPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stopPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scrubOuterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scrubInnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private float[] latLon = null;
    private float[] speedsKmh = null;
    private int scrubIndex = -1;
    private boolean darkMode = true;

    public RoutePreviewView(Context context) {
        super(context);
        bgPaint.setColor(Color.parseColor("#12161D"));
        segPaint.setStyle(Paint.Style.STROKE);
        segPaint.setStrokeWidth(7f);
        segPaint.setStrokeCap(Paint.Cap.ROUND);

        startPaint.setColor(Color.parseColor("#4CAF50"));
        endPaint.setColor(Color.parseColor("#FF5252"));
        stopPaint.setColor(Color.parseColor("#FFD740"));

        pinRingPaint.setColor(Color.WHITE);
        pinRingPaint.setStyle(Paint.Style.STROKE);
        pinRingPaint.setStrokeWidth(2.5f);

        pinTextPaint.setColor(Color.WHITE);
        pinTextPaint.setTextSize(20f);
        pinTextPaint.setTextAlign(Paint.Align.CENTER);
        pinTextPaint.setFakeBoldText(true);

        scrubOuterPaint.setColor(Color.WHITE);
        scrubInnerPaint.setColor(Color.parseColor("#00E5FF"));

        textPaint.setColor(Color.parseColor("#8A93A2"));
        textPaint.setTextSize(28f);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setDarkMode(boolean dark) {
        this.darkMode = dark;
        bgPaint.setColor(Color.parseColor(dark ? "#12161D" : "#EEF2F7"));
        textPaint.setColor(Color.parseColor(dark ? "#8A93A2" : "#475569"));
        pinRingPaint.setColor(dark ? Color.WHITE : Color.parseColor("#0F172A"));
        scrubOuterPaint.setColor(dark ? Color.WHITE : Color.parseColor("#0F172A"));
        invalidate();
    }

    public void setRoute(float[] latLon, float[] speedsKmh) {
        this.latLon = latLon;
        this.speedsKmh = speedsKmh;
        this.scrubIndex = -1;
        invalidate();
    }

    public void setScrubIndex(int index) {
        this.scrubIndex = index;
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
        float pad = 34f;
        float drawW = Math.max(1f, w - 2 * pad);
        float drawH = Math.max(1f, h - 2 * pad);
        float scale = Math.min(drawW / spanLon, drawH / spanLat);
        float offsetX = (w - spanLon * scale) / 2f;
        float offsetY = (h - spanLat * scale) / 2f;

        float prevX = 0, prevY = 0, startX = 0, startY = 0, endX = 0, endY = 0;
        float scrubX = -1, scrubY = -1;
        int ptCount = latLon.length / 2;
        int stoppedRun = 0;
        float lastStopX = -100, lastStopY = -100;

        for (int p = 0; p < ptCount; p++) {
            float x = offsetX + (latLon[p * 2 + 1] - minLon) * scale;
            float y = h - (offsetY + (latLon[p * 2] - minLat) * scale);
            float spd = (speedsKmh != null && p < speedsKmh.length) ? speedsKmh[p] : 30f;

            if (p == 0) {
                startX = x;
                startY = y;
            } else {
                segPaint.setColor(colorForSpeed(spd));
                canvas.drawLine(prevX, prevY, x, y, segPaint);
            }

            if (p > 1 && p < ptCount - 2 && spd < 2.0f) {
                stoppedRun++;
                if (stoppedRun == 2 && Math.hypot(x - lastStopX, y - lastStopY) > 26f) {
                    canvas.drawCircle(x, y, 7f, stopPaint);
                    canvas.drawCircle(x, y, 7f, pinRingPaint);
                    lastStopX = x;
                    lastStopY = y;
                }
            } else {
                stoppedRun = 0;
            }

            if (p == scrubIndex) {
                scrubX = x;
                scrubY = y;
            }

            prevX = x;
            prevY = y;
            endX = x;
            endY = y;
        }

        // Start & End markers
        canvas.drawCircle(startX, startY, 13f, startPaint);
        canvas.drawCircle(startX, startY, 13f, pinRingPaint);
        canvas.drawText("S", startX, startY + 7f, pinTextPaint);

        canvas.drawCircle(endX, endY, 13f, endPaint);
        canvas.drawCircle(endX, endY, 13f, pinRingPaint);
        canvas.drawText("E", endX, endY + 7f, pinTextPaint);

        // Replay cursor
        if (scrubX >= 0 && scrubY >= 0) {
            canvas.drawCircle(scrubX, scrubY, 14f, scrubOuterPaint);
            canvas.drawCircle(scrubX, scrubY, 9f, scrubInnerPaint);
        }
    }
}
