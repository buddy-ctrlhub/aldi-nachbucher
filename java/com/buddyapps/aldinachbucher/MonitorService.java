package com.buddyapps.aldinachbucher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

/**
 * Vordergrunddienst: hält eine unsichtbare WebView auf dem ALDI-TALK-Portal und
 * bucht alle 15 Minuten das kostenlose "+1 GB" nach, sobald unter 1 GB übrig ist.
 * Verlangt ALDI einen Bestätigungscode, liest er die SMS und trägt ihn ein.
 * Aufladen, Käufe, Optionen und Tarif sind für immer gesperrt.
 */
public class MonitorService extends Service {

    static final String PORTAL = "https://www.alditalk-kundenportal.de/portal/auth/uebersicht/";
    private static final String CHANNEL = "monitor";
    private static final int NOTIF_ID = 2;
    private static final long INTERVAL_MS = 15 * 60 * 1000L;

    // Liest den Rest-Stand (GB oder MB); klickt NUR das kostenlose Nachbuchen, wenn unter 1 GB.
    // Die Portal-Seite lädt asynchron und ggf. im iframe, daher alle Dokumente durchsuchen.
    // Geklickt wird mit einer echten Pointer-Event-Kette an der Elementposition -
    // ein nacktes el.click() ignorieren solche Seiten oft.
    private static final String JS_CHECK = "(function(){"
            + "function norm(s){return (s||'').toLowerCase().replace(/\\u00a0/g,' ').replace(/\\s+/g,' ').trim();}"
            + "function realClick(el){"
            + "try{"
            + "var r=el.getBoundingClientRect();"
            + "var x=r.left+r.width/2,y=r.top+r.height/2;"
            + "var t=(el.ownerDocument.elementFromPoint(x,y))||el;"
            + "var opts={bubbles:true,cancelable:true,view:el.ownerDocument.defaultView,clientX:x,clientY:y};"
            + "['pointerdown','mousedown','pointerup','mouseup','click'].forEach(function(ev){"
            + "var C=(ev.indexOf('pointer')===0&&el.ownerDocument.defaultView.PointerEvent)?el.ownerDocument.defaultView.PointerEvent:el.ownerDocument.defaultView.MouseEvent;"
            + "t.dispatchEvent(new C(ev,opts));});"
            + "return t.tagName;"
            + "}catch(e){el.click();return 'fallback';}"
            + "}"
            + "var docs=[document];"
            + "var fr=document.querySelectorAll('iframe');"
            + "for(var i=0;i<fr.length;i++){try{var d=fr[i].contentDocument;if(d&&d.body)docs.push(d);}catch(e){}}"
            + "var txt='';for(var i=0;i<docs.length;i++){txt+='\\n'+docs[i].body.innerText;}"
            + "var otp=/verify otp|verification code/i.test(txt);"
            + "var rest=null;"
            + "var mb=txt.match(/([\\d.,]+)\\s*MB/);"
            + "var gb=txt.match(/Noch\\s*([\\d.,]+)\\s*GB/i);"
            + "if(mb){rest=parseFloat(mb[1].replace(',','.'))/1000;}"
            + "else if(gb){rest=parseFloat(gb[1].replace(',','.'));}"
            + "var hit=null;var cands=[];"
            + "if(!otp&&rest!==null&&rest<1.0){"
            + "for(var k=0;k<docs.length&&!hit;k++){"
            + "var els=docs[k].querySelectorAll('*');"
            + "for(var j=0;j<els.length;j++){"
            + "var t=norm((els[j].innerText||'')+' '+(els[j].getAttribute('aria-label')||''));"
            + "if(t.indexOf('gb')>=0&&cands.length<6)cands.push(t.slice(0,25));"
            + "var ok=t==='1 gb'||t==='+1 gb'||t==='+ 1 gb'||(t.indexOf('nachbuchen')>=0&&t.length<40);"
            + "var bad=/aufladen|guthaben|kaufen|€|euro|tarif|option|reise|ticket|ändern|wechseln|agb|preisliste/.test(t);"
            + "if(ok&&!bad){hit=els[j];}"
            + "}}"
            + "}"
            + "var clicked=null;"
            + "if(hit){realClick(hit);if(hit.parentElement)realClick(hit.parentElement);clicked=norm(hit.innerText);}"
            + "return JSON.stringify({rest:rest,clicked:clicked,otp:otp,cands:cands,url:location.href,len:txt.length});"
            + "})()";

