package com.buddyapps.aldinachbucher;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.TrafficStats;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.Locale;

/**
 * Ruhiger Hauptbildschirm wie beim NetzMonitor: Restvolumen, Netzwerte, ein Knopf.
 * Alles Weitere (Konto, Automatik, Berechtigungen, API-Mitschnitt, Protokoll)
 * liegt im Einstellungs-Blatt hinter dem Zahnrad.
 * Die Anmeldung läuft über eigene Felder und wird unsichtbar in das ALDI-Portal
 * gespiegelt - die Website erscheint nur, wenn wirklich etwas von dir gebraucht wird.
 * Das eigentliche Nachbuchen macht MonitorService.
 */
public class MainActivity extends Activity {

    // Offizielle ALDI-TALK-Farben von alditalk.de: Blau #202B78, Orange #EF7C1C, Rot #DB0812.
    private static final int BG = 0xFFF4F4F4;
    private static final int CARD = 0xFFFFFFFF;
    private static final int INK = 0xFF202B78;
    private static final int BLUE = 0xFF202B78;
    private static final int ORANGE = 0xFFEF7C1C;
    // Dunkleres Orange nur für Text auf hellem Grund: das Marken-Orange erreicht dort keine 4.5:1.
    private static final int ORANGE_INK = 0xFFB45309;
    // Helleres Orange auf der blauen Karte: 6.95:1 auf #202B78.
    private static final int ORANGE_ON_BLUE = 0xFFFFB067;
    private static final int MUTED = 0xFF525252;
    private static final int LINE = 0xFFE1E6F9;
    private static final int CHIP_OFF = 0xFFE5E7EB;
    private static final int GREEN = 0xFF166534;

    private WebView web;
    private LinearLayout overlay;
    private TextView restValue;
    private TextView statusValue;
    private TextView captureValue;
    private RestChart chart;
    private TextView checkValue;
    private TextView logValue;
    private TextView autoChip;
    private TextView downValue;
    private TextView upValue;
    private TextView pingValue;
    private TextView trafficValue;
    private Button notificationAccessBtn;
    private Button apiBookButton;
    private SharedPreferences prefs;

    private String statusText = "Unter 1 GB wird das kostenlose +1 GB automatisch gebucht.";

