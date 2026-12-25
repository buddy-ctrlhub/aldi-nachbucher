package com.buddyapps.aldinachbucher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.View;

/**
 * Ruhige Verlaufs-Kurve des Restvolumens auf der blauen Karte:
 * orange Linie, dezente Hilfslinien, darunter nur Minimum, Maximum und Startdatum.
 */
public class RestChart extends View {

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private float[] values = new float[0];
    private long firstAt;

    public RestChart(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        // Orange auf Blau: 6.95:1 - die Linie bleibt auch bei Sonne erkennbar.
        line.setColor(0xFFFFB067);
        line.setStrokeWidth(3f * density);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        grid.setColor(0x26FFFFFF);
        grid.setStrokeWidth(1f * density);
        text.setColor(0xD9FFFFFF);
        text.setTextSize(11.5f * density);
        text.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
    }

    // Format: "zeit:rest;zeit:rest;…"
    void setHistory(String hist) {
        firstAt = 0;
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
                float val = Float.parseFloat(p.substring(i + 1));
                // Alte Fehlmessungen (z. B. 25 GB) würden die Kurve plattdrücken.
                if (!Float.isFinite(val) || val < 0f || val > 5f) continue;
                v[n++] = val;
                if (firstAt == 0) firstAt = at;
            } catch (Exception ignored) {
            }
        }
        float[] next = java.util.Arrays.copyOf(v, n);
        if (!java.util.Arrays.equals(next, values)) {
            values = next;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float padX = 2f * density;
        float top = 8f * density;
        float plotH = Math.max(1f, h - 8f * density - 24f * density);
        float plotW = Math.max(1f, w - 2f * padX);

        if (values.length < 2) {
            float y = 8f * density + plotH / 2f + 4f * density;
            c.drawText("Noch kein Verlauf", padX, y, text);
            return;
        }

        for (int i = 1; i <= 3; i++) {
            float y = top + plotH * i / 4f;
            c.drawLine(padX, y, w - padX, y, grid);
        }

        float scaleMax = 2f;
        float max = values[0];
        float min = values[0];
        for (float v : values) {
            scaleMax = Math.max(scaleMax, v);
            max = Math.max(max, v);
            min = Math.min(min, v);
        }
        Path path = new Path();
        for (int i = 0; i < values.length; i++) {
            float x = padX + plotW * i / (values.length - 1f);
            float y = top + plotH - (plotH * values[i] / scaleMax);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        c.drawPath(path, line);

        String since = firstAt > 0
                ? " · seit " + new java.text.SimpleDateFormat("dd.MM.", java.util.Locale.GERMANY)
                        .format(new java.util.Date(firstAt))
                : "";
        String caption = String.format(java.util.Locale.GERMANY, "min %.1f · max %.1f GB", min, max)
                + since;
        c.drawText(caption, padX, h - 4f * density, text);
    }
}
