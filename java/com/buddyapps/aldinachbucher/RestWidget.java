package com.buddyapps.aldinachbucher;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.service.quicksettings.TileService;
import android.widget.RemoteViews;

/**
 * Startbildschirm-Widget: zeigt das zuletzt gelesene Restvolumen.
 * Wird vom MonitorService aktualisiert, sobald ein neuer Wert da ist.
 */
public class RestWidget extends AppWidgetProvider {

    static void update(Context c) {
        SharedPreferences p = c.getSharedPreferences("log", Context.MODE_PRIVATE);
        String rest = p.getString("rest", null);
        String last = p.getString("last", "");
        long at = p.getLong("restAt", 0);
        String stamp = at > 0
                ? " · stand " + new java.text.SimpleDateFormat("HH:mm", java.util.Locale.GERMANY)
                        .format(new java.util.Date(at))
                : "";

        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_rest);
        v.setTextViewText(R.id.widget_value,
                rest != null ? rest.replace('.', ',') + " GB" : "–");
        v.setTextViewText(R.id.widget_sub,
                rest != null ? "ALDI-Nachbucher" + stamp : (last.isEmpty() ? "Noch kein Wert" : "wartet …"));

        PendingIntent open = PendingIntent.getActivity(c, 0,
                new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE
                        | PendingIntent.FLAG_UPDATE_CURRENT);
        v.setOnClickPendingIntent(R.id.widget_value, open);

        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, RestWidget.class));
        if (ids != null && ids.length > 0) m.updateAppWidget(ids, v);
        // Kachel im Vorhang ebenfalls auffrischen.
        try {
            TileService.requestListeningState(c,
                    new ComponentName(c, RestTile.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        update(c);
    }
}