    private volatile boolean running = true;
    // Nach onDestroy darf kein nachgelagerter JS-Callback mehr UI/WebView anfassen.
    private volatile boolean destroyed;
    private android.window.OnBackInvokedCallback backCallback;
    // Frueher lief hier im Hintergrund ein Speedtest alle 2 Minuten - der hat
    // Daten verbraucht und das Netz beim Surfen ausgebremst. Jetzt wird nur
    // der Verbrauch gelesen; die Geschwindigkeit misst du auf Knopfdruck.
    private volatile boolean visible;
    private volatile boolean measuring;
    private Thread worker;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());

    // Nur im Speicher - wird nie gespeichert und nie geloggt.
    private String loginNum;
    private String loginPw;
    private int loginSteps;

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private GradientDrawable rounded(int color, float radiusDp, boolean stroke) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        if (stroke) d.setStroke(dp(1), LINE);
        return d;
    }

    private LinearLayout.LayoutParams matchWrap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = top;
        return p;
    }

    // Systemleisten selbst einrechnen: die App zeichnet ab Android 15 randlos
    // und bleibt immer hell, also dunkle Symbole und Innenabstand oben/unten.
    private static void applySystemBarInsets(View v) {
        v.setOnApplyWindowInsetsListener((view, insets) -> {
            int top, bottom;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars =
                        insets.getInsets(android.view.WindowInsets.Type.systemBars());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(0, top, 0, bottom);
            return insets;
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("log", MODE_PRIVATE);

        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);

        ScrollView scroller = new ScrollView(this);
        scroller.setBackgroundColor(BG);
        scroller.setFillViewport(true);
        applySystemBarInsets(scroller);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(24), dp(20), dp(28));

        // Kopfzeile: Titel, AUTO-Chip, Zahnrad - wie beim NetzMonitor.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("ALDI-Nachbucher");
        title.setTextSize(24);
        title.setTextColor(INK);
        title.setLetterSpacing(-0.01f);
        title.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        autoChip = new TextView(this);
        autoChip.setTextSize(12);
        autoChip.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        autoChip.setGravity(Gravity.CENTER);
        autoChip.setPadding(dp(12), dp(6), dp(12), dp(6));
        autoChip.setMinHeight(dp(32));
        header.addView(autoChip);
        // Zahnrad: Einstellungen.
        TextView gear = new TextView(this);
        gear.setText("⚙");
        gear.setTextSize(22);
        gear.setTextColor(INK);
        gear.setGravity(Gravity.CENTER);
        gear.setMinWidth(dp(48));
        gear.setMinHeight(dp(48));
        gear.setContentDescription("Einstellungen");
        gear.setOnClickListener(v -> showSettings());
        LinearLayout.LayoutParams gearParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gearParams.setMarginStart(dp(4));
        header.addView(gear, gearParams);
        root.addView(header, matchWrap(0));

        // Blaue Karte: Restvolumen, kurzer Satz, Verlauf, letzte Prüfung.
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(20), dp(18), dp(20), dp(18));
        hero.setBackground(rounded(BLUE, 22, false));
        TextView heroLabel = label("RESTVOLUMEN", ORANGE_ON_BLUE);
        hero.addView(heroLabel);
        restValue = new TextView(this);
        restValue.setTextSize(52);
        restValue.setTextColor(Color.WHITE);
        restValue.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        restValue.setIncludeFontPadding(false);
        LinearLayout.LayoutParams restParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        restParams.topMargin = dp(6);
        hero.addView(restValue, restParams);
        TextView hint = new TextView(this);
        hint.setText("Unter 1 GB gratis +1 GB nachbuchen.");
        hint.setTextSize(13);
        hint.setTextColor(0xCCFFFFFF);
        hint.setLineSpacing(0, 1.25f);
        hint.setPadding(0, dp(6), 0, 0);
        hero.addView(hint);
        chart = new RestChart(this);
        LinearLayout.LayoutParams chartParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(96));
        chartParams.topMargin = dp(12);
        hero.addView(chart, chartParams);
        checkValue = new TextView(this);
        checkValue.setTextSize(12);
        checkValue.setTextColor(0xCCFFFFFF);
        checkValue.setPadding(0, dp(8), 0, 0);
        hero.addView(checkValue);
        root.addView(hero, matchWrap(dp(16)));

        // Netzkarte: Down / Up / Ping + Verbrauch
        LinearLayout netCard = new LinearLayout(this);
        netCard.setOrientation(LinearLayout.VERTICAL);
        netCard.setPadding(dp(20), dp(14), dp(20), dp(16));
        netCard.setBackground(rounded(CARD, 22, true));
        LinearLayout netHead = new LinearLayout(this);
        netHead.setOrientation(LinearLayout.HORIZONTAL);
        netHead.setGravity(Gravity.CENTER_VERTICAL);
        netHead.addView(label("NETZ", MUTED), new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button measure = new Button(this);
        measure.setText("Messen");
        measure.setTextSize(14);
        measure.setTextColor(BLUE);
        measure.setAllCaps(false);
        measure.setStateListAnimator(null);
        measure.setMinHeight(dp(48));
        measure.setMinimumHeight(dp(48));
        measure.setPadding(dp(16), 0, dp(16), 0);
        measure.setGravity(Gravity.CENTER);
        measure.setBackground(new RippleDrawable(ColorStateList.valueOf(0x223B3663),
                rounded(0xFFE8ECFF, 100, false), null));
        measure.setOnClickListener(v -> measureNow());
        netHead.addView(measure);
        netCard.addView(netHead);
        LinearLayout valuesRow = new LinearLayout(this);
        valuesRow.setOrientation(LinearLayout.HORIZONTAL);
        valuesRow.setPadding(0, dp(8), 0, 0);
        downValue = column(valuesRow, "Mbps ↓");
        upValue = column(valuesRow, "Mbps ↑");
        pingValue = column(valuesRow, "Ping");
        downValue.setText("–");
        upValue.setText("–");
        pingValue.setText("–");
        netCard.addView(valuesRow);
        trafficValue = new TextView(this);
        trafficValue.setTextSize(12);
        trafficValue.setTextColor(MUTED);
        trafficValue.setPadding(0, dp(10), 0, 0);
        netCard.addView(trafficValue);
        root.addView(netCard, matchWrap(dp(16)));

        // Genau eine Hauptaktion.
        Button check = new Button(this);
        check.setText("Jetzt nachbuchen");
        check.setTextSize(18);
        // Blau statt Weiß: Weiß auf Orange erreicht nur 2.8:1.
        check.setTextColor(BLUE);
        check.setAllCaps(false);
        check.setStateListAnimator(null);
        check.setMinHeight(dp(56));
        check.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                rounded(ORANGE, 16, false), null));
        pressFeedback(check);
        check.setOnClickListener(v -> startForegroundService(
                new Intent(this, MonitorService.class).setAction("check_now")));
        root.addView(check, matchWrap(dp(20)));

        // Zweiter Weg: den beobachteten Gratis-Buchungsaufruf per API wiederholen.
        // Gesperrt, solange kein sauberer Aufruf mitgeschnitten wurde.
        apiBookButton = new Button(this);
        apiBookButton.setText("Per API nachbuchen");
        apiBookButton.setTextSize(15);
        apiBookButton.setTextColor(MUTED);
        apiBookButton.setAllCaps(false);
        apiBookButton.setStateListAnimator(null);
        apiBookButton.setMinHeight(dp(48));
        apiBookButton.setEnabled(false);
        apiBookButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x223B3663),
                rounded(0xFFE8ECFF, 16, false), null));
        pressFeedback(apiBookButton);
        apiBookButton.setOnClickListener(v -> askApiBook());
        root.addView(apiBookButton, matchWrap(dp(10)));

        scroller.addView(root);

        // Website als Vollbild-Overlay: nur wenn sie wirklich gebraucht wird.
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        // Die WebView hält die Portal-Sitzung und sieht Passwörter: keine lokalen
        // Dateien, kein Content-Zugriff, kein gemischtes http.
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        CookieManager.getInstance().setAcceptCookie(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                setStatus("Einen Moment …");
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                boolean login = url.contains("signin") || url.contains("login");
                if (login && loginPw != null) {
                    driveLogin();
                } else if (login) {
                    showLogin(true);
                    setStatus("Bitte einmal anmelden – danach läuft alles allein.");
                } else {
                    showLogin(false);
                    loggedIn();
                }
            }
        });

        overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setBackgroundColor(BG);
        overlay.setVisibility(View.GONE);
        applySystemBarInsets(overlay);
        LinearLayout overlayBar = new LinearLayout(this);
        overlayBar.setOrientation(LinearLayout.HORIZONTAL);
        overlayBar.setGravity(Gravity.CENTER_VERTICAL);
        overlayBar.setBackgroundColor(BLUE);
        overlayBar.setPadding(dp(16), dp(8), dp(16), dp(8));
        TextView overlayTitle = new TextView(this);
        overlayTitle.setText("ALDI-Portal");
        overlayTitle.setTextSize(15);
        overlayTitle.setTextColor(Color.WHITE);
        overlayBar.addView(overlayTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button close = new Button(this);
        close.setText("Schließen");
        close.setTextSize(13);
        close.setTextColor(Color.WHITE);
        close.setAllCaps(false);
        close.setStateListAnimator(null);
        close.setMinHeight(dp(48));
        close.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                rounded(0x33FFFFFF, 12, false), null));
        close.setOnClickListener(v -> showLogin(false));
        overlayBar.addView(close);
        overlay.addView(overlayBar, matchWrap(0));
        overlay.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        android.widget.FrameLayout container = new android.widget.FrameLayout(this);
        container.addView(scroller, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        container.addView(overlay, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(container);

        // Predictive Back (Android 13+): die Zurück-Geste läuft am deprecated
        // onBackPressed vorbei, darum hier explizit registrieren.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            backCallback = this::handleBack;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        }

        updateChip();

        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }

        if (prefs.getBoolean("auto", true)) {
            startForegroundService(new Intent(this, MonitorService.class));
        }

        worker = new Thread(this::loop);
        worker.start();
    }

    // Startet die unsichtbare Anmeldung: Nummer/Passwort kommen aus den Feldern
    // im Einstellungs-Blatt, das vorher geschlossen wurde.
    private void beginLogin(String num, String pw) {
        loginNum = num;
        loginPw = pw;
        loginSteps = 0;
        setStatus("Schritt 1 von 3 · Anmeldung läuft …");
        web.loadUrl(MonitorService.PORTAL);
    }

    // Füllt Nummer/Passwort unsichtbar in die ALDI-Anmeldeseite und klickt weiter.
    // Die Seite rendert ihr Formular asynchron, daher mit Verzögerung und Wiederholung.
    private void driveLogin() {
        if (loginPw == null) return;
        if (loginSteps++ > 20) {
            loginPw = null;
            showLogin(true);
            setStatus("Anmeldung stockt – bitte im Fenster selbst anmelden.");
            return;
        }
        ui.postDelayed(() -> {
            if (loginPw == null || destroyed || web == null) return;
            web.evaluateJavascript(PortalScripts.fillLogin(loginNum, loginPw), result -> {
                if (destroyed) return;
                prefs.edit().putString("last", "Login-Schritt: " + result).apply();
                if (result.contains("otp")) {
                    askOtp();
                    return;
                }
                boolean idle = result.contains("\"filled\":0") && result.contains("\"clicked\":null");
                if (idle && loginSteps < 20) {
                    // Formular noch nicht da: gleiche Seite erneut versuchen.
                    driveLogin();
                } else {
                    setStatus("Schritt 2 von 3 · Fast fertig …");
                }
            });
        }, 2500);
    }

    private void askOtp() {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setHint("6-stelliger Code");
        new AlertDialog.Builder(this)
                .setTitle("Bestätigungscode")
                .setMessage("ALDI hat dir eine SMS mit einem Code geschickt. Bitte eingeben:")
                .setView(input)
                .setPositiveButton("Bestätigen", (d, w) -> {
                    String code = input.getText().toString().trim();
                    if (!code.isEmpty()) {
                        web.evaluateJavascript(PortalScripts.fillOtp(code),
                                r -> setStatus("Code eingetragen – einen Moment …"));
                    }
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void loggedIn() {
        loginPw = null;
        prefs.edit().putBoolean("loggedIn", true).apply();
        updateChip();
        setStatus("Angemeldet – unter 1 GB wird das kostenlose +1 GB gebucht.");
        View focus = getCurrentFocus();
        if (focus != null) {
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    private void setStatus(String s) {
        statusText = s;
        if (statusValue != null) statusValue.setText(s);
    }

    private TextView label(String s, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(color);
        t.setLetterSpacing(0.05f);
        t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        return t;
    }

    private TextView column(LinearLayout parent, String caption) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView value = new TextView(this);
        value.setText("…");
        value.setTextSize(22);
        value.setTextColor(BLUE);
        value.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        col.addView(value);
        TextView cap = new TextView(this);
        cap.setText(caption);
        cap.setTextSize(11);
        cap.setTextColor(MUTED);
        col.addView(cap);
        parent.addView(col, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return value;
    }

    private void loop() {
        while (running) {
            if (!visible) {
                try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
                continue;
            }
            // Kein Netzverkehr mehr im Hintergrund: nur TrafficStats lesen und
            // die Anzeige aktualisieren. Geschwindigkeit misst nur "Messen".
            long rx = TrafficStats.getMobileRxBytes();
            long tx = TrafficStats.getMobileTxBytes();
            final double gb = ((rx < 0 ? 0 : rx) + (tx < 0 ? 0 : tx)) / 1073741824.0;
            runOnUiThread(() -> {
                trafficValue.setText(String.format(Locale.GERMANY, "%.2f GB seit Neustart", gb));
                // Restvolumen und Verlauf live nachziehen, während die App offen ist.
                showRest(prefs.getString("rest", null));
                chart.setHistory(prefs.getString("restHistory", ""));
                showLastCheck();
                showCaptures();
            });
            try { Thread.sleep(5000); } catch (InterruptedException e) { return; }
        }
    }

    // Jeder Speedtest laedt 1 MB + 256 KB hoch. Deshalb nur auf ausdruecklichen
    // Knopfdruck, nie automatisch neben dem Surfen.
    private void measureNow() {
        if (measuring) return;
        measuring = true;
        downValue.setText("…");
        upValue.setText("…");
        pingValue.setText("…");
        new Thread(() -> {
            long ping = measurePing();
            double down = measureSpeed();
            double up = measureUpload();
            measuring = false;
            runOnUiThread(() -> {
                if (destroyed) return;
                downValue.setText(down < 0 ? "–" : String.format(Locale.GERMANY, "%.2f", down));
                upValue.setText(up < 0 ? "–" : String.format(Locale.GERMANY, "%.2f", up));
                pingValue.setText(ping < 0 ? "–" : ping + " ms");
            });
        }, "netzmessung").start();
    }

    private long measurePing() {
        try (Socket s = new Socket()) {
            long t0 = System.nanoTime();
            s.connect(new InetSocketAddress("1.1.1.1", 443), 5000);
            return (System.nanoTime() - t0) / 1000000L;
        } catch (Exception e) {
            return -1;
        }
    }

    private double measureSpeed() {
        HttpURLConnection c = null;
        try {
            URL url = new URL("https://speed.cloudflare.com/__down?bytes=1000000");
            c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(15000);
            long t0 = System.nanoTime();
            long bytes = 0;
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bytes += n;
            }
            double sec = (System.nanoTime() - t0) / 1e9;
            if (sec <= 0 || bytes <= 0) return -1;
            return bytes * 8.0 / sec / 1e6;
        } catch (Exception e) {
            return -1;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private double measureUpload() {
        HttpURLConnection c = null;
        try {
            URL url = new URL("https://speed.cloudflare.com/__up");
            c = (HttpURLConnection) url.openConnection();
            c.setConnectTimeout(5000);
            c.setReadTimeout(15000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(262144);
            byte[] buf = new byte[16384];
            long t0 = System.nanoTime();
            try (java.io.OutputStream out = c.getOutputStream()) {
                for (int sent = 0; sent < 262144; sent += buf.length) out.write(buf);
            }
            double sec = (System.nanoTime() - t0) / 1e9;
            if (sec <= 0) return -1;
            return 262144 * 8.0 / sec / 1e6;
        } catch (Exception e) {
            return -1;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private void pressFeedback(Button b) {
        b.setOnTouchListener((v, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().scaleX(0.97f).scaleY(0.97f).setDuration(110).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().scaleX(1f).scaleY(1f).setDuration(160).start();
                    break;
            }
            return false;
        });
    }

    private void updateChip() {
        boolean logged = prefs.getBoolean("loggedIn", false);
        if (!logged) {
            autoChip.setText("ANMELDEN");
            autoChip.setTextColor(BLUE);
            autoChip.setBackground(rounded(ORANGE, 100, false));
            return;
        }
        boolean on = prefs.getBoolean("auto", true);
        autoChip.setText(on ? "AUTO · AN" : "AUTO · AUS");
        autoChip.setTextColor(on ? BLUE : MUTED);
        autoChip.setBackground(rounded(on ? ORANGE : CHIP_OFF, 100, false));
    }

    private void showLogin(boolean show) {
        if (show && overlay.getVisibility() != View.VISIBLE) {
            overlay.setAlpha(0f);
            overlay.setVisibility(View.VISIBLE);
            overlay.animate().alpha(1f).setDuration(200).start();
        } else if (!show && overlay.getVisibility() == View.VISIBLE) {
            overlay.animate().alpha(0f).setDuration(150)
                    .withEndAction(() -> overlay.setVisibility(View.GONE)).start();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        updateChip();
        refreshNotificationAccess();
        if (prefs.getBoolean("askedAccess", false) && !SmsNotifyListener.enabled(this)) {
            prefs.edit().putBoolean("askedAccess", false).apply();
            Toast.makeText(this, "Noch nicht erlaubt – „Android blockt? Anleitung“ hilft.",
                    Toast.LENGTH_LONG).show();
        }
        String rest = prefs.getString("rest", null);
        boolean loggedIn = prefs.getBoolean("loggedIn", false);
        if (rest != null) showRest(rest);
        else if (loggedIn) showRest(null);
        else restValue.setText("–");
        chart.setHistory(prefs.getString("restHistory", ""));
        showLastCheck();
        showCaptures();
        if (logValue != null) {
            String log = prefs.getString("history", prefs.getString("last", ""));
            logValue.setText(log.isEmpty() ? "Noch keine Einträge." : log);
        }
    }

    // Zeigt den leichten API-Abruf und ob ein Gratis-Buchungsaufruf mitgeschnitten
    // wurde - nur im Einstellungs-Blatt. Der Knopf auf dem Hauptbildschirm wird
    // dabei immer mitgezogen.
    private void showCaptures() {
        String api = "";
        try {
            String cap = prefs.getString("capturedRest", prefs.getString("captured", null));
            org.json.JSONObject o = cap == null ? null : new org.json.JSONObject(cap);
            if (o != null && "GET".equals(o.optString("m", "GET"))) {
                api = "API: " + o.optString("m") + " " + o.optString("u");
            }
        } catch (Exception ignored) {
        }
        String book;
        boolean ready = false;
        try {
            String cb = prefs.getString("capturedBook", null);
            org.json.JSONObject bk = cb == null ? null : new org.json.JSONObject(cb);
            if (bk == null) {
                book = "Buchung: noch nicht erfasst – „Jetzt nachbuchen“ drückt +1 GB";
            } else {
                String m = bk.optString("m", "");
                String u = bk.optString("u", "");
                String reason = ApiBooking.replayBlockReason(m, u, bk.optString("b", ""));
                int s = bk.optInt("s", 0);
                if (reason == null && ApiBooking.responseAcceptable(s)) ready = true;
                book = "Buchung: " + m + " " + shortEndpoint(u)
                        + (reason != null ? " · gesperrt: " + reason
                        : !ApiBooking.responseAcceptable(s) ? " · HTTP " + s
                        : (s > 0 ? " · HTTP " + s : " · Antwort noch offen"));
            }
        } catch (Exception e) {
            book = "Buchung: Status unlesbar";
        }
        if (captureValue != null) {
            captureValue.setText(api.isEmpty() ? book : api + "\n" + book);
        }
        if (apiBookButton != null) {
            apiBookButton.setEnabled(ready);
            apiBookButton.setTextColor(ready ? BLUE : MUTED);
        }
    }

    private static String shortEndpoint(String u) {
        try {
            java.net.URI x = java.net.URI.create(u);
            String p = x.getPath();
            String s = x.getHost() + (p == null ? "" : p);
            return s.length() > 48 ? s.substring(0, 48) + "…" : s;
        } catch (Exception e) {
            return u.length() > 48 ? u.substring(0, 48) + "…" : u;
        }
    }

    private void askApiBook() {
        String cb = prefs.getString("capturedBook", null);
        org.json.JSONObject bk = null;
        try {
            bk = cb == null ? null : new org.json.JSONObject(cb);
        } catch (Exception ignored) {
        }
        if (bk == null) {
            Toast.makeText(this, "Noch kein Gratis-Buchungsaufruf erfasst – einmal „Jetzt nachbuchen“.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        String m = bk.optString("m", "");
        String u = bk.optString("u", "");
        String body = bk.optString("b", "");
        String reason = ApiBooking.replayBlockReason(m, u, body);
        if (reason != null) {
            Toast.makeText(this, "API-Buchung gesperrt: " + reason, Toast.LENGTH_LONG).show();
            return;
        }
        int s = bk.optInt("s", 0);
        if (!ApiBooking.responseAcceptable(s)) {
            Toast.makeText(this, "Beobachtete Antwort war HTTP " + s + " – nicht wiederholen.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        String rest = prefs.getString("rest", null);
        String info = "Beobachteter Aufruf: " + m + " " + shortEndpoint(u)
                + (s > 0 ? "\nAntwort damals: HTTP " + s : "\nAntwort damals: nicht mitgeschnitten")
                + "\nRest jetzt: " + (rest == null ? "?" : rest.replace('.', ',')) + " GB"
                + "\n\nEs wird genau dieser eine Aufruf wiederholt (kostenloses +1 GB). "
                + "Danach prüft die App den Rest neu – keine automatische Wiederholung.";
        new android.app.AlertDialog.Builder(this)
                .setTitle("Per API nachbuchen?")
                .setMessage(info)
                .setPositiveButton("Einmal senden", (d, w) -> {
                    startForegroundService(
                            new Intent(this, MonitorService.class).setAction("api_book"));
                    Toast.makeText(this, "API-Buchung läuft …", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Abbrechen", null)
                .show();
    }

    private void copyApiLog() {
        try {
            java.io.File f = new java.io.File(getExternalFilesDir(null), "api-log.json");
            if (!f.exists() || f.length() == 0) {
                Toast.makeText(this, "Noch kein Log gesammelt", Toast.LENGTH_SHORT).show();
                return;
            }
            String txt = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8");
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("ALDI API-Log", txt));
            Toast.makeText(this, "API-Log kopiert (" + txt.length() + " Zeichen)",
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Kopieren fehlgeschlagen: " + e, Toast.LENGTH_LONG).show();
        }
    }

    // Kopiert das API-Log in Downloads und öffnet das Teilen-Menü.
    // Ab Android 10 ohne Berechtigung über MediaStore; davor als Text teilen.
    private void shareApiLog() {
        try {
            java.io.File f = new java.io.File(getExternalFilesDir(null), "api-log.json");
            if (!f.exists() || f.length() == 0) {
                Toast.makeText(this, "Noch kein Log gesammelt", Toast.LENGTH_SHORT).show();
                return;
            }
            Intent send;
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                android.content.ContentValues cv = new android.content.ContentValues();
                cv.put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME,
                        "aldi-api-log-" + System.currentTimeMillis() + ".json");
                cv.put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json");
                android.net.Uri target = getContentResolver().insert(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (target == null) throw new IllegalStateException("kein Ziel");
                try (java.io.InputStream in = new java.io.FileInputStream(f);
                     java.io.OutputStream out = getContentResolver().openOutputStream(target)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                send = new Intent(Intent.ACTION_SEND).setType("application/json")
                        .putExtra(Intent.EXTRA_STREAM, target)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } else {
                byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
                send = new Intent(Intent.ACTION_SEND).setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, new String(b, "UTF-8"));
            }
            startActivity(Intent.createChooser(send, "API-Log teilen"));
        } catch (Exception e) {
            Toast.makeText(this, "Teilen fehlgeschlagen: " + e, Toast.LENGTH_LONG).show();
        }
    }

    // Löscht das mitgeschriebene API-Log und den letzten Kandidaten-Call.
    private void deleteApiLog() {
        try {
            java.io.File f = new java.io.File(getExternalFilesDir(null), "api-log.json");
            boolean deleted = !f.exists() || f.delete();
            prefs.edit().remove("captured").apply();
            Toast.makeText(this, deleted ? "API-Log gelöscht" : "Löschen fehlgeschlagen",
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "Löschen fehlgeschlagen: " + e, Toast.LENGTH_LONG).show();
        }
    }

    // Einstellungen: alles, was der Hauptbildschirm nicht braucht, in einem
    // scrollbaren Blatt von unten - Konto, Automatik, Berechtigungen,
    // API-Mitschnitt und Protokoll. Jeder Schalter wirkt sofort.
    private void showSettings() {
        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(16), dp(20), dp(20));
        sheet.setBackground(rounded(CARD, 24, false));

        TextView title = new TextView(this);
        title.setText("Einstellungen");
        title.setTextSize(20);
        title.setTextColor(INK);
        title.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        sheet.addView(title);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(4), 0, dp(8));

        // Allgemein
        addSection(box, "Allgemein");
        addSetting(box, "auto", "Automatisch prüfen & nachbuchen", true);
        addSetting(box, "fastCheck", "Schneller prüfen (alle 5 Min statt 15)", false);

        // Konto
        addSection(box, "Konto");
        boolean logged = prefs.getBoolean("loggedIn", false);
        if (logged) {
            TextView li = new TextView(this);
            li.setText("✓ Angemeldet");
            li.setTextSize(15);
            li.setTextColor(GREEN);
            li.setTypeface(Typeface.DEFAULT_BOLD);
            li.setPadding(0, dp(6), 0, dp(4));
            box.addView(li);
        } else {
            // Anmeldung: eigene Felder, unsichtbar ins Portal gespiegelt.
            LinearLayout loginCard = new LinearLayout(this);
            loginCard.setOrientation(LinearLayout.VERTICAL);
            loginCard.setPadding(dp(16), dp(14), dp(16), dp(14));
            loginCard.setBackground(rounded(0xFFF7F8FC, 16, true));
            EditText numField = new EditText(this);
            numField.setHint("Rufnummer");
            numField.setInputType(InputType.TYPE_CLASS_PHONE);
            numField.setTextSize(16);
            numField.setTextColor(INK);
            numField.setHintTextColor(MUTED);
            loginCard.addView(numField);
            // Erklärung direkt über dem Passwortfeld, nicht erst unter dem Button.
            TextView privacy = new TextView(this);
            privacy.setText("Deine Daten bleiben in der App – das Passwort wird nie gespeichert.");
            privacy.setTextSize(11);
            privacy.setTextColor(MUTED);
            privacy.setLineSpacing(0, 1.3f);
            privacy.setPadding(0, dp(8), 0, dp(4));
            loginCard.addView(privacy);
            EditText pwField = new EditText(this);
            pwField.setHint("Passwort");
            pwField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            pwField.setTextSize(16);
            pwField.setTextColor(INK);
            pwField.setHintTextColor(MUTED);
            loginCard.addView(pwField);
            Button doLogin = new Button(this);
            doLogin.setText("Anmelden");
            doLogin.setTextSize(16);
            doLogin.setTextColor(Color.WHITE);
            doLogin.setAllCaps(false);
            doLogin.setStateListAnimator(null);
            doLogin.setMinHeight(dp(48));
            doLogin.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                    rounded(BLUE, 14, false), null));
            pressFeedback(doLogin);
            doLogin.setOnClickListener(v -> {
                String num = numField.getText().toString().trim();
                String pw = pwField.getText().toString();
                if (num.isEmpty() || pw.isEmpty()) {
                    Toast.makeText(this, "Rufnummer und Passwort eingeben", Toast.LENGTH_SHORT).show();
                    return;
                }
                // Das Passwort lebt nur in loginPw (Speicher) - das Feld wird sofort geleert.
                pwField.setText("");
                ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                        .hideSoftInputFromWindow(pwField.getWindowToken(), 0);
                d.dismiss();
                beginLogin(num, pw);
            });
            loginCard.addView(doLogin, matchWrap(dp(10)));
            box.addView(loginCard, matchWrap(dp(6)));
        }
        statusValue = new TextView(this);
        statusValue.setText(statusText);
        statusValue.setTextSize(12);
        statusValue.setTextColor(MUTED);
        statusValue.setLineSpacing(0, 1.3f);
        statusValue.setPadding(0, dp(8), 0, dp(4));
        box.addView(statusValue);
        if (logged) {
            addSettingButton(box, "Neu anmelden", () -> {
                prefs.edit().putBoolean("loggedIn", false).apply();
                d.dismiss();
                showSettings();
            });
        }

        // Berechtigungen
        addSection(box, "Berechtigungen");
        addSettingButton(box, "Dauerbetrieb erlauben (Akku-Optimierung aus)", () -> {
            android.os.PowerManager pm =
                    (android.os.PowerManager) getSystemService(POWER_SERVICE);
            if (pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Toast.makeText(this, "Ist schon ausgeschaltet", Toast.LENGTH_SHORT).show();
            } else {
                startActivity(new Intent(
                        android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:" + getPackageName())));
            }
        });
        notificationAccessBtn = settingButton("Benachrichtigungszugriff erlauben (für den SMS-Code)", () -> {
            if (SmsNotifyListener.enabled(this)) {
                Toast.makeText(this, "Ist schon erlaubt", Toast.LENGTH_SHORT).show();
            } else {
                prefs.edit().putBoolean("askedAccess", true).apply();
                openNotificationSettings();
            }
        });
        box.addView(notificationAccessBtn, matchWrap(dp(8)));
        refreshNotificationAccess();
        addSettingButton(box, "Android blockt? Anleitung & Direktsprung", this::showHelpDialog);

        // API-Mitschnitt
        addSection(box, "API-Mitschnitt");
        captureValue = new TextView(this);
        captureValue.setTextSize(12);
        captureValue.setTextColor(BLUE);
        captureValue.setTypeface(Typeface.MONOSPACE);
        captureValue.setLineSpacing(0, 1.35f);
        captureValue.setPadding(dp(12), dp(12), dp(12), dp(12));
        captureValue.setBackground(rounded(0xFFF4F6FC, 12, false));
        box.addView(captureValue, matchWrap(dp(6)));
        showCaptures();
        TextView apiHint = new TextView(this);
        apiHint.setText("Nach einem Gratis-Klick merkt sich die App den Buchungsaufruf. "
                + "„Per API nachbuchen“ wiederholt genau diesen einen Aufruf – ohne Automatik.");
        apiHint.setTextSize(12);
        apiHint.setTextColor(MUTED);
        apiHint.setLineSpacing(0, 1.3f);
        apiHint.setPadding(0, dp(8), 0, 0);
        box.addView(apiHint);
        addSettingButton(box, "API-Log in Zwischenablage", this::copyApiLog);
        addSettingButton(box, "API-Log teilen", this::shareApiLog);
        addSettingButton(box, "API-Log löschen", this::deleteApiLog);

        // Protokoll
        addSection(box, "Protokoll");
        logValue = new TextView(this);
        logValue.setTextSize(11);
        logValue.setTextColor(MUTED);
        logValue.setTypeface(Typeface.MONOSPACE);
        logValue.setLineSpacing(0, 1.35f);
        logValue.setPadding(dp(12), dp(10), dp(12), dp(10));
        logValue.setBackground(rounded(0xFFF4F4F4, 12, false));
        String log = prefs.getString("history", prefs.getString("last", ""));
        logValue.setText(log.isEmpty() ? "Noch keine Einträge." : log);
        box.addView(logValue, matchWrap(dp(6)));
        addSettingButton(box, "Log leeren", () -> {
            prefs.edit().putString("history", "").putString("last", "").apply();
            if (logValue != null) logValue.setText("Noch keine Einträge.");
        });
        addSettingButton(box, "Portal manuell öffnen", () -> {
            d.dismiss();
            if (web.getUrl() == null) web.loadUrl(MonitorService.PORTAL);
            showLogin(true);
        });

        // Erweitert
        addSection(box, "Erweitert");
        addSetting(box, "apiRest", "Volumen zusätzlich direkt aus der API lesen", true);
        addSetting(box, "recorder", "API-Mitschreiber aktiv (für die Auswertung)", true);
        addSetting(box, "notifAction", "Knopf „Jetzt prüfen\" in der Benachrichtigung", true);

        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        sc.addView(box);
        LinearLayout.LayoutParams scParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scParams.topMargin = dp(8);
        sheet.addView(sc, scParams);

        Button done = new Button(this);
        done.setText("Fertig");
        done.setTextSize(16);
        done.setTextColor(Color.WHITE);
        done.setAllCaps(false);
        done.setStateListAnimator(null);
        done.setMinHeight(dp(48));
        done.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                rounded(BLUE, 16, false), null));
        pressFeedback(done);
        done.setOnClickListener(v -> d.dismiss());
        sheet.addView(done, matchWrap(dp(12)));

        d.setContentView(sheet, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            // Feste Höhe: mit WRAP_CONTENT kollabiert der ScrollView und die
            // Schalter wären unsichtbar.
            int h = (int) (getResources().getDisplayMetrics().heightPixels * 0.86f);
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, h);
            w.setGravity(Gravity.BOTTOM);
            w.setDimAmount(0.45f);
        }
        d.setOnDismissListener(x -> {
            // Keine Verweise auf das geschlossene Blatt behalten.
            statusValue = null;
            captureValue = null;
            logValue = null;
            notificationAccessBtn = null;
        });
        d.show();
    }

    private void addSection(LinearLayout box, String title) {
        TextView t = label(title.toUpperCase(), ORANGE_INK);
        t.setPadding(0, dp(16), 0, dp(4));
        box.addView(t);
    }

    private Button settingButton(String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(15);
        b.setTextColor(BLUE);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(48));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x223B3663),
                rounded(0xFFF7F8FC, 16, true), null));
        pressFeedback(b);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void addSettingButton(LinearLayout box, String text, Runnable action) {
        box.addView(settingButton(text, action), matchWrap(dp(8)));
    }

    // Zeile mit Schalter statt Kasten - ruhiger und größer zu treffen.
    private void addSetting(LinearLayout box, String key, String label, boolean def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(48));
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(15);
        t.setTextColor(INK);
        row.addView(t, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        android.widget.Switch sw = new android.widget.Switch(this);
        boolean on = prefs.getBoolean(key, def);
        sw.setChecked(on);
        tintSwitch(sw, on);
        sw.setOnCheckedChangeListener((b, c) -> {
            prefs.edit().putBoolean(key, c).apply();
            tintSwitch(sw, c);
            if ("auto".equals(key)) {
                updateChip();
                Intent svc = new Intent(this, MonitorService.class);
                if (c) startForegroundService(svc);
                else stopService(svc);
            }
        });
        row.addView(sw);
        box.addView(row);
    }

    private void tintSwitch(android.widget.Switch sw, boolean on) {
        sw.setThumbTintList(ColorStateList.valueOf(on ? ORANGE : 0xFFBDBDBD));
        sw.setTrackTintList(ColorStateList.valueOf(on ? 0x66EF7C1C : 0x30808080));
    }

    // Kurzes Aufploppen, wenn sich ein Wert ändert: von 1.06 auf 1, 180 ms ease-out.
    // Bei deaktivierten Animationen (System-Einstellung) passiert nichts.
    private void pop(android.view.View v) {
        if (v == null) return;
        float scale = android.provider.Settings.Global.getFloat(getContentResolver(),
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
        if (scale == 0f) return;
        v.animate().cancel();
        v.setScaleX(1.06f);
        v.setScaleY(1.06f);
        v.setAlpha(0.7f);
        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                .start();
    }

    // Zeigt einen neuen Restwert - nur bei echter Änderung kurz aufploppen.
    private void showRest(String rest) {
        String shown = rest != null ? rest.replace('.', ',') + " GB" : "…";
        if (!shown.contentEquals(restValue.getText())) {
            restValue.setText(shown);
            pop(restValue);
        }
    }

    // Zeigt, wann zuletzt geprüft wurde - kurz und ohne Logtext.
    private void showLastCheck() {
        long t = prefs.getLong("lastCheck", 0);
        if (t == 0) {
            checkValue.setText("Noch nicht geprüft");
            return;
        }
        long min = Math.max(0, (System.currentTimeMillis() - t) / 60000);
        String age = min == 0 ? "gerade eben" : "vor " + min + " Min.";
        checkValue.setText("Zuletzt geprüft: "
                + new java.text.SimpleDateFormat("HH:mm", Locale.GERMANY).format(new java.util.Date(t))
                + " (" + age + ")");
    }

    // Öffnet die App-Info: dort gibt es bei Xiaomi/HyperOS oben rechts die drei
    // Punkte mit "Eingeschränkte Einstellungen zulassen".
    private void openAppInfo() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            Toast.makeText(this, "App-Info ließ sich nicht öffnen", Toast.LENGTH_SHORT).show();
        }
    }

    private void openNotificationSettings() {
        try {
            startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
        } catch (Exception e) {
            Toast.makeText(this, "Einstellungen ließen sich nicht öffnen", Toast.LENGTH_SHORT).show();
        }
    }

    private void showHelpDialog() {
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("Wenn Android die App blockt");
        b.setMessage("Xiaomi / HyperOS / Play Protect:\n\n"
                + "1. Tippe unten auf „App-Info öffnen“.\n"
                + "2. Oben rechts die drei Punkte ⋮ antippen.\n"
                + "3. „Eingeschränkte Einstellungen zulassen“ wählen.\n"
                + "4. Danach „Benachrichtigungszugriff“ erlauben.\n\n"
                + "Kommt beim Installieren eine Play-Protect-Warnung: „Mehr Details“ "
                + "→ „Trotzdem installieren“.\n\n"
                + "Ohne Benachrichtigungszugriff läuft die App auch – den SMS-Code "
                + "tippst du dann selbst ein.");
        b.setPositiveButton("App-Info öffnen", (d, w) -> openAppInfo());
        b.setNeutralButton("Benachrichtigungen", (d, w) -> openNotificationSettings());
        b.setNegativeButton("Schließen", null);
        b.show();
    }

    // Zeigt am Knopf, ob der Benachrichtigungszugriff schon aktiv ist.
    private void refreshNotificationAccess() {
        if (notificationAccessBtn == null) return;
        boolean on = SmsNotifyListener.enabled(this);
        notificationAccessBtn.setText(on
                ? "Benachrichtigungszugriff aktiv ✓"
                : "Benachrichtigungszugriff erlauben (für den SMS-Code)");
        if (on) prefs.edit().putBoolean("askedAccess", false).apply();
    }

    @Override
    protected void onPause() {
        visible = false;
        CookieManager.getInstance().flush();
        super.onPause();
    }

    // Zurück schließt zuerst das Portal-Fenster, statt die App zu beenden.
    private void handleBack() {
        if (overlay != null && overlay.getVisibility() == View.VISIBLE) {
            showLogin(false);
        } else {
            finish();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // Unter Android 13+ übernimmt der OnBackInvokedCallback; hier der Alt-Pfad.
        if (overlay != null && overlay.getVisibility() == View.VISIBLE) {
            showLogin(false);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        // Passwort/Rufnummer nicht im Speicher der zerstörten Activity zurücklassen.
        loginPw = null;
        loginNum = null;
        if (backCallback != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
            backCallback = null;
        }
        running = false;
        if (worker != null) worker.interrupt();
        ui.removeCallbacksAndMessages(null);
        // WebView explizit abbauen, sonst überlebt sie jede Drehung als Leck.
        if (web != null) {
            ViewGroup parent = (ViewGroup) web.getParent();
            if (parent != null) parent.removeView(web);
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }
}