    // Trägt den 6-stelligen Code in die OTP-Felder ein (native Setter für React-Seiten)
    // und drückt "Verify OTP".
    static String jsFillOtp(String code) {
        // Nur Ziffern: der Code wird in JavaScript eingesetzt, alles andere wäre eine Lücke.
        String digits = code == null ? "" : code.replaceAll("[^0-9]", "");
        return "(function(){"
                + "var code='" + digits + "';"
                + "var setter=Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype,'value').set;"
                + "var inputs=[].slice.call(document.querySelectorAll('input'));"
                + "var fields=inputs.filter(function(i){return i.offsetParent!==null&&(i.maxLength===1||i.type==='tel'||i.type==='number'||i.type==='text');});"
                + "var digits=code.split('');"
                + "if(fields.length>=digits.length){"
                + "for(var k=0;k<digits.length;k++){"
                + "var f=fields[k];f.focus();setter.call(f,digits[k]);"
                + "f.dispatchEvent(new Event('input',{bubbles:true}));"
                + "f.dispatchEvent(new Event('change',{bubbles:true}));"
                + "}}"
                + "var btns=document.querySelectorAll('button,a,[role=button]');var verified=null;"
                + "for(var b=0;b<btns.length;b++){"
                + "var t=(btns[b].innerText||'').toLowerCase();"
                + "if(t.indexOf('verify')>=0){btns[b].click();verified=t.trim();break;}"
                + "}"
                + "return JSON.stringify({fields:fields.length,verify:verified});"
                + "})()";
    }

