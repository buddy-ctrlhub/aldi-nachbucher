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
import android.provider.Telephony;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
    private static final String JS_CHECK = "(function(){try{"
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
            + "var txt='';for(var i=0;i<docs.length;i++){txt+='\\n'+docs[i].body.innerText+'\\n'+docs[i].body.textContent;}"
            + "var otp=/verify otp|verification code/i.test(txt);"
            + "var rest=null;"
            // Zuerst die eindeutige Portal-Zeile "Noch X GB" / "Noch X MB", sonst irgendein GB/MB-Wert.
            + "var gbn=txt.match(/Noch\\s*([\\d.,]+)\\s*GB/i);"
            + "var mbn=txt.match(/Noch\\s*([\\d.,]+)\\s*MB/i);"
            + "if(gbn){rest=parseFloat(gbn[1].replace(',','.'));}"
            + "else if(mbn){rest=parseFloat(mbn[1].replace(',','.'))/1024;}"
            // Kein generischer GB/MB-Fallback: lieber "unbekannt" als die falsche Zahl
            // von einem anderen Zähler auf der Seite (z. B. "25,2 GB von 25,2 GB").
            + "var hit=null;var cands=[];"
            + "if(!otp&&rest!==null&&(__FORCE__||rest<1.0)){"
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
            + "return JSON.stringify({rest:rest,clicked:clicked,otp:otp,cands:cands,url:location.href,len:txt.length,head:norm(txt).slice(0,160)});"
            + "}catch(e){return JSON.stringify({err:String((e&&e.message)||e)});}"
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
    private int unreadable;
    private int captures;
    // Einmal-Klick über die Schwelle (nur fürs API-Mitschneiden), nie auf etwas Bezahltes.
    private boolean forceClick;
    private long clickAt;
    private org.json.JSONObject apiCalls;
    private org.json.JSONArray apiTimeline;
    private static final int API_LOG_MAX = 120;
    private static final int API_TIMELINE_MAX = 300;
    private static final int API_SAMPLES = 5;

    // Daten-Log der mitgeschriebenen Aufrufe (offline in externen App-Dateien,
    // damit es über Neustarts und viele Buchungen hinweg gesammelt wird).
    // Struktur: { "calls": { "<methode> <host><pfad>": {…} }, "_timeline": [ … ] }
    private void loadApiLog() {
        org.json.JSONObject root = null;
        try {
            java.io.File f = new java.io.File(getExternalFilesDir(null), "api-log.json");
            if (f.exists()) {
                byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                root = new org.json.JSONObject(new String(b, "UTF-8"));
            }
        } catch (Exception ignored) {
        }
        if (root == null) root = new org.json.JSONObject();
        apiCalls = root.optJSONObject("calls");
        apiTimeline = root.optJSONArray("_timeline");
        if (apiCalls == null) {
            // Altes Format (nur flache Einträge) übernehmen.
            apiCalls = root;
        }
        if (apiTimeline == null) apiTimeline = new org.json.JSONArray();
    }

    private void saveApiLog() {
        try {
            java.io.File f = new java.io.File(getExternalFilesDir(null), "api-log.json");
            f.getParentFile().mkdirs();
            org.json.JSONObject root = new org.json.JSONObject();
            root.put("calls", apiCalls);
            root.put("_timeline", apiTimeline);
            java.nio.file.Files.write(f.toPath(), root.toString(2).getBytes("UTF-8"));
        } catch (Exception e) {
            log("API-Log speichern fehlgeschlagen");
        }
    }

    private void timelineAdd(String m, String path, String ctx, String body) {
        try {
            org.json.JSONObject ev = new org.json.JSONObject();
            ev.put("t", System.currentTimeMillis());
            ev.put("m", m);
            if (!path.isEmpty()) ev.put("p", path);
            if (!ctx.isEmpty()) ev.put("ctx", ctx);
            if (!body.isEmpty()) ev.put("b", body.substring(0, Math.min(120, body.length())));
            apiTimeline.put(ev);
            while (apiTimeline.length() > API_TIMELINE_MAX) {
                apiTimeline.remove(0);
            }
        } catch (Exception ignored) {
        }
    }

    // Sammelt Variationen (Query/Body), höchstens API_SAMPLES Stück, je ≤ 200 Zeichen.
    private void addSample(org.json.JSONObject e, String field, String value) {
        try {
            org.json.JSONArray a = e.optJSONArray(field);
            if (a == null) a = new org.json.JSONArray();
            String v = value.length() > 200 ? value.substring(0, 200) : value;
            for (int i = 0; i < a.length(); i++) {
                if (v.equals(a.optString(i))) return;
            }
            if (a.length() < API_SAMPLES) a.put(v);
            e.put(field, a);
        } catch (Exception ignored) {
        }
    }

    private static String hostOf(String u) {
        try {
            return new java.net.URI(u).getHost();
        } catch (Exception e) {
            return "";
        }
    }

    private static String pathOf(String u) {
        try {
            String p = new java.net.URI(u).getPath();
            return p == null ? "" : p;
        } catch (Exception e) {
            return "";
        }
    }

    // In welchem Zusammenhang kam der Aufruf: Laden, nach dem Gratis-Klick oder OTP?
    private String ctx() {
        long now = System.currentTimeMillis();
        if (clickAt > 0 && now - clickAt < 120000) return "nach-klick";
        if (otpSince > 0 && now - otpSince < 300000) return "otp";
        return "laden";
    }
    private android.hardware.display.VirtualDisplay virtualDisplay;
    private android.media.ImageReader screenReader;
    private android.app.Presentation presentation;

    // Mitschreiber: beobachtet fetch/XHR/Formular-Absendungen der Portal-Seite,
    // damit ein echter Gratis-Buchungsaufruf einmal erfasst und später identisch
    // wiederholt werden kann - nie selbst zusammengebaut.
    private static final String JS_HOOK =
            "(function(){try{"
            + "if(window.__rec)return 'schon';window.__rec=[];"
            + "function abs(u){try{return new URL(u,location.href).href;}catch(e){return u||'';}}"
            + "function rec(o){try{if(window.__rec.length<60){o.t=Date.now();window.__rec.push(o);}}catch(e){}}"
            + "function hdrs(h){var out={};try{if(!h)return out;"
            + "if(h instanceof Array||(h.length&&typeof h[0]==='object')){for(var i=0;i<h.length;i++){out[h[i][0]]=h[i][1];}}"
            + "else if(typeof h.forEach==='function'){h.forEach(function(v,k){out[k]=v;});}"
            + "else{for(var k in h){out[k]=h[k];}}}catch(e){}return out;}"
            + "var of=window.fetch;if(of){window.fetch=function(){"
            + "var a=arguments[0],init=arguments[1]||{};"
            + "var u=abs((typeof a==='string')?a:(a&&a.url)||'');"
            + "var m=(init.method||'GET').toUpperCase();"
            + "var b=typeof init.body==='string'?init.body:'';"
            + "rec({k:'req',m:m,u:u,b:b.slice(0,4000),h:hdrs(init.headers)});"
            + "var p=of.apply(this,arguments);"
            + "try{p.then(function(r){try{r.clone().text().then(function(t){rec({k:'resp',m:m,u:u,s:r.status,b:(t||'').slice(0,600)});});}catch(e){}});}catch(e){}"
            + "return p;};}"
            + "var X=XMLHttpRequest.prototype;var oo=X.open,os=X.send,osh=X.setRequestHeader;"
            + "X.open=function(m,u){this.__m=m;this.__u=u;this.__h={};return oo.apply(this,arguments);};"
            + "X.setRequestHeader=function(k,v){try{this.__h[k]=v;}catch(e){}return osh.apply(this,arguments);};"
            + "X.send=function(b){try{var x=this;"
            + "rec({k:'req',m:(x.__m||'GET').toUpperCase(),u:abs(x.__u),b:(typeof b==='string'?b:'').slice(0,4000),h:x.__h||{}});"
            + "x.addEventListener('load',function(){try{rec({k:'resp',m:(x.__m||'GET').toUpperCase(),u:abs(x.__u),s:x.status,b:(x.responseText||'').slice(0,600)});}catch(e){}});"
            + "}catch(e){}return os.apply(this,arguments);};"
            + "var fs=HTMLFormElement.prototype.submit;"
            + "HTMLFormElement.prototype.submit=function(){try{var fd=new FormData(this);var parts=[];fd.forEach(function(v,k){parts.push(k+'='+v);});"
            + "rec({k:'req',m:'FORM',u:abs(this.action||location.href),b:parts.join('&').slice(0,4000),h:{}});}catch(e){}return fs.apply(this,arguments);};"
            + "return 'ok';}catch(e){return 'fehler '+e;}})()";

    // Holt die mitgeschriebenen Aufrufe (nur ALDI-Domäne) und leert den Puffer.
    private static final String JS_COLLECT =
            "(function(){try{if(!window.__rec)return '[]';"
            + "var r=window.__rec;window.__rec=[];"
            + "return JSON.stringify(r.filter(function(x){return /^https?:\\/\\/[^\\/]*alditalk/i.test(x.u||'');}));"
            + "}catch(e){return '[]';}})()";

    // Aufrufe mit diesen Merkmalen werden nie als Buchungs-Vorlage gespeichert.
    private static final Pattern COST_HINT = Pattern.compile(
            "preis|price|€|euro|kauf|purchase|aufladen|topup|top-up|guthaben",
            Pattern.CASE_INSENSITIVE);

    // Sammelt den Mitschreiber ein: GETs auf Daten-Endpunkte und Nicht-GET-Aufrufe.
    private void collectCaptured() {
        web.evaluateJavascript(JS_COLLECT, raw -> {
            String res = raw;
            try {
                Object v = new org.json.JSONTokener(raw).nextValue();
                if (v instanceof String) res = (String) v;
            } catch (Exception ignored) {
            }
            try {
                org.json.JSONArray arr = new org.json.JSONArray(res);
                boolean changed = false;
                for (int i = 0; i < arr.length(); i++) {
                    org.json.JSONObject o = arr.getJSONObject(i);
                    String m = o.optString("m", "GET");
                    String u = o.optString("u", "");
                    String b = o.optString("b", "");
                    // Nur das ALDI-Portal selbst (Host prüfen, nicht die ganze URL -
                    // Analytics hängt die Seiten-URL als Parameter an).
                    java.util.regex.Matcher host =
                            Pattern.compile("^https?://([^/]+)", Pattern.CASE_INSENSITIVE).matcher(u);
                    if (!host.find() || !host.group(1).toLowerCase(java.util.Locale.ROOT).contains("alditalk")) {
                        continue;
                    }
                    // Statische Dateien (Skripte, Styles, Bilder, Schriften) ignorieren.
                    String path = u.replaceFirst("^https?://[^/]+", "").replaceFirst("[?#].*$", "");
                    if (path.matches(".*\\.(js|css|svg|png|jpe?g|gif|webp|ico|woff2?|ttf|eot)$")
                            || path.contains("/etc.clientlibs/") || path.contains("/assets/")) {
                        continue;
                    }
                    boolean interesting = !"GET".equals(m)
                            || Pattern.compile("api|rest|service|volume|usage|credit|verbrauch|daten|home",
                                    Pattern.CASE_INSENSITIVE).matcher(path).find();
                    if (!interesting) continue;
                    if (COST_HINT.matcher(u + " " + b).find()) {
                        continue;
                    }
                    // Nach Aktion sortiert in das Offline-Log schreiben:
                    // gruppiert nach Endpunkt, mit Variationen von Query und Body.
                    try {
                        String kind = o.optString("k", "req");
                        String callHost = hostOf(u);
                        String callPath = pathOf(u);
                        boolean resp = "resp".equals(kind);
                        String key = (resp ? "RESP " : "") + m + " " + callHost + callPath;
                        boolean isNew = !apiCalls.has(key);
                        if (isNew && apiCalls.length() >= API_LOG_MAX) continue;
                        org.json.JSONObject e = apiCalls.optJSONObject(key);
                        if (e == null) e = new org.json.JSONObject();
                        e.put("m", m);
                        e.put("host", callHost);
                        e.put("path", callPath);
                        e.put("kind", kind);
                        String c = ctx();
                        e.put("ctx_last", c);
                        org.json.JSONObject ctxs = e.optJSONObject("ctxs");
                        if (ctxs == null) ctxs = new org.json.JSONObject();
                        ctxs.put(c, ctxs.optInt(c) + 1);
                        e.put("ctxs", ctxs);
                        e.put("count", e.optInt("count") + 1);
                        if (!e.has("first")) e.put("first", System.currentTimeMillis());
                        e.put("last", System.currentTimeMillis());
                        if (resp) {
                            addSample(e, "status", String.valueOf(o.optInt("s", 0)));
                            if (!b.isEmpty()) addSample(e, "responses", b);
                        } else {
                            int q = u.indexOf('?');
                            if (q >= 0) addSample(e, "queries", u.substring(q + 1));
                            if (!b.isEmpty()) addSample(e, "bodies", b);
                            org.json.JSONObject h = o.optJSONObject("h");
                            if (h != null && h.length() > 0) addSample(e, "headers", h.toString());
                            String ct = h == null ? "" : h.optString("Content-Type",
                                    h.optString("content-type", ""));
                            if (!ct.isEmpty()) e.put("ct", ct);
                        }
                        apiCalls.put(key, e);
                        changed = true;
                        if (!resp && (!b.isEmpty() || !"GET".equals(m))) {
                            logPrefs.edit().putString("captured", o.toString()).apply();
                        }
                        timelineAdd((resp ? "RESP " : "") + m, callHost + callPath, c, b);
                        if (isNew) log("API neu: " + key + " [" + c + "]");
                        captures++;
                    } catch (Exception ignored) {
                    }
                }
                if (changed) saveApiLog();
            } catch (Exception e) {
                // kein JSON (Seite noch nicht bereit) - einfach beim nächsten Mal
            }
        });
    }

    private static String shortUrl(String u) {
        try {
            java.net.URI x = java.net.URI.create(u);
            String p = x.getPath();
            String s = x.getHost() + (p == null ? "" : p);
            return s.length() > 70 ? s.substring(0, 70) : s;
        } catch (Exception e) {
            return u.length() > 70 ? u.substring(0, 70) : u;
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler(Looper.getMainLooper());
        logPrefs = getSharedPreferences("log", MODE_PRIVATE);
        loadApiLog();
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
                if (needsLogin) {
                    // Sitzung abgelaufen: Anmeldefelder in der App wieder freigeben.
                    logPrefs.edit().putBoolean("loggedIn", false).apply();
                } else {
                    // Die Portal-Daten kommen erst nach dem Seitenaufbau.
                    checkTries = 0;
                    handler.postDelayed(MonitorService.this::runCheck, 8000);
                    // Mitschreiber setzen und alle 5 s die Aufrufe einsammeln.
                    web.evaluateJavascript(JS_HOOK, ignored -> { });
                    for (int k = 1; k <= 6; k++) handler.postDelayed(MonitorService.this::collectCaptured, k * 5000L);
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
            // Einmal auch über der Schwelle nach dem Gratis-Knopf schauen,
            // damit wir den Buchungs-API-Aufruf mitschneiden können.
            forceClick = true;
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
        boolean force = forceClick;
        forceClick = false;
        if (force) log("Einmal-Klick: schaue auch über 1 GB nach dem Gratis-Knopf");
        web.evaluateJavascript(JS_CHECK.replace("__FORCE__", force ? "true" : "false"), raw -> {
            try {
                // evaluateJavascript liefert die JS-Zeichenkette JSON-kodiert
                // (mit \-Quotes) - erst entschlüsseln, sonst findet die Suche nichts.
                String result = raw;
                try {
                    Object v = new org.json.JSONTokener(raw).nextValue();
                    if (v instanceof String) result = (String) v;
                } catch (Exception ignored) {
                }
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
                    unreadable = 0;
                    saveRest(rest);
                    ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                            .notify(NOTIF_ID, notification("Rest: " + rest.replace('.', ',') + " GB"));
                    double value = Double.parseDouble(rest);
                    if (clicked) {
                        clickAt = System.currentTimeMillis();
                        timelineAdd("KLICK", "", "nach-klick", "");
                        log("Kostenloses Nachbuchen wurde geklickt (" + rest + " GB übrig)");
                    }
                    else if (value < 1.0) log("Unter 1 GB – Nachbuchen-Knopf noch nicht gefunden, neuer Versuch");
                    else log(String.format(java.util.Locale.GERMANY, "Rest: %.2f GB – noch genug übrig", value));
                } else if (!needsLogin) {
                    if (checkTries++ < 10) {
                        // Seite evtl. noch am Rendern: gleiche Seite gleich nochmal prüfen.
                        log("Noch nicht lesbar: " + shortResult(result));
                        // Einmal pro Runde zusätzlich direkt per HTTP versuchen -
                        // die unsichtbare WebView rendert schwere Seiten nicht immer.
                        if (checkTries == 1) {
                            readRestViaHttp();
                            readRestViaApi();
                        }
                        handler.postDelayed(this::runCheck, 8000);
                    } else {
                        log("ALDI-Portal antwortet nicht – neuer Versuch in 5 Minuten: " + shortResult(result));
                        // Mehrmals erfolglos: wahrscheinlich abgelaufene Sitzung -
                        // dann die Anmeldung in der App wieder anbieten.
                        if (++unreadable >= 3) {
                            unreadable = 0;
                            logPrefs.edit().putBoolean("loggedIn", false).apply();
                            log("Anmeldung abgelaufen? Bitte in der App neu anmelden");
                        }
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

    // Zweiter Weg zum Restvolumen: die Portal-Seite direkt per HTTP mit den
    // WebView-Cookies holen und im HTML suchen - unabhängig davon, ob die
    // unsichtbare WebView die Seite wirklich rendert.
    private void readRestViaHttp() {
        new Thread(() -> {
            try {
                String cookie = CookieManager.getInstance().getCookie(PORTAL);
                HttpURLConnection c = (HttpURLConnection) new URL(PORTAL).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(15000);
                c.setReadTimeout(20000);
                if (cookie != null) c.setRequestProperty("Cookie", cookie);
                StringBuilder html = new StringBuilder();
                try (InputStream in = c.getInputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) html.append(new String(buf, 0, n, "UTF-8"));
                }
                c.disconnect();
                String plain = html.toString().replaceAll("<[^>]+>", " ")
                        .replace("&nbsp;", " ").replace("&amp;", "&");
                String rest = parseRest(plain);
                if (rest != null) {
                    saveRest(rest);
                    ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                            .notify(NOTIF_ID, notification("Rest: " + rest.replace('.', ',') + " GB"));
                    log("Rest per HTTP gelesen: " + rest + " GB");
                } else {
                    log("HTTP-Seite ohne Volumen-Angabe (" + plain.length() + " Zeichen)");
                }
            } catch (Exception e) {
                log("HTTP-Abruf fehlgeschlagen: " + e);
            }
        }).start();
    }

    // Genauer Weg: denselben Daten-Endpunkt aufrufen, den die Webapp selbst
    // nutzt (aus dem Mitschreiber), und die JSON-Antwort auswerten.
    private void readRestViaApi() {
        String cap = logPrefs.getString("captured", null);
        if (cap == null) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(cap);
            String u = o.optString("u", "");
            if (!"GET".equals(o.optString("m", "GET")) || !u.contains("/scs/")) return;
            new Thread(() -> {
                try {
                    String cookie = CookieManager.getInstance().getCookie(u);
                    HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("Accept", "application/json");
                    if (cookie != null) c.setRequestProperty("Cookie", cookie);
                    StringBuilder sb = new StringBuilder();
                    try (InputStream in = c.getInputStream()) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
                    }
                    c.disconnect();
                    String json = sb.toString();
                    log("API-Antwort " + c.getResponseCode() + ": "
                            + json.substring(0, Math.min(280, json.length())));
                    String rest = parseJsonRest(json);
                    if (rest != null) {
                        saveRest(rest);
                        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                                .notify(NOTIF_ID, notification("Rest: " + rest.replace('.', ',') + " GB"));
                        log("Rest per API: " + rest + " GB");
                    }
                } catch (Exception e) {
                    log("API-Abruf fehlgeschlagen: " + e);
                }
            }).start();
        } catch (Exception ignored) {
        }
    }

    // Sucht in der JSON-Antwort ein Restvolumen: bevorzugt Schlüssel mit
    // remaining/rest, gibt Werte in GB zurück (MB werden umgerechnet).
    static String parseJsonRest(String json) {
        try {
            org.json.JSONObject root = new org.json.JSONObject(json);
            return walkJson(root, "");
        } catch (Exception e) {
            return null;
        }
    }

    private static String walkJson(Object node, String path) {
        if (node instanceof org.json.JSONObject) {
            org.json.JSONObject o = (org.json.JSONObject) node;
            java.util.Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = o.opt(k);
                String hit = walkJson(v, path + "/" + k);
                if (hit != null) return hit;
            }
        } else if (node instanceof org.json.JSONArray) {
            org.json.JSONArray a = (org.json.JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                String hit = walkJson(a.opt(i), path + "[" + i + "]");
                if (hit != null) return hit;
            }
        } else if (node instanceof Number || (node instanceof String
                && ((String) node).matches("[0-9]+(?:[.,][0-9]+)?"))) {
            String p = path.toLowerCase(java.util.Locale.ROOT);
            if (p.contains("remaining") || p.contains("rest") || p.contains("left")) {
                double d = Double.parseDouble(node.toString().replace(',', '.'));
                if (p.contains("mb")) d = d / 1024;
                if (d >= 0 && d < 1000) {
                    return String.format(java.util.Locale.US, "%.2f", d);
                }
            }
        }
        return null;
    }

    // Sucht "Noch X GB" (Portal-Zeile) oder ersatzweise einen MB/GB-Wert.
    static String parseRest(String txt) {
        Matcher m = Pattern.compile("Noch\\s*([\\d.,]+)\\s*GB", Pattern.CASE_INSENSITIVE).matcher(txt);
        if (m.find()) return m.group(1).replace(',', '.');
        m = Pattern.compile("Noch\\s*([\\d.,]+)\\s*MB", Pattern.CASE_INSENSITIVE).matcher(txt);
        if (m.find()) return String.format(java.util.Locale.US, "%.3f",
                Double.parseDouble(m.group(1).replace(',', '.')) / 1024);
        return null;
    }

    // Kurzfassung der JS-Antwort für das Log (URL, Länge, Anfang des Seitentexts).
    private String shortResult(String result) {
        if (result == null) return "keine Antwort";
        String h = result;
        int i = h.indexOf("\"head\":\"");
        String head = i < 0 ? "" : h.substring(i + 8, Math.min(h.length(), i + 8 + 90)).replace("\\n", " ");
        int u = h.indexOf("\"url\":\"");
        String url = u < 0 ? "" : h.substring(u + 7, Math.min(h.length(), u + 7 + 70)).replace("\"", "");
        int l = h.indexOf("\"len\":");
        String len = l < 0 ? "?" : h.substring(l + 6, Math.min(h.length(), l + 14)).replaceAll("[^0-9].*$", "");
        int e = h.indexOf("\"err\":\"");
        if (e >= 0) return "fehler=" + h.substring(e + 7, Math.min(h.length(), e + 7 + 100));
        return "url=" + url + " len=" + len + " text=" + head
                + (i < 0 && u < 0 ? " roh=" + h.substring(0, Math.min(h.length(), 60)) : "");
    }

    // Restvolumen speichern: Wert, Verlauf (für die Kurve) und Widget/Kachel.
    private void saveRest(String rest) {
        String h = logPrefs.getString("restHistory", "");
        String[] parts = h.split(";");
        StringBuilder sb = new StringBuilder();
        for (int i = Math.max(0, parts.length - 199); i < parts.length; i++) {
            if (!parts[i].isEmpty()) sb.append(parts[i]).append(';');
        }
        sb.append(System.currentTimeMillis()).append(':').append(rest);
        logPrefs.edit().putString("rest", rest).putString("restHistory", sb.toString()).apply();
        RestWidget.update(this);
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
