package com.tablet.tripdashboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * Lightweight 2D Canvas route preview (no Maps SDK overhead).
 */
public class RoutePreviewView extends View {

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint startPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint endPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint();
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private float[] latLon = null;

    public RoutePreviewView(Context context) {
        super(context);
        bgPaint.setColor(Color.parseColor("#14171C"));
        linePaint.setColor(Color.parseColor("#00E5FF"));
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(5f);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        startPaint.setColor(Color.parseColor("#4CAF50"));
        endPaint.setColor(Color.parseColor("#FF5252"));

        textPaint.setColor(Color.parseColor("#8A93A2"));
        textPaint.setTextSize(28f);
        textPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setRoute(float[] latLon) {
        this.latLon = latLon;
        invalidate();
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

        path.reset();
        float startX = 0, startY = 0, endX = 0, endY = 0;
        for (int i = 0; i < latLon.length; i += 2) {
            float x = offsetX + (latLon[i + 1] - minLon) * scale;
            float y = h - (offsetY + (latLon[i] - minLat) * scale);
            if (i == 0) {
                path.moveTo(x, y);
                startX = x;
                startY = y;
            } else {
                path.lineTo(x, y);
            }
            endX = x;
            endY = y;
        }

        canvas.drawPath(path, linePaint);
        canvas.drawCircle(startX, startY, 9f, startPaint);
        canvas.drawCircle(endX, endY, 9f, endPaint);
    }
}
