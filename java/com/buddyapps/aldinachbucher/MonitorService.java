package com.buddyapps.aldinachbucher;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.TrafficStats;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Telephony;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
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



    private WebView web;
    private Handler handler;
    // Alle HTTP-Nebenarbeiten laufen gebündelt: ein Ort für Abbruch und Fehler.
    private final java.util.concurrent.ExecutorService io =
            java.util.concurrent.Executors.newSingleThreadExecutor();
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
    private long lastTrafficBytes = -1;
    private long apiFailAt;
    private boolean portalOpen;
    private volatile boolean alive = true;
    private volatile boolean apiBusy;
    private volatile boolean booking;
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

    // Sensible Werte (Tokens, Cookies, Passwörter, OTPs) werden vor dem Schreiben
    // ins API-Log maskiert - das Log ist lokal, wird aber geteilt.
    private static final Pattern SECRET = Pattern.compile(
            "(?i)((?:authorization|cookie|set-cookie|password|passwort|token|secret|otp|pin|session)[\\w-]{0,20}[=:]\\s*)([^&;\\s,\"}]+)");

    private static String redact(String s) {
        return s == null ? null : SECRET.matcher(s).replaceAll("$1***");
    }

    private void timelineAdd(String m, String path, String ctx, String body) {
        try {
            org.json.JSONObject ev = new org.json.JSONObject();
            ev.put("t", System.currentTimeMillis());
            ev.put("m", m);
            if (!path.isEmpty()) ev.put("p", path);
            if (!ctx.isEmpty()) ev.put("ctx", ctx);
            if (!body.isEmpty()) {
                String redacted = redact(body);
                ev.put("b", redacted.substring(0, Math.min(120, redacted.length())));
            }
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
            String redacted = redact(value);
            String v = redacted.length() > 200 ? redacted.substring(0, 200) : redacted;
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

    // Aufrufe mit diesen Merkmalen werden nie als Buchungs-Vorlage gespeichert.
    private static final Pattern COST_HINT = Pattern.compile(
            "preis|price|€|euro|kauf|purchase|aufladen|topup|top-up|guthaben",
            Pattern.CASE_INSENSITIVE);

    // Sammelt den Mitschreiber ein: GETs auf Daten-Endpunkte und Nicht-GET-Aufrufe.
    private void collectCaptured() {
        web.evaluateJavascript(PortalScripts.COLLECT, raw -> {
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
                            || Pattern.compile("api|rest|service|volume|usage|credit|verbrauch|daten|home|offers",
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
                        boolean isGet = "GET".equals(m);
                        if (!resp) {
                            if (isGet && ApiBooking.isRestUrl(u)) {
                                // Leichter Volumen-Endpunkt merken (offers vor caseApi).
                                String prev = logPrefs.getString("capturedRest", null);
                                boolean prevOffers = prev != null && prev.contains("/offers");
                                if (callPath.contains("/offers") ? !prevOffers : prev == null) {
                                    logPrefs.edit().putString("capturedRest", o.toString())
                                            .putString("captured", o.toString()).apply();
                                }
                            } else if (!isGet && !"FORM".equals(m)
                                    && "nach-klick".equals(c)
                                    && ApiBooking.replayBlockReason(m, u, b) == null) {
                                // Echter Gratis-Buchungsaufruf direkt nach dem +1-GB-Klick.
                                org.json.JSONObject bk = new org.json.JSONObject(o.toString());
                                bk.put("at", System.currentTimeMillis());
                                logPrefs.edit().putString("capturedBook", bk.toString()).apply();
                                log("Buchungsaufruf erfasst: " + m + " " + shortUrl(u));
                            }
                        } else {
                            // Antwort zum gemerkten Buchungsaufruf nachtragen (Status/Text).
                            String cb = logPrefs.getString("capturedBook", null);
                            if (cb != null) {
                                try {
                                    org.json.JSONObject bk = new org.json.JSONObject(cb);
                                    if (m.equals(bk.optString("m"))
                                            && callPath.equals(pathOf(bk.optString("u")))) {
                                        bk.put("s", o.optInt("s", 0));
                                        if (!b.isEmpty()) bk.put("rs", b);
                                        logPrefs.edit().putString("capturedBook", bk.toString()).apply();
                                    }
                                } catch (Exception ignored) {
                                }
                            }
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
        handler.postDelayed(trafficWatch, CheckTiming.WATCH_MS);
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
        // Die unsichtbare WebView hält die Portal-Sitzung: keine lokalen Dateien,
        // kein Content-Zugriff, kein gemischtes http.
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public android.webkit.WebResourceResponse shouldInterceptRequest(
                    WebView view, android.webkit.WebResourceRequest request) {
                try {
                    String u = request.getUrl() == null ? null : request.getUrl().toString();
                    if (u != null && "GET".equalsIgnoreCase(request.getMethod())
                            && ApiBooking.isRestUrl(u) && u.contains("/offers")) {
                        String prev = logPrefs.getString("capturedRest", null);
                        if (prev == null || !prev.contains(u)) {
                            org.json.JSONObject o = new org.json.JSONObject();
                            o.put("m", "GET");
                            o.put("u", u);
                            logPrefs.edit().putString("capturedRest", o.toString())
                                    .putString("captured", o.toString()).apply();
                        }
                    }
                } catch (Exception ignored) {
                }
                return null;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url == null || url.startsWith("about:blank")) return;
                loadStartedAt = 0;
                needsLogin = url.contains("signin") || url.contains("login");
                log(needsLogin ? "Nicht angemeldet – bitte in der App anmelden" : "Seite geladen");
                if (!needsLogin) {
                    // Die Portal-Daten kommen erst nach dem Seitenaufbau.
                    checkTries = 0;
                    handler.postDelayed(MonitorService.this::runCheck, 8000);
                    // Mitschreiber setzen und alle 5 s die Aufrufe einsammeln.
                    if (logPrefs.getBoolean("recorder", true)) {
                        web.evaluateJavascript(PortalScripts.HOOK, ignored -> { });
                        for (int k = 1; k <= 6; k++) handler.postDelayed(MonitorService.this::collectCaptured, k * 5000L);
                    }
                }
            }
        });
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            // Während einer API-Buchung und deren Restprüfung nicht dazwischenfunken.
            if (booking) {
                handler.postDelayed(this, 10000L);
                return;
            }
            // Läuft noch ein Ladevorgang (oder hängt er), nicht überholen.
            if (loadStartedAt > 0 && System.currentTimeMillis() - loadStartedAt < 3 * 60 * 1000L) {
                handler.postDelayed(this, 60 * 1000L);
                return;
            }
            // Manueller Knopf: volle Portalseite laden und den Gratis-Knopf drücken.
            if (forceClick) {
                loadPortal();
                return;
            }
            // Sonst zuerst den winzigen API-Abruf versuchen; die schwere Seite
            // wird erst geladen, wenn es unter 1 GB geht oder die API scheitert.
            checkViaApi();
        }
    };

    // Sobald über Mobilfunk Daten fließen, kann die 1-GB-Schwelle jederzeit
    // erreicht sein: dann den kleinen API-Wert sofort statt erst in Minuten holen.
    private final Runnable trafficWatch = new Runnable() {
        @Override
        public void run() {
            if (!alive) return;
            long rx = TrafficStats.getMobileRxBytes();
            long tx = TrafficStats.getMobileTxBytes();
            boolean supported = rx >= 0 || tx >= 0;
            long total = (rx < 0 ? 0 : rx) + (tx < 0 ? 0 : tx);
            if (!supported) {
                lastTrafficBytes = -1;
            } else if (lastTrafficBytes < 0) {
                lastTrafficBytes = total;
            } else if (CheckTiming.trafficFlowed(lastTrafficBytes, total)) {
                lastTrafficBytes = total;
                if (!booking && !apiBusy && !forceClick && !portalOpen
                        && loadStartedAt == 0
                        && System.currentTimeMillis() - apiFailAt > 60_000L
                        && logPrefs.getBoolean("apiRest", true)
                        && capturedApiUrl() != null) {
                    checkViaApi(true);
                }
            }
            handler.postDelayed(this, CheckTiming.WATCH_MS);
        }
    };

    private void scheduleTick(long delay) {
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, delay);
    }

    private void loadPortal() {
        portalOpen = true;
        loadStartedAt = System.currentTimeMillis();
        web.loadUrl(PORTAL);
        scheduleTick(portalDelay());
    }

    // Portalseite so selten wie möglich laden (sie kostet Daten und CPU).
    private long portalDelay() {
        try {
            String r = logPrefs.getString("rest", null);
            if (r != null && Double.parseDouble(r) < 1.2) return 2 * 60 * 1000L;
        } catch (Exception ignored) {
        }
        if (logPrefs.getBoolean("fastCheck", false)) return 5 * 60 * 1000L;
        return INTERVAL_MS;
    }

    // Leichte API-Prüfung: winziges JSON statt kompletter Portalseite.
    private long apiDelay(double rest) {
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        boolean interactive = pm != null && pm.isInteractive();
        return CheckTiming.apiDelayMs(rest, interactive,
                logPrefs.getBoolean("fastCheck", false));
    }

    private void checkViaApi() {
        checkViaApi(false);
    }

    private void checkViaApi(boolean quiet) {
        if (!logPrefs.getBoolean("apiRest", true) || capturedApiUrl() == null) {
            if (!quiet) loadPortal();
            return;
        }
        fetchRestViaApi(rest -> {
            if (rest == null) {
                apiFailAt = System.currentTimeMillis();
                if (!quiet) loadPortal();
                return;
            }
            apiFailAt = 0;
            double v;
            try {
                v = Double.parseDouble(rest);
            } catch (Exception e) {
                if (!quiet) loadPortal();
                return;
            }
            boolean changed = !rest.equals(logPrefs.getString("rest", null));
            logPrefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply();
            if (changed) {
                saveRest(rest);
                ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                        .notify(NOTIF_ID, notification("Rest: " + rest.replace('.', ',') + " GB"));
            }
            if (v <= 1.0) {
                if (clickAt > 0 && System.currentTimeMillis() - clickAt < 2 * 60 * 1000L) {
                    // Direkt nach dem Klick erst der Buchung Zeit geben - nicht
                    // die Portalseite neu laden und ein zweites Mal klicken.
                    if (!quiet) log(String.format(java.util.Locale.GERMANY,
                            "Rest per API: %.2f GB – Buchung wird noch verarbeitet", v));
                    scheduleTick(30 * 1000L);
                } else {
                    log(String.format(java.util.Locale.GERMANY,
                            "Rest per API: %.2f GB – Portal wird zum Nachbuchen geladen", v));
                    loadPortal();
                }
            } else {
                if (changed) log(String.format(java.util.Locale.GERMANY,
                        "Rest per API: %.2f GB – noch genug übrig", v));
                scheduleTick(apiDelay(v));
                if (clickAt > 0 && System.currentTimeMillis() - clickAt < 5 * 60 * 1000L) {
                    // Buchung ist offenbar durch: schwere Portalseite wieder entladen.
                    handler.postDelayed(() -> {
                        if (alive) stopPortalPage();
                    }, 5000L);
                }
            }
        });
    }

    private interface RestCb {
        void onRest(String rest);
    }

    // Nur ALDI über HTTPS als Ziel - eine manipulierte Logzeile darf die
    // Portal-Cookies nie an einen fremden Host schicken.
    private String capturedApiUrl() {
        // Eigener Schlüssel nur für den GET-Volumenabruf - ein POST (Buchung)
        // überschreibt ihn nie, sonst würde die leichte Prüfung ausfallen.
        for (String key : new String[]{"capturedRest", "captured"}) {
            String cap = logPrefs.getString(key, null);
            if (cap == null) continue;
            try {
                org.json.JSONObject o = new org.json.JSONObject(cap);
                String u = o.optString("u", "");
                if ("GET".equals(o.optString("m", "GET")) && ApiBooking.isRestUrl(u)) return u;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private void fetchRestViaApi(final RestCb done) {
        String u = capturedApiUrl();
        if (u == null || apiBusy) {
            done.onRest(null);
            return;
        }
        apiBusy = true;
        io.execute(() -> {
            String rest = null;
            int status = 0;
            HttpURLConnection c = null;
            try {
                String cookie = CookieManager.getInstance().getCookie(u);
                c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                c.setRequestProperty("Accept", "application/json");
                if (cookie != null) c.setRequestProperty("Cookie", cookie);
                status = c.getResponseCode();
                if (status >= 200 && status < 300) {
                    StringBuilder sb = new StringBuilder();
                    try (InputStream in = c.getInputStream()) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, "UTF-8"));
                    }
                    String body = sb.toString();
                    rest = RestParser.parseJsonRest(body);
                    RestParser.OfferInfo info = RestParser.parseOffersInfo(body);
                    if (info != null) saveOfferInfo(info);
                }
            } catch (Exception e) {
                // null -> schwere Portalseite als Rückfall
            } finally {
                if (c != null) c.disconnect();
                apiBusy = false;
            }
            final String r = rest;
            final int code = status;
            handler.post(() -> {
                if (!alive) return;
                if (r == null) log("API-Prüfung ohne Volumen" + (code > 0 ? " (HTTP " + code + ")" : ""));
                done.onRest(r);
            });
        });
    }

    // API-Nachbuchen: wiederholt EINEN zuvor nach dem Gratis-Klick beobachteten
    // Aufruf. Schutz: nur ALDI-HTTPS, nur POST/PUT/PATCH, kein Kosten-Muster,
    // vorher Rest lesen, danach Rest erneut prüfen - keine automatische Wiederholung.
    private void apiBookNow() {
        if (booking) {
            log("API-Buchung läuft noch");
            return;
        }
        String cb = logPrefs.getString("capturedBook", null);
        if (cb == null) {
            log("API-Buchung: noch kein Gratis-Buchungsaufruf erfasst – erst „Jetzt nachbuchen“");
            return;
        }
        final String m, u, b;
        final org.json.JSONObject h;
        final int seenStatus;
        try {
            org.json.JSONObject bk = new org.json.JSONObject(cb);
            m = bk.optString("m", "");
            u = bk.optString("u", "");
            b = bk.optString("b", "");
            org.json.JSONObject hh = bk.optJSONObject("h");
            h = hh == null ? new org.json.JSONObject() : hh;
            seenStatus = bk.optInt("s", 0);
        } catch (Exception e) {
            log("API-Buchung: gespeicherter Aufruf unlesbar");
            return;
        }
        String reason = ApiBooking.replayBlockReason(m, u, b);
        if (reason != null) {
            log("API-Buchung gesperrt: " + reason);
            return;
        }
        if (!ApiBooking.responseAcceptable(seenStatus)) {
            log("API-Buchung gesperrt: beobachtete Antwort war HTTP " + seenStatus);
            return;
        }
        booking = true;
        log("API-Buchung: prüfe zuerst den Rest …");
        fetchRestViaApi(before -> {
            if (before == null) {
                booking = false;
                log("API-Buchung abgebrochen: Rest per API nicht lesbar");
                return;
            }
            double bv;
            try {
                bv = Double.parseDouble(before);
            } catch (Exception e) {
                booking = false;
                log("API-Buchung abgebrochen: Rest unlesbar");
                return;
            }
            log(String.format(java.util.Locale.GERMANY,
                    "API-Buchung: Rest %.2f GB – wiederhole %s %s", bv, m, pathOf(u)));
            timelineAdd("API-BUCH", pathOf(u), "api", b);
            final double start = bv;
            io.execute(() -> replayBooking(m, u, b, h, start));
        });
    }

    private void replayBooking(String m, String u, String body, org.json.JSONObject h,
                               double before) {
        int status = 0;
        String resp = "";
        String location = "";
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(u).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestMethod(m);
            c.setDoOutput(true);
            String ct = null;
            java.util.Iterator<String> keys = h.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (ApiBooking.skipHeader(k)) continue;
                String v = h.optString(k, "");
                if (k.equalsIgnoreCase("Content-Type")) ct = v;
                c.setRequestProperty(k, v);
            }
            if (ct == null || ct.isEmpty()) c.setRequestProperty("Content-Type", "application/json");
            String cookie = CookieManager.getInstance().getCookie(u);
            if (cookie != null) c.setRequestProperty("Cookie", cookie);
            byte[] out = body.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(out.length);
            try (OutputStream os = c.getOutputStream()) {
                os.write(out);
            }
            status = c.getResponseCode();
            location = c.getHeaderField("Location");
            if (location == null) location = "";
            try {
                java.util.List<String> sc = c.getHeaderFields().get("Set-Cookie");
                if (sc != null) {
                    for (String one : sc) CookieManager.getInstance().setCookie(u, one);
                    CookieManager.getInstance().flush();
                }
            } catch (Exception ignored) {
            }
            InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in != null) {
                try (InputStream is = in) {
                    byte[] buf = new byte[8192];
                    StringBuilder sb = new StringBuilder();
                    int n;
                    while ((n = is.read(buf)) > 0 && sb.length() < 8192) {
                        sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                    }
                    resp = sb.toString();
                }
            }
        } catch (Exception e) {
            resp = "Fehler: " + e;
        } finally {
            if (c != null) c.disconnect();
        }
        final int code = status;
        final String r = resp;
        final String loc = location;
        handler.post(() -> onBookingReplay(code, r, loc, before));
    }

    private void onBookingReplay(int status, String resp, String location, double before) {
        if (!alive) return;
        if (status < 200 || status >= 400) {
            String shortResp = resp == null ? "" : resp.replaceAll("\\s+", " ");
            if (shortResp.length() > 160) shortResp = shortResp.substring(0, 160) + "…";
            log("API-Buchung fehlgeschlagen: HTTP " + status
                    + (shortResp.isEmpty() ? "" : " " + shortResp));
            booking = false;
            return;
        }
        log("API-Buchung beantwortet: HTTP " + status
                + (location.isEmpty() ? "" : " → " + location));
        handler.postDelayed(() -> verifyBooking(before, 1), 8000L);
    }

    private void verifyBooking(double before, int attempt) {
        if (!alive) return;
        fetchRestViaApi(after -> {
            if (!alive) return;
            double av = -1;
            if (after != null) {
                try {
                    av = Double.parseDouble(after);
                } catch (Exception ignored) {
                }
            }
            if (av >= 0 && ApiBooking.restIncreased(before, av)) {
                logPrefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply();
                saveRest(after);
                ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                        .notify(NOTIF_ID, notification("Rest: " + after.replace('.', ',') + " GB"));
                log(String.format(java.util.Locale.GERMANY,
                        "API-Buchung erfolgreich: %.2f → %.2f GB", before, av));
                timelineAdd("API-ERFOLG", "", "api", after);
                booking = false;
                scheduleTick(apiDelay(av));
                stopPortalPage();
            } else if (attempt < 3) {
                log("API-Buchung: Rest noch "
                        + (after == null ? "?" : after.replace('.', ','))
                        + " GB – warte auf Gutschrift (" + attempt + "/3)");
                handler.postDelayed(() -> verifyBooking(before, attempt + 1), 8000L);
            } else {
                log("API-Buchung: keine Erhöhung bestätigt (Rest "
                        + (after == null ? "?" : after.replace('.', ','))
                        + " GB) – bitte Log teilen");
                booking = false;
                scheduleTick(apiDelay(av >= 0 ? av : before));
            }
        });
    }

    // Nach der Prüfung die schwere Portalseite entladen, damit im Hintergrund
    // keine Skripte, Karussells oder Animationen weiterlaufen (Akku/CPU).
    private void stopPortalPage() {
        portalOpen = false;
        if (web == null) return;
        try {
            web.stopLoading();
            web.loadUrl("about:blank");
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(NOTIF_ID, notification(logPrefs.getString("last", "Startet …")));
        if (intent != null && "api_book".equals(intent.getAction())) {
            handler.removeCallbacks(tick);
            handler.post(this::apiBookNow);
        } else if (intent != null && "check_now".equals(intent.getAction())) {
            // Einmal auch über der Schwelle nach dem Gratis-Knopf schauen,
            // damit wir den Buchungs-API-Aufruf mitschneiden können.
            forceClick = true;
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
        PendingIntent now = PendingIntent.getService(this, 1,
                new Intent(this, MonitorService.class).setAction("check_now"),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder nb = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("ALDI-Nachbucher")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(true);
        if (logPrefs.getBoolean("notifAction", true)) {
            nb.addAction(new Notification.Action.Builder(null, "Jetzt prüfen", now).build());
        }
        return nb.build();
    }

    private void runCheck() {
        boolean force = forceClick;
        forceClick = false;
        if (force) log("Einmal-Klick: schaue auch über 1 GB nach dem Gratis-Knopf");
        web.evaluateJavascript(PortalScripts.CHECK.replace("__FORCE__", force ? "true" : "false"), raw -> {
            try {
                // evaluateJavascript liefert die JS-Zeichenkette JSON-kodiert
                // (mit \-Quotes) - erst entschlüsseln, sonst findet die Suche nichts.
                String result = raw;
                try {
                    Object v = new org.json.JSONTokener(raw).nextValue();
                    if (v instanceof String) result = (String) v;
                } catch (Exception ignored) {
                }
                logPrefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply();
                // Die JS-Antwort ist JSON: Felder über Namen lesen statt per Index-
                // Suche (bricht sonst, wenn "rest" der letzte Key ist oder ein Komma im Wert steht).
                org.json.JSONObject parsed = new org.json.JSONObject(result);
                if (parsed.optBoolean("otp", false)) {
                    log("ALDI fragt einen Bestätigungscode – wird aus der SMS eingetragen");
                    otpAttempts = 0;
                    otpSince = System.currentTimeMillis();
                    tryFillOtp();
                    return;
                }
                Object restObj = parsed.opt("rest");
                String rest = restObj == null || restObj == org.json.JSONObject.NULL
                        ? null : RestParser.normalizeRest(String.valueOf(restObj));
                Object clickedObj = parsed.opt("clicked");
                boolean clicked = clickedObj != null && clickedObj != org.json.JSONObject.NULL;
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
                        // Der Klick löst den Buchungsaufruf sofort aus: schnell und
                        // mehrfach einsammeln, auch wenn die Seite danach wechselt.
                        for (int k = 1; k <= 8; k++) {
                            handler.postDelayed(this::collectCaptured, k * 800L);
                        }
                        handler.postDelayed(this::checkViaApi, 20_000L);
                        handler.postDelayed(() -> {
                            if (!alive) return;
                            long now = System.currentTimeMillis();
                            if (otpSince > 0 && now - otpSince < 10 * 60 * 1000L) return;
                            stopPortalPage();
                        }, 55_000L);
                    } else {
                        if (force && value >= 1.0) {
                            log("Einmal-Klick: oben „" + parsed.optString("head", "?") + "“");
                            Object cs = parsed.opt("cands");
                            if (cs != null && cs != org.json.JSONObject.NULL) {
                                String c = String.valueOf(cs);
                                log("Einmal-Klick: Knopf-Texte " + c.substring(0, Math.min(260, c.length())));
                            }
                        }
                        if (value <= 1.0) log("Unter 1 GB – Nachbuchen-Knopf noch nicht gefunden, neuer Versuch");
                        else log(String.format(java.util.Locale.GERMANY, "Rest: %.2f GB – noch genug übrig", value));
                        // Fertig geprüft: schwere Portalseite wieder entladen.
                        stopPortalPage();
                        // Mit dem frischen Restwert weiterplanen (nahe 1 GB alle 30-60 s).
                        scheduleTick(apiDelay(value));
                    }
                } else if (!needsLogin) {
                    if (checkTries++ < 10) {
                        // Seite evtl. noch am Rendern: gleiche Seite gleich nochmal prüfen.
                        log("Noch nicht lesbar: " + shortResult(result));
                        // Einmal pro Runde zusätzlich direkt per HTTP versuchen -
                        // die unsichtbare WebView rendert schwere Seiten nicht immer.
                        if (checkTries == 1) {
                            readRestViaHttp();
                            if (logPrefs.getBoolean("apiRest", true)) readRestViaApi();
                        }
                        handler.postDelayed(this::runCheck, 8000);
                    } else {
                        log("ALDI-Portal antwortet nicht – neuer Versuch in 5 Minuten: " + shortResult(result));
                        // Nicht mehr automatisch abmelden: das hat die Anmeldung
                        // ständig zurückgesetzt. Neu anmelden geht in den Einstellungen.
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
        web.evaluateJavascript(PortalScripts.fillOtp(code), result -> {
            log("OTP eingetragen: " + result);
            // Erst verbrauchen, wenn der Code wirklich in Felder geschrieben wurde –
            // sonst gibt es keinen Retry (Felder rendern asynchron).
            if (result != null && !result.contains("\"fields\":0")) {
                getSharedPreferences(SmsNotifyListener.PREFS, MODE_PRIVATE).edit().remove("code").apply();
            } else if (otpAttempts++ < 24) {
                log("OTP: Felder noch nicht da – neuer Versuch");
                handler.postDelayed(this::tryFillOtp, 5000);
            }
        });
    }

    // Code, den der Benachrichtigungsdienst seit dem Öffnen der Code-Seite gesehen hat.
    // Entfernt wird er erst, wenn er erfolgreich eingetragen wurde (tryFillOtp).
    private String latestOtp() {
        SharedPreferences p = getSharedPreferences(SmsNotifyListener.PREFS, MODE_PRIVATE);
        String code = p.getString("code", null);
        long at = p.getLong("at", 0);
        if (code == null || at < otpSince - 5000 || System.currentTimeMillis() - at > 10 * 60 * 1000L) {
            return null;
        }
        return code;
    }

    // Zweiter Weg zum Restvolumen: die Portal-Seite direkt per HTTP mit den
    // WebView-Cookies holen und im HTML suchen - unabhängig davon, ob die
    // unsichtbare WebView die Seite wirklich rendert.
    private void readRestViaHttp() {
        io.execute(() -> {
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
                String plain = android.text.Html.fromHtml(html.toString(),
                        android.text.Html.FROM_HTML_MODE_LEGACY).toString();
                String rest = RestParser.parseRest(plain);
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
        });
    }

    // Genauer Weg: denselben Daten-Endpunkt aufrufen, den die Webapp selbst
    // nutzt (aus dem Mitschreiber), und die JSON-Antwort auswerten.
    private void readRestViaApi() {
        String cap = logPrefs.getString("captured", null);
        if (cap == null) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(cap);
            String u = o.optString("u", "");
            // Ziel-Allowlist: nur ALDI über HTTPS. Eine manipulierte Logzeile darf
            // die Portal-Cookies nicht an einen fremden Host schicken.
            String host = hostOf(u);
            boolean aldiHost = host != null && !host.isEmpty()
                    && (host.equals("alditalk-kundenportal.de") || host.endsWith(".alditalk-kundenportal.de")
                        || host.equals("alditalk.de") || host.endsWith(".alditalk.de"));
            if (!"GET".equals(o.optString("m", "GET")) || !u.startsWith("https://") || !aldiHost || !u.contains("/scs/")) return;
            io.execute(() -> {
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
                    String rest = RestParser.parseJsonRest(json);
                    if (rest != null) {
                        saveRest(rest);
                        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                                .notify(NOTIF_ID, notification("Rest: " + rest.replace('.', ',') + " GB"));
                        log("Rest per API: " + rest + " GB");
                    }
                    RestParser.OfferInfo info = RestParser.parseOffersInfo(json);
                    if (info != null) saveOfferInfo(info);
                } catch (Exception e) {
                    log("API-Abruf fehlgeschlagen: " + e);
                }
            });
        } catch (Exception ignored) {
        }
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

    // Angebot-/Vertrag-Info (Guthaben, Ablaufdatum) aus der offers-API
    // speichern - fuer die Anzeige und die Ablauf-Erinnerung.
    private void saveOfferInfo(RestParser.OfferInfo info) {
        SharedPreferences p = getSharedPreferences("log", MODE_PRIVATE);
        if (info.name() != null) p.edit().putString("offerName", info.name()).apply();
        if (info.end() != null) p.edit().putString("offerEnd", String.valueOf(info.end())).apply();
        if (info.balance() != null) p.edit().putString("offerBalance", String.valueOf(info.balance())).apply();
        checkOfferReminder(info);
    }

    // Erinnert rechtzeitig, wenn das Abo endet oder abgelaufen ist.
    // Einmalig pro Ablaufdatum: vorher (max. 7 Tage) und einmal ab Ablauf.
    private void checkOfferReminder(RestParser.OfferInfo info) {
        Long end = info.end();
        if (end == null) return;
        long now = System.currentTimeMillis();
        long days = (end - now) / 86400000L;
        if (days > 0 && days <= 7) {
            if (!String.valueOf(end).equals(logPrefs.getString("offerWarnEnd", null))) {
                logPrefs.edit().putString("offerWarnEnd", String.valueOf(end)).apply();
                notifyOffer("Abo endet am " + RestParser.formatApiDate(end)
                        + " - plane neues Guthaben ein (Kontostand: "
                        + (info.balance() == null ? "?" : info.balance().toString()) + " EUR).");
            }
        } else if (days < 0) {
            if (!logPrefs.getBoolean("offerExpired", false)) {
                logPrefs.edit().putBoolean("offerExpired", true).apply();
                notifyOffer("Abo ist abgelaufen - neues Guthaben einplanen.");
            }
        }
    }

    private void notifyOffer(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder nb = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("ALDI-Nachbucher")
                .setContentText(text)
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .setOnlyAlertOnce(true);
        nm.notify(NOTIF_ID + 100, nb.build());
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
        logPrefs.edit().putString("rest", rest).putString("restHistory", sb.toString())
                .putLong("restAt", System.currentTimeMillis()).apply();
        RestWidget.update(this);
    }

    private String historyCache;
    private long lastHistoryWrite;

    private synchronized void log(String line) {
        String entry = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.GERMANY)
                .format(new java.util.Date()) + "  " + line;
        // Kurzer Verlauf für die Details-Ansicht, neueste Zeile zuerst.
        // Der Cache hält die Historie im Speicher; wurde sie in der App geleert,
        // ist der gespeicherte Wert kürzer und wird neu übernommen.
        String stored = logPrefs.getString("history", "");
        if (historyCache == null || stored.length() < historyCache.length()) historyCache = stored;
        String[] old = historyCache.split("\n");
        StringBuilder history = new StringBuilder(entry).append('\n');
        for (int i = 0; i < Math.min(old.length, 9) && old[i].length() > 0; i++) {
            history.append(old[i]).append('\n');
        }
        historyCache = history.toString();
        SharedPreferences.Editor ed = logPrefs.edit().putString("last", entry);
        // Historie nicht bei jeder Zeile schreiben: höchstens alle 5 s (IO im Hintergrunddienst).
        long now = System.currentTimeMillis();
        if (now - lastHistoryWrite > 5000) {
            lastHistoryWrite = now;
            ed.putString("history", historyCache);
        }
        ed.apply();
    }

    @Override
    public void onDestroy() {
        alive = false;
        handler.removeCallbacksAndMessages(null);
        io.shutdownNow();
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
