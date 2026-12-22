package com.buddyapps.aldinachbucher;

import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/**
 * Schnell-Einstellungs-Kachel: Restvolumen direkt im Benachrichtigungs-Vorhang.
 * Ein Tipp öffnet die App.
 */
public class RestTile extends TileService {

    @Override
    public void onStartListening() {
        update(this);
    }

    @Override
    public void onClick() {
        android.content.Intent i = new android.content.Intent(this, MainActivity.class)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivityAndCollapse(i);
        } catch (Exception e) {
            startActivity(i);
        }
    }

    static void update(TileService s) {
        Tile t = s.getQsTile();
        if (t == null) return;
        SharedPreferences p = s.getSharedPreferences("log", MODE_PRIVATE);
        String rest = p.getString("rest", null);
        t.setLabel(rest != null ? rest.replace('.', ',') + " GB" : "ALDI");
        t.setIcon(Icon.createWithResource(s, R.mipmap.ic_launcher));
        t.setState(rest != null ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        t.updateTile();
    }
}
