package com.tablet.tripdashboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Lightweight Canvas bar chart for trip fuel spend (INR) and distance (km).
 */
public class FuelChartView extends View {

    public static class BarEntry {
        public final String label;
        public final double costInr;
        public final double distanceKm;

        public BarEntry(String label, double costInr, double distanceKm) {
            this.label = label;
            this.costInr = costInr;
            this.distanceKm = distanceKm;
        }
    }

    private final Paint bgPaint = new Paint();
    private final Paint gridPaint = new Paint();
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();
    private final List<BarEntry> entries = new ArrayList<>();

    public FuelChartView(Context context) {
        super(context);
        bgPaint.setColor(Color.parseColor("#12161D"));
        gridPaint.setColor(Color.parseColor("#252D3A"));
        gridPaint.setStrokeWidth(2f);

        barPaint.setColor(Color.parseColor("#00E5FF"));

        valuePaint.setColor(Color.parseColor("#E6EAF0"));
        valuePaint.setTextSize(22f);
        valuePaint.setTextAlign(Paint.Align.CENTER);

        labelPaint.setColor(Color.parseColor("#8A93A2"));
        labelPaint.setTextSize(21f);
        labelPaint.setTextAlign(Paint.Align.CENTER);
    }

    public void setEntries(List<BarEntry> items) {
        entries.clear();
        if (items != null) {
            int start = Math.max(0, items.size() - 8);
            for (int i = start; i < items.size(); i++) {
                entries.add(items.get(i));
            }
        }
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        canvas.drawRect(0, 0, w, h, bgPaint);

        if (entries.isEmpty()) {
            canvas.drawText("No trip fuel data yet", w / 2f, h / 2f + 8f, labelPaint);
            return;
        }

        double maxCost = 10.0;
        for (BarEntry e : entries) {
            if (e.costInr > maxCost) maxCost = e.costInr;
        }

        float padLeft = 24f;
        float padRight = 24f;
        float padTop = 44f;
        float padBottom = 52f;
        float chartW = Math.max(1f, w - padLeft - padRight);
        float chartH = Math.max(1f, h - padTop - padBottom);

        for (int g = 0; g <= 2; g++) {
            float gy = padTop + chartH * (g / 2f);
            canvas.drawLine(padLeft, gy, w - padRight, gy, gridPaint);
        }

        int count = entries.size();
        float slotW = chartW / count;
        float barW = Math.min(54f, slotW * 0.56f);

        for (int i = 0; i < count; i++) {
            BarEntry e = entries.get(i);
            float cx = padLeft + slotW * (i + 0.5f);
            float ratio = (float) Math.max(0.04, e.costInr / maxCost);
            float barH = chartH * ratio;
            float left = cx - barW / 2f;
            float top = padTop + (chartH - barH);
            float right = cx + barW / 2f;
            float bottom = padTop + chartH;

            barPaint.setColor(i == count - 1 ? Color.parseColor("#69F0AE") : Color.parseColor("#00E5FF"));
            barRect.set(left, top, right, bottom);
            canvas.drawRoundRect(barRect, 8f, 8f, barPaint);

            canvas.drawText(String.format(Locale.US, "₹%.0f", e.costInr), cx, top - 10f, valuePaint);
            canvas.drawText(e.label, cx, bottom + 26f, labelPaint);
        }
    }
}
