package com.buddyapps.aldinachbucher;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Startet den Hintergrunddienst nach einem Neustart des Handys neu. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String a = intent == null ? null : intent.getAction();
        boolean start = Intent.ACTION_BOOT_COMPLETED.equals(a)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)
                || "android.intent.action.QUICKBOOT_POWERON".equals(a);
        if (start && ctx.getSharedPreferences("log", Context.MODE_PRIVATE)
                        .getBoolean("auto", true)) {
            try {
                ctx.startForegroundService(new Intent(ctx, MonitorService.class));
            } catch (Exception ignored) {
                // Android kann den Start im Hintergrund verbieten - dann beim nächsten Öffnen der App.
            }
        }
    }
}