    private WebView web;
    private Handler handler;
    private SharedPreferences logPrefs;
    private int otpAttempts;
    private long otpSince;
    private boolean needsLogin;
    private int checkTries;
    // Verhindert, dass ein neuer Seitenaufruf den laufenden Check überholt.
    private long loadStartedAt;
    private android.hardware.display.VirtualDisplay virtualDisplay;
    private android.media.ImageReader screenReader;
    private android.app.Presentation presentation;

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        logPrefs = getSharedPreferences("log", MODE_PRIVATE);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL,
                getString(R.string.channel_name), NotificationManager.IMPORTANCE_LOW));
        web = new WebView(this);
        // Die Seite braucht ein echtes Fenster, sonst rendert sie nicht (kein Text).
        // Statt eines unsichtbaren Overlays („Über anderen Apps anzeigen“ – genau das
        // meckert Play Protect bei fremden Apps an) läuft die WebView auf einem
        // eigenen virtuellen Bildschirm. Dafür braucht die App keine Berechtigung.
        try {
            android.hardware.display.DisplayManager dm =
                    (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
            screenReader = android.media.ImageReader.newInstance(1080, 1920,
                    android.graphics.PixelFormat.RGBA_8888, 2);
            virtualDisplay = dm.createVirtualDisplay("aldi-check", 1080, 1920,
                    getResources().getDisplayMetrics().densityDpi,
                    screenReader.getSurface(), 0, null, null);
            android.view.Display display = virtualDisplay != null ? virtualDisplay.getDisplay() : null;
            if (display == null) throw new IllegalStateException("kein virtueller Bildschirm");
            android.content.Context themed = new android.view.ContextThemeWrapper(
                    this, android.R.style.Theme_DeviceDefault_Dialog);
            presentation = new android.app.Presentation(themed, display);
            presentation.setContentView(web, new android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            presentation.show();
        } catch (Exception e) {
            log("Hintergrund-Anzeige fehlgeschlagen: " + e);
        }
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                loadStartedAt = 0;
                needsLogin = url.contains("signin") || url.contains("login");
                log(needsLogin ? "Nicht angemeldet – bitte in der App anmelden" : "Seite geladen");
                if (!needsLogin) {
                    // Die Portal-Daten kommen erst nach dem Seitenaufbau.
                    checkTries = 0;
                    handler.postDelayed(MonitorService.this::runCheck, 8000);
                }
            }
        });
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            // Läuft noch ein Ladevorgang (oder hängt er), nicht überholen.
            if (loadStartedAt > 0 && System.currentTimeMillis() - loadStartedAt < 3 * 60 * 1000L) {
                handler.postDelayed(this, 60 * 1000L);
                return;
            }
            loadStartedAt = System.currentTimeMillis();
            // Die Portal-Daten kommen erst nach dem Seitenaufbau.
            web.loadUrl(PORTAL);
            handler.postDelayed(this, nextDelay());
        }
    };

    // Klug statt stumpf: nahe der 1-GB-Schwelle öfter prüfen, sonst selten -
    // und bei ausgeschaltetem Bildschirm immer selten (Akku).
    private long nextDelay() {
        boolean interactive = ((android.os.PowerManager) getSystemService(POWER_SERVICE)).isInteractive();
        if (!interactive) return INTERVAL_MS;
        try {
            String r = logPrefs.getString("rest", null);
            if (r != null && Double.parseDouble(r) < 1.2) return 2 * 60 * 1000L;
        } catch (Exception ignored) {
        }
        return INTERVAL_MS;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIF_ID, notification(logPrefs.getString("last", "Startet …")));
        if (intent != null && "check_now".equals(intent.getAction())) {
            // Sofort prüfen statt auf den nächsten Tick zu warten.
            handler.removeCallbacks(tick);
            handler.post(tick);
        } else {
            handler.removeCallbacks(tick);
            handler.postDelayed(tick, 20000);
        }
        return START_STICKY;
    }

    private Notification notification(String text) {
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("ALDI-Nachbucher")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }

    private void runCheck() {
        web.evaluateJavascript(JS_CHECK, result -> {
            try {
                if (result.contains("\"otp\":true")) {
                    log("ALDI fragt einen Bestätigungscode – wird aus der SMS eingetragen");
                    otpAttempts = 0;
                    otpSince = System.currentTimeMillis();
                    tryFillOtp();
                    return;
                }
                int i = result.indexOf("\"rest\":");
                int j = i < 0 ? -1 : result.indexOf(',', i);
                String rest = i < 0 ? null : result.substring(i + 7, j < 0 ? result.length() : j).trim();
                boolean clicked = result.contains("\"clicked\":\"");
                if (rest != null && !rest.isEmpty() && !"null".equals(rest)) {
                    logPrefs.edit().putString("rest", rest).apply();
                    ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                            .notify(NOTIF_ID, notification("Rest: " + rest.replace('.', ',') + " GB"));
                    double value = Double.parseDouble(rest);
                    if (clicked) log("Unter 1 GB – kostenloses Nachbuchen wurde geklickt");
                    else if (value < 1.0) log("Unter 1 GB – Nachbuchen-Knopf noch nicht gefunden, neuer Versuch");
                    else log(String.format(java.util.Locale.GERMANY, "Rest: %.2f GB – noch genug übrig", value));
                } else if (!needsLogin) {
                    if (checkTries++ < 2) {
                        // Seite evtl. noch am Rendern: gleiche Seite gleich nochmal prüfen.
                        log("Restvolumen noch nicht lesbar – prüfe erneut …");
                        handler.postDelayed(this::runCheck, 6000);
                    } else {
                        log("ALDI-Portal antwortet nicht – neuer Versuch in 5 Minuten");
                        // Wartung/Server down: öfter erneut anklopfen statt 15 Minuten warten -
                        // so packt sie es direkt nach Ende der Wartung.
                        handler.removeCallbacks(tick);
                        handler.postDelayed(tick, 5 * 60 * 1000L);
                    }
                }
            } catch (Exception e) {
                log("Prüfung fehlgeschlagen – neuer Versuch läuft");
            }
        });
    }

    // Der Code kommt per SMS an dieselbe SIM. Gelesen wird er aus der
    // Benachrichtigung (SmsNotifyListener) - ohne SMS-Berechtigung, damit
    // Play Protect die App nicht als SMS-Dieb einstuft.
    private void tryFillOtp() {
        String code = latestOtp();
        if (code == null) {
            if (otpAttempts++ < 24) {
                log("OTP: warte auf die SMS …");
                handler.postDelayed(this::tryFillOtp, 5000);
            } else {
                log("OTP: keine SMS gefunden – bitte Code selbst eintippen");
            }
            return;
        }
        web.evaluateJavascript(jsFillOtp(code), result -> log("OTP eingetragen: " + result));
    }

    // Code, den der Benachrichtigungsdienst seit dem Öffnen der Code-Seite gesehen hat.
    private String latestOtp() {
        SharedPreferences p = getSharedPreferences(SmsNotifyListener.PREFS, MODE_PRIVATE);
        String code = p.getString("code", null);
        long at = p.getLong("at", 0);
        if (code == null || at < otpSince - 5000 || System.currentTimeMillis() - at > 10 * 60 * 1000L) {
            return null;
        }
        p.edit().remove("code").apply();
        return code;
    }

    private void log(String line) {
        String entry = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.GERMANY)
                .format(new java.util.Date()) + "  " + line;
        // Kurzer Verlauf für die Details-Ansicht, neueste Zeile zuerst.
        String[] old = logPrefs.getString("history", "").split("\n");
        StringBuilder history = new StringBuilder(entry).append('\n');
        for (int i = 0; i < Math.min(old.length, 9) && old[i].length() > 0; i++) {
            history.append(old[i]).append('\n');
        }
        logPrefs.edit().putString("last", entry).putString("history", history.toString()).apply();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (web != null) {
            if (presentation != null) {
                try { presentation.dismiss(); } catch (Exception ignored) { }
            }
            if (virtualDisplay != null) {
                try { virtualDisplay.release(); } catch (Exception ignored) { }
            }
            if (screenReader != null) {
                try { screenReader.close(); } catch (Exception ignored) { }
            }
            web.destroy();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
