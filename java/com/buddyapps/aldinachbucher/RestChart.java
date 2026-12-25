package com.buddyapps.aldinachbucher;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/**
 * Kleine Verlaufs-Kurve des Restvolumens (aus dem Offline-Verlauf der App)
 * auf der blauen Restvolumen-Karte: helle Schrift, orange Linie.
 */
public class RestChart extends View {

    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint grid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private float[] values = new float[0];
    private long firstAt;
    private long lastAt;

    public RestChart(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        // Orange auf Blau: 6.95:1 - die Linie bleibt auch bei Sonne erkennbar.
        line.setColor(0xFFFFB067);
        line.setStrokeWidth(3f * density);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        grid.setColor(0x33FFFFFF);
        grid.setStrokeWidth(1.5f * density);
        text.setColor(0xCCFFFFFF);
        text.setTextSize(11 * density);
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
                float val = Float.parseFloat(p.substring(i + 1));
                // Alte Fehlmessungen (z. B. 25 GB) würden die Kurve plattdrücken.
                if (!Float.isFinite(val) || val < 0f || val > 5f) continue;
                v[n++] = val;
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
        float padX = 2f * density;
        // Oben und unten Platz für die Beschriftung lassen, damit die Linie
        // nicht durch den Text läuft.
        float top = 22f * density;
        float plotH = Math.max(1f, h - top - 22f * density);
        float plotW = Math.max(1f, w - 2f * padX);
        for (int i = 1; i <= 3; i++) {
            float y = top + plotH * i / 4f;
            c.drawLine(padX, y, w - padX, y, grid);
        }
        if (values.length < 2) {
            c.drawText("Noch kein Verlauf", padX, top + plotH / 2f + 4f * density, text);
            return;
        }
        c.drawText("Verlauf", padX, 14f * density, text);
        float max = 2f;
        for (float v : values) max = Math.max(max, v);
        Path path = new Path();
        for (int i = 0; i < values.length; i++) {
            float x = padX + plotW * i / (values.length - 1f);
            float y = top + plotH - (plotH * values[i] / max);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        c.drawPath(path, line);
        float min = values[0];
        for (float v : values) min = Math.min(min, v);
        // Min/Max und seit wann: sonst ist der Verlauf nur Deko.
        String since = firstAt > 0
                ? " · seit " + new java.text.SimpleDateFormat("dd.MM.", java.util.Locale.GERMANY)
                        .format(new java.util.Date(firstAt))
                : "";
        c.drawText(String.format(java.util.Locale.GERMANY, "min %.1f · max %.1f", min, max) + since,
                padX, h - 5f * density, text);
    }
}
