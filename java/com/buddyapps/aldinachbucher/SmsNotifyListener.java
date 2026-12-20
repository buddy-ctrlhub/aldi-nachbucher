package com.buddyapps.aldinachbucher;

import android.app.Notification;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Holt den ALDI-Bestätigungscode aus der SMS-Benachrichtigung, statt das SMS-Konto
 * der App zu öffnen. Das ersetzt die READ_SMS-Berechtigung - genau die lässt
 * Play Protect bei fremden Apps anschlagen. Gespeichert wird nur der Code,
 * nie der Text der Nachricht.
 */
public class SmsNotifyListener extends NotificationListenerService {

    static final String PREFS = "aldi_notify";
    private static final Pattern CODE = Pattern.compile("(?<!\\d)(\\d{4,8})(?!\\d)");

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null) return;
        Notification n = sbn.getNotification();
        if (n == null || n.extras == null) return;
        Bundle x = n.extras;
        StringBuilder sb = new StringBuilder();
        append(sb, x.getCharSequence(Notification.EXTRA_TITLE));
        append(sb, x.getCharSequence(Notification.EXTRA_TEXT));
        append(sb, x.getCharSequence(Notification.EXTRA_BIG_TEXT));
        CharSequence[] lines = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) for (CharSequence c : lines) append(sb, c);
        String text = sb.toString();
        if (text.isEmpty()) return;

        // SMS-Benachrichtigungen: von der Nachrichten-App oder mit ALDI im Text.
        String pkg = sbn.getPackageName().toLowerCase();
        boolean smsLike = pkg.contains("messag") || pkg.contains("sms") || pkg.contains("mms")
                || text.toLowerCase().contains("aldi");
        if (!smsLike) return;

        Matcher m = CODE.matcher(text);
        if (!m.find()) return;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString("code", m.group(1))
                .putLong("at", System.currentTimeMillis())
                .apply();
    }

    @Override
    public void onListenerConnected() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("on", true).apply();
    }

    @Override
    public void onListenerDisconnected() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("on", false).apply();
    }

    private static void append(StringBuilder sb, CharSequence c) {
        if (c != null) sb.append(c).append(' ');
    }

    /** Ist der Benachrichtigungszugriff in den Android-Einstellungen aktiv? */
    static boolean enabled(Context ctx) {
        String flat = Settings.Secure.getString(ctx.getContentResolver(),
                "enabled_notification_listeners");
        return flat != null && flat.contains(ctx.getPackageName());
    }
}
