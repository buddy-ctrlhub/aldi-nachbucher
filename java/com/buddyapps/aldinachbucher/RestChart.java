package com.buddyapps.aldinachbucher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * Kleine Verlaufs-Kurve des Restvolumens (aus dem Offline-Verlauf der App).
 */
public class RestChart extends View {

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float[] values = new float[0];
    private long firstAt;
    private long lastAt;

    public RestChart(Context c) {
        super(c);
        line.setColor(0xFF202B78);
        line.setStrokeWidth(4);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        grid.setColor(0xFFE1E6F9);
        grid.setStrokeWidth(2);
        text.setColor(0xFF525252);
        text.setTextSize(30);
    }

    // Format: "zeit:rest;zeit:rest;…"
    void setHistory(String hist) {
        firstAt = 0;
        lastAt = 0;
        if (hist == null || hist.isEmpty()) {
            values = new float[0];
            invalidate();
            return;
        }
        String[] parts = hist.split(";");
        float[] v = new float[parts.length];
        int n = 0;
        for (String p : parts) {
            int i = p.indexOf(':');
            if (i < 0) continue;
            try {
                long at = Long.parseLong(p.substring(0, i));
                v[n++] = Float.parseFloat(p.substring(i + 1));
                if (firstAt == 0) firstAt = at;
                lastAt = at;
            } catch (Exception ignored) {
            }
        }
        values = java.util.Arrays.copyOf(v, n);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        for (int i = 1; i <= 3; i++) c.drawLine(0, h * i / 4f, w, h * i / 4f, grid);
        if (values.length < 2) {
            c.drawText("Noch kein Verlauf", 20, h / 2f, text);
            return;
        }
        float max = 2f;
        for (float v : values) max = Math.max(max, v);
        Path path = new Path();
        for (int i = 0; i < values.length; i++) {
            float x = w * i / (values.length - 1f);
            float y = h - (h * values[i] / max);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        c.drawPath(path, line);
        float min = values[0];
        for (float v : values) min = Math.min(min, v);
        c.drawText(String.format(java.util.Locale.GERMANY, "%.1f GB", values[values.length - 1]),
                20, 40, text);
        // Min/Max und seit wann: sonst ist der Verlauf nur Deko.
        String since = firstAt > 0
                ? " · seit " + new java.text.SimpleDateFormat("dd.MM.", java.util.Locale.GERMANY)
                        .format(new java.util.Date(firstAt))
                : "";
        c.drawText(String.format(java.util.Locale.GERMANY, "min %.1f · max %.1f", min, max) + since,
                20, h - 10, text);
    }
}
