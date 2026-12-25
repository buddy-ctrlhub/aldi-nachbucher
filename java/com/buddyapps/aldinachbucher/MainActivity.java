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

    // Ruhige, helle Fläche; Blau und Orange bleiben die Markenfarben von ALDI TALK.
    private static final int BG = 0xFFF4F5F7;
    private static final int CARD = 0xFFFFFFFF;
    private static final int SURFACE = 0xFFF7F8FC;
    private static final int INK = 0xFF202B78;
    private static final int BLUE = 0xFF202B78;
    private static final int ORANGE = 0xFFEF7C1C;
    // Dunkleres Orange nur für Text auf hellem Grund: das Marken-Orange erreicht dort keine 4.5:1.
    private static final int ORANGE_INK = 0xFFB45309;
    // Helleres Orange auf der blauen Karte: 6.95:1 auf #202B78.
    private static final int ORANGE_ON_BLUE = 0xFFFFB067;
    private static final int MUTED = 0xFF565C6E;
    private static final int LINE = 0xFFE3E6EF;
    private static final int CHIP_OFF = 0xFFE7E9F0;
    private static final int GREEN = 0xFF166534;
    private static final int DANGER = 0xFFB3261E;

    private WebView web;
    private LinearLayout overlay;
    private TextView restValue;
    private TextView statusValue;
    private TextView captureValue;
    private RestChart chart;
    private TextView checkValue;
    private TextView offerValue;
    private TextView logValue;
    private TextView autoChip;
    private TextView downValue;
    private TextView upValue;
    private TextView pingValue;
    private TextView trafficValue;
    private TextView notificationAccessStatus;
    private Button measureButton;
    private Button apiBookButton;
    private SharedPreferences prefs;
    private long checkRequestedAt;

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
    // Portal bewusst von Hand geöffnet: dann nicht wie beim Login automatisch schließen.
    private boolean manualPortal;

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    // Überschriften auch für TalkBack als solche markieren (ab Android 9).
    private static void heading(TextView t) {
        if (android.os.Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
    }

    // Bei abgeschalteten Animationen bleibt auch das kurze Aufploppen aus.
    private boolean motionEnabled() {
        return android.provider.Settings.Global.getFloat(getContentResolver(),
                android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f;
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

        // Feste Fußleiste: die beiden Aktionen bleiben immer erreichbar.
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setBackgroundColor(BG);
        applySystemBarInsets(page);

        ScrollView scroller = new ScrollView(this);
        scroller.setBackgroundColor(BG);
        scroller.setFillViewport(true);
        scroller.setClipToPadding(false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(20), dp(20), dp(20));

        // Kopfzeile: Titel, AUTO-Chip, Zahnrad.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("ALDI-Nachbucher");
        title.setTextSize(26);
        title.setTextColor(INK);
        title.setLetterSpacing(-0.02f);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        heading(title);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        autoChip = new TextView(this);
        autoChip.setTextSize(12);
        autoChip.setLetterSpacing(0.04f);
        autoChip.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        autoChip.setGravity(Gravity.CENTER);
        autoChip.setPadding(dp(12), dp(6), dp(12), dp(6));
        autoChip.setMinHeight(dp(34));
        autoChip.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        header.addView(autoChip);
        // Zahnrad: Einstellungen.
        TextView gear = new TextView(this);
        gear.setText("⚙");
        gear.setTextSize(22);
        gear.setTextColor(INK);
        gear.setGravity(Gravity.CENTER);
        gear.setMinWidth(dp(48));
        gear.setMinHeight(dp(48));
        gear.setFocusable(true);
        gear.setContentDescription("Einstellungen");
        GradientDrawable gearMask = new GradientDrawable();
        gearMask.setShape(GradientDrawable.OVAL);
        gearMask.setColor(Color.WHITE);
        gear.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22202B78), null, gearMask));
        gear.setOnClickListener(v -> showSettings());
        LinearLayout.LayoutParams gearParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gearParams.setMarginStart(dp(4));
        header.addView(gear, gearParams);
        root.addView(header, matchWrap(0));

        // Blaue Karte: Restvolumen, kurzer Satz, Verlauf, letzte Prüfung.
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(20), dp(20), dp(20), dp(18));
        hero.setBackground(rounded(BLUE, 24, false));
        hero.addView(label("RESTVOLUMEN", ORANGE_ON_BLUE));
        restValue = new TextView(this);
        restValue.setTextSize(50);
        restValue.setTextColor(Color.WHITE);
        restValue.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        restValue.setFontFeatureSettings("tnum");
        restValue.setLetterSpacing(-0.03f);
        restValue.setIncludeFontPadding(false);
        restValue.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout.LayoutParams restParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        restParams.topMargin = dp(8);
        hero.addView(restValue, restParams);
        TextView hint = new TextView(this);
        hint.setText("Unter 1 GB gratis +1 GB nachbuchen.");
        hint.setTextSize(13);
        hint.setTextColor(0xE6FFFFFF);
        hint.setLineSpacing(0, 1.25f);
        hint.setPadding(0, dp(8), 0, 0);
        hero.addView(hint);
        chart = new RestChart(this);
        LinearLayout.LayoutParams chartParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(82));
        chartParams.topMargin = dp(10);
        hero.addView(chart, chartParams);
        checkValue = new TextView(this);
        checkValue.setTextSize(12);
        checkValue.setTextColor(0xE0FFFFFF);
        checkValue.setPadding(0, dp(8), 0, 0);
        hero.addView(checkValue);
        offerValue = new TextView(this);
        offerValue.setTextSize(12);
        offerValue.setTextColor(0xB3FFFFFF);
        offerValue.setLineSpacing(0, 1.25f);
        offerValue.setPadding(0, dp(8), 0, 0);
        hero.addView(offerValue, matchWrap(0));
        root.addView(hero, matchWrap(dp(16)));

        // Netzkarte: Down / Up / Ping + Verbrauch
        LinearLayout netCard = new LinearLayout(this);
        netCard.setOrientation(LinearLayout.VERTICAL);
        netCard.setPadding(dp(20), dp(12), dp(20), dp(16));
        netCard.setBackground(rounded(CARD, 24, true));
        LinearLayout netHead = new LinearLayout(this);
        netHead.setOrientation(LinearLayout.HORIZONTAL);
        netHead.setGravity(Gravity.CENTER_VERTICAL);
        netHead.addView(label("NETZ", MUTED), new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        measureButton = new Button(this);
        measureButton.setText("Messen");
        measureButton.setTextSize(14);
        measureButton.setTextColor(BLUE);
        measureButton.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        measureButton.setAllCaps(false);
        measureButton.setStateListAnimator(null);
        measureButton.setMinHeight(dp(48));
        measureButton.setMinimumHeight(dp(48));
        measureButton.setPadding(dp(18), 0, dp(18), 0);
        measureButton.setGravity(Gravity.CENTER);
        measureButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22202B78),
                rounded(0xFFE9EDFF, 100, false), null));
        measureButton.setOnClickListener(v -> measureNow());
        netHead.addView(measureButton);
        netCard.addView(netHead);
        LinearLayout valuesRow = new LinearLayout(this);
        valuesRow.setOrientation(LinearLayout.HORIZONTAL);
        valuesRow.setPadding(0, dp(6), 0, 0);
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
        trafficValue.setFontFeatureSettings("tnum");
        trafficValue.setPadding(0, dp(10), 0, 0);
        netCard.addView(trafficValue);
        root.addView(netCard, matchWrap(dp(16)));

        scroller.addView(root);
        page.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Fußleiste: genau eine klare Hauptaktion, darunter der API-Weg.
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setBackgroundColor(BG);
        View footLine = new View(this);
        footLine.setBackgroundColor(LINE);
        footer.addView(footLine, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.VERTICAL);
        actions.setPadding(dp(20), dp(12), dp(20), dp(12));

        Button check = new Button(this);
        check.setText("Jetzt nachbuchen");
        check.setTextSize(17);
        check.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        check.setGravity(Gravity.CENTER);
        // Blau statt Weiß: Weiß auf Orange erreicht nur 2.8:1.
        check.setTextColor(BLUE);
        check.setAllCaps(false);
        check.setStateListAnimator(null);
        check.setMinHeight(dp(56));
        check.setMinimumHeight(dp(56));
        check.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                rounded(ORANGE, 16, false), null));
        pressFeedback(check);
        check.setOnClickListener(v -> {
            checkRequestedAt = System.currentTimeMillis();
            showLastCheck();
            startForegroundService(
                    new Intent(this, MonitorService.class).setAction("check_now"));
        });
        actions.addView(check, matchWrap(0));

        // Zweiter Weg: den beobachteten Gratis-Buchungsaufruf per API wiederholen.
        // Gesperrt, solange kein sauberer Aufruf mitgeschnitten wurde.
        apiBookButton = new Button(this);
        apiBookButton.setText("Per API nachbuchen");
        apiBookButton.setTextSize(15);
        apiBookButton.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        apiBookButton.setGravity(Gravity.CENTER);
        apiBookButton.setTextColor(MUTED);
        apiBookButton.setAllCaps(false);
        apiBookButton.setStateListAnimator(null);
        apiBookButton.setMinHeight(dp(48));
        apiBookButton.setMinimumHeight(dp(48));
        apiBookButton.setEnabled(false);
        apiBookButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22202B78),
                rounded(SURFACE, 16, true), null));
        pressFeedback(apiBookButton);
        apiBookButton.setOnClickListener(v -> askApiBook());
        actions.addView(apiBookButton, matchWrap(dp(8)));
        footer.addView(actions);
        page.addView(footer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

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
                if (!manualPortal) setStatus("Einen Moment …");
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (manualPortal) return;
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
        close.setOnClickListener(v -> closePortal());
        overlayBar.addView(close);
        overlay.addView(overlayBar, matchWrap(0));
        overlay.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        android.widget.FrameLayout container = new android.widget.FrameLayout(this);
        container.setBackgroundColor(BG);
        container.addView(page, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        container.addView(overlay, new android.widget.FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(container);
        Updater.check(this);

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
        t.setTextSize(11);
        t.setTextColor(color);
        t.setLetterSpacing(0.08f);
        t.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        return t;
    }

    private TextView column(LinearLayout parent, String caption) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView value = new TextView(this);
        value.setText("…");
        value.setTextSize(22);
        value.setTextColor(BLUE);
        value.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        value.setFontFeatureSettings("tnum");
        value.setLetterSpacing(-0.02f);
        col.addView(value);
        TextView cap = new TextView(this);
        cap.setText(caption);
        cap.setTextSize(12);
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
        if (measureButton != null) {
            measureButton.setEnabled(false);
            measureButton.setText("Läuft …");
        }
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
                if (measureButton != null) {
                    measureButton.setEnabled(true);
                    measureButton.setText("Messen");
                }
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
            if (!motionEnabled()) return false;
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
        if (autoChip == null) return;
        boolean logged = prefs.getBoolean("loggedIn", false);
        if (!logged) {
            autoChip.setText("ANMELDEN");
            autoChip.setTextColor(BLUE);
            autoChip.setContentDescription("Nicht angemeldet");
            autoChip.setBackground(rounded(ORANGE, 100, false));
            return;
        }
        boolean on = prefs.getBoolean("auto", true);
        autoChip.setText(on ? "AUTO · AN" : "AUTO · AUS");
        autoChip.setTextColor(on ? BLUE : MUTED);
        autoChip.setContentDescription(on ? "Automatik an" : "Automatik aus");
        autoChip.setBackground(rounded(on ? ORANGE : CHIP_OFF, 100, false));
    }

    private void closePortal() {
        manualPortal = false;
        showLogin(false);
    }

    private void showLogin(boolean show) {
        overlay.animate().cancel();
        if (show && overlay.getVisibility() != View.VISIBLE) {
            overlay.setVisibility(View.VISIBLE);
            overlay.setAlpha(1f);
            if (motionEnabled()) {
                overlay.setAlpha(0f);
                overlay.animate().alpha(1f).setDuration(200).start();
            }
        } else if (!show && overlay.getVisibility() == View.VISIBLE) {
            if (motionEnabled()) {
                overlay.animate().alpha(0f).setDuration(150)
                        .withEndAction(() -> overlay.setVisibility(View.GONE)).start();
            } else {
                overlay.setAlpha(0f);
                overlay.setVisibility(View.GONE);
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == CodeScannerActivity.REQUEST_CAM
                && resultCode == RESULT_OK && data != null) {
            String code = data.getStringExtra("code");
            if (code != null && !code.isEmpty()) {
                prefs.edit().putString("scannedCode", code).apply();
                Toast.makeText(this, "Code gelesen: " + code, Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        Updater.resume(this);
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
        showOfferInfo();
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

    // Einstellungen: ruhiges Blatt von unten. Jeder Schalter wirkt sofort.
    private void showSettings() {
        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(10), dp(20), dp(18));
        sheet.setBackground(rounded(CARD, 28, false));

        View handle = new View(this);
        handle.setBackground(rounded(0xFFD4D8E3, 100, false));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(40), dp(4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        sheet.addView(handle, handleParams);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headParams.topMargin = dp(8);
        TextView title = new TextView(this);
        title.setText("Einstellungen");
        title.setTextSize(22);
        title.setTextColor(INK);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        title.setLetterSpacing(-0.01f);
        heading(title);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(18);
        close.setTextColor(MUTED);
        close.setGravity(Gravity.CENTER);
        close.setMinWidth(dp(48));
        close.setMinHeight(dp(48));
        close.setFocusable(true);
        close.setContentDescription("Schließen");
        close.setBackground(circleRipple());
        close.setOnClickListener(v -> d.dismiss());
        head.addView(close);
        sheet.addView(head, headParams);

        final ScrollView sc = new ScrollView(this);
        sc.setFillViewport(false);
        sc.setClipToPadding(false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, 0, 0, dp(4));

        final int screenW = getResources().getDisplayMetrics().widthPixels;
        final int screenH = getResources().getDisplayMetrics().heightPixels;
        // Das Blatt bleibt so hoch wie sein Inhalt (höchstens 90 % des Bildschirms)
        // und passt sich beim Auf- und Zuklappen an.
        final Runnable resize = () -> {
            box.measure(View.MeasureSpec.makeMeasureSpec(Math.max(1, screenW - dp(40)),
                            View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int chrome = dp(10) + dp(4) + dp(8) + dp(48) + dp(2) + dp(12) + dp(1)
                    + dp(10) + dp(52) + dp(18) + dp(8);
            int desired = chrome + box.getMeasuredHeight();
            android.view.Window win = d.getWindow();
            if (win != null) {
                win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.min(desired, (int) (screenH * 0.9f)));
            }
        };

        final Runnable openPortal = () -> {
            manualPortal = true;
            d.dismiss();
            web.loadUrl(MonitorService.PORTAL);
            showLogin(true);
        };

        // Allgemein
        addSection(box, "Allgemein");
        LinearLayout general = group();
        addSwitch(general, "auto", "Automatisch prüfen & nachbuchen", null, true);
        divider(general);
        addSwitch(general, "fastCheck", "Schneller prüfen", "Alle 5 Minuten statt 15", false);
        divider(general);
        String ver = "";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        addAction(general, "Nach Updates suchen", "Version " + (ver == null ? "" : ver),
                "›", MUTED, () -> Updater.checkNow(this));
        box.addView(general, matchWrap(dp(2)));

        // Konto
        addSection(box, "Konto");
        boolean logged = prefs.getBoolean("loggedIn", false);
        if (logged) {
            LinearLayout account = group();
            addAction(account, "Angemeldet", null, "✓ Aktiv", GREEN, null);
            divider(account);
            addAction(account, "Neu anmelden", "Anderes Konto verwenden", "›", MUTED, () -> {
                prefs.edit().putBoolean("loggedIn", false).apply();
                d.dismiss();
                showSettings();
            });
            divider(account);
            addAction(account, "Portal manuell öffnen", "ALDI-Seite direkt anzeigen", "›", MUTED, openPortal);
            box.addView(account, matchWrap(dp(2)));
        } else {
            LinearLayout loginCard = new LinearLayout(this);
            loginCard.setOrientation(LinearLayout.VERTICAL);
            loginCard.setPadding(dp(14), dp(6), dp(14), dp(14));
            loginCard.setBackground(rounded(SURFACE, 16, true));

            loginCard.addView(fieldLabel("Rufnummer"));
            EditText numField = new EditText(this);
            numField.setHint("Deine ALDI TALK Rufnummer");
            numField.setInputType(InputType.TYPE_CLASS_PHONE);
            numField.setTextSize(16);
            numField.setTextColor(INK);
            numField.setHintTextColor(MUTED);
            styleField(numField);
            loginCard.addView(numField);

            loginCard.addView(fieldLabel("Passwort"));
            EditText pwField = new EditText(this);
            pwField.setHint("Passwort");
            pwField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            pwField.setTextSize(16);
            pwField.setTextColor(INK);
            pwField.setHintTextColor(MUTED);
            styleField(pwField);
            loginCard.addView(pwField);

            TextView privacy = new TextView(this);
            privacy.setText("Deine Daten bleiben in der App – das Passwort wird nie gespeichert.");
            privacy.setTextSize(12);
            privacy.setTextColor(MUTED);
            privacy.setLineSpacing(0, 1.3f);
            privacy.setPadding(0, dp(10), 0, dp(4));
            loginCard.addView(privacy);

            Button doLogin = new Button(this);
            doLogin.setText("Anmelden");
            doLogin.setTextSize(16);
            doLogin.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            doLogin.setGravity(Gravity.CENTER);
            doLogin.setTextColor(Color.WHITE);
            doLogin.setAllCaps(false);
            doLogin.setStateListAnimator(null);
            doLogin.setMinHeight(dp(48));
            doLogin.setMinimumHeight(dp(48));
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
            loginCard.addView(doLogin, matchWrap(dp(8)));
            box.addView(loginCard, matchWrap(dp(2)));
            statusValue = statusLine(statusText);
            box.addView(statusValue, matchWrap(dp(2)));
            LinearLayout account = group();
            addAction(account, "Portal manuell öffnen", "ALDI-Seite direkt anzeigen", "›", MUTED, openPortal);
            box.addView(account, matchWrap(dp(8)));
        }

        // Berechtigungen
        addSection(box, "Berechtigungen");
        LinearLayout permissions = group();
        final boolean batteryOk = ((android.os.PowerManager) getSystemService(POWER_SERVICE))
                .isIgnoringBatteryOptimizations(getPackageName());
        addAction(permissions, "Dauerbetrieb", "Akku-Optimierung ausschalten",
                batteryOk ? "✓ Aktiv" : "›", batteryOk ? GREEN : MUTED, () -> {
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
        divider(permissions);
        notificationAccessStatus = addAction(permissions, "Benachrichtigungszugriff",
                "Für den SMS-Code", "›", MUTED, () -> {
                    if (SmsNotifyListener.enabled(this)) {
                        Toast.makeText(this, "Ist schon erlaubt", Toast.LENGTH_SHORT).show();
                    } else {
                        prefs.edit().putBoolean("askedAccess", true).apply();
                        openNotificationSettings();
                    }
                });
        refreshNotificationAccess();
        divider(permissions);
        addAction(permissions, "Android blockt?", "Anleitung & App-Info", "›", MUTED,
                this::showHelpDialog);
        box.addView(permissions, matchWrap(dp(2)));

        // Alles Technische bleibt zugeklappt, bis man es braucht.
        final LinearLayout extra = new LinearLayout(this);
        extra.setOrientation(LinearLayout.VERTICAL);
        extra.setVisibility(View.GONE);

        // API-Mitschnitt
        addSection(extra, "API-Mitschnitt");
        captureValue = new TextView(this);
        captureValue.setTextSize(12);
        captureValue.setTextColor(INK);
        captureValue.setTypeface(Typeface.MONOSPACE);
        captureValue.setLineSpacing(0, 1.35f);
        captureValue.setPadding(dp(12), dp(12), dp(12), dp(12));
        captureValue.setBackground(rounded(SURFACE, 12, true));
        extra.addView(captureValue, matchWrap(0));
        showCaptures();
        TextView apiHint = new TextView(this);
        apiHint.setText("Nach einem Gratis-Klick merkt sich die App den Buchungsaufruf. "
                + "„Per API nachbuchen“ wiederholt genau diesen einen Aufruf – ohne Automatik.");
        apiHint.setTextSize(12);
        apiHint.setTextColor(MUTED);
        apiHint.setLineSpacing(0, 1.3f);
        apiHint.setPadding(dp(4), dp(8), dp(4), dp(4));
        extra.addView(apiHint);
        LinearLayout api = group();
        addAction(api, "API-Log in Zwischenablage", null, "›", MUTED, this::copyApiLog);
        divider(api);
        addAction(api, "API-Log teilen", null, "›", MUTED, this::shareApiLog);
        divider(api);
        addAction(api, "API-Log löschen", null, "›", DANGER, this::deleteApiLog);
        extra.addView(api, matchWrap(dp(2)));

        // Protokoll
        addSection(extra, "Protokoll");
        logValue = new TextView(this);
        logValue.setTextSize(11);
        logValue.setTextColor(MUTED);
        logValue.setTypeface(Typeface.MONOSPACE);
        logValue.setLineSpacing(0, 1.35f);
        logValue.setPadding(dp(12), dp(12), dp(12), dp(12));
        logValue.setBackground(rounded(SURFACE, 12, true));
        String log = prefs.getString("history", prefs.getString("last", ""));
        logValue.setText(log.isEmpty() ? "Noch keine Einträge." : log);
        extra.addView(logValue, matchWrap(0));
        LinearLayout protocol = group();
        addAction(protocol, "Log leeren", null, "›", MUTED, () -> {
            prefs.edit().putString("history", "").putString("last", "").apply();
            if (logValue != null) logValue.setText("Noch keine Einträge.");
        });
        extra.addView(protocol, matchWrap(dp(8)));

        // Erweitert
        addSection(extra, "Erweitert");
        LinearLayout advanced = group();
        addSwitch(advanced, "apiRest", "Volumen direkt aus der API lesen", "Spart die schwere Portalseite", true);
        divider(advanced);
        addSwitch(advanced, "recorder", "API-Mitschnitt aktiv", "Aufrufe für die Auswertung speichern", true);
        divider(advanced);
        addSwitch(advanced, "notifAction", "Knopf „Jetzt prüfen“ anzeigen",
                "Schnellzugriff in der Benachrichtigung", true);
        divider(advanced);
        addAction(advanced, "Code scannen (Kamera)", "QR/Barcode einlesen", "›", MUTED,
                this::openCodeScanner);
        extra.addView(advanced, matchWrap(dp(2)));

        // Aufklapper über dem technischen Teil.
        final boolean[] extraOpen = {false};
        final Runnable[] toggleMore = new Runnable[1];
        LinearLayout moreCard = group();
        TextView moreArrow = addAction(moreCard, "Diagnose & Fortgeschritten",
                "API-Mitschnitt, Protokoll und weitere Schalter", "›", MUTED,
                () -> toggleMore[0].run());
        final View moreRow = (View) moreArrow.getParent();
        toggleMore[0] = () -> {
            extraOpen[0] = !extraOpen[0];
            boolean open = extraOpen[0];
            extra.setVisibility(open ? View.VISIBLE : View.GONE);
            if (motionEnabled()) {
                moreArrow.animate().rotation(open ? 90f : 0f).setDuration(160).start();
            } else {
                moreArrow.setRotation(open ? 90f : 0f);
            }
            moreRow.setContentDescription("Diagnose & Fortgeschritten, "
                    + (open ? "ausgeklappt – zum Zuklappen antippen" : "eingeklappt – zum Aufklappen antippen"));
            resize.run();
            if (open) {
                sc.post(() -> {
                    int y = Math.max(0, moreCard.getTop() - dp(6));
                    if (motionEnabled()) sc.smoothScrollTo(0, y);
                    else sc.scrollTo(0, y);
                });
            }
        };
        moreRow.setContentDescription("Diagnose & Fortgeschritten, eingeklappt – zum Aufklappen antippen");
        box.addView(moreCard, matchWrap(dp(18)));
        box.addView(extra, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        sc.addView(box);
        LinearLayout.LayoutParams scParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scParams.topMargin = dp(2);
        sheet.addView(sc, scParams);

        View footLine = new View(this);
        footLine.setBackgroundColor(LINE);
        LinearLayout.LayoutParams footLineParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        footLineParams.topMargin = dp(12);
        sheet.addView(footLine, footLineParams);

        Button done = new Button(this);
        done.setText("Fertig");
        done.setTextSize(16);
        done.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        done.setGravity(Gravity.CENTER);
        done.setTextColor(Color.WHITE);
        done.setAllCaps(false);
        done.setStateListAnimator(null);
        done.setMinHeight(dp(52));
        done.setMinimumHeight(dp(52));
        done.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                rounded(BLUE, 16, false), null));
        pressFeedback(done);
        done.setOnClickListener(v -> d.dismiss());
        sheet.addView(done, matchWrap(dp(10)));

        d.setContentView(sheet, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setDimAmount(0.45f);
        }
        resize.run();
        d.setOnDismissListener(x -> {
            // Keine Verweise auf das geschlossene Blatt behalten.
            statusValue = null;
            captureValue = null;
            logValue = null;
            notificationAccessStatus = null;
        });
        d.show();
    }

    private RippleDrawable circleRipple() {
        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.OVAL);
        mask.setColor(Color.WHITE);
        return new RippleDrawable(ColorStateList.valueOf(0x22202B78), null, mask);
    }

    private LinearLayout group() {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setPadding(dp(14), dp(2), dp(14), dp(2));
        g.setBackground(rounded(SURFACE, 16, true));
        return g;
    }

    private void divider(LinearLayout group) {
        View line = new View(this);
        line.setBackgroundColor(LINE);
        group.addView(line, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
    }

    private TextView fieldLabel(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(MUTED);
        t.setPadding(dp(2), dp(10), 0, dp(3));
        return t;
    }

    private void styleField(EditText f) {
        f.setBackground(rounded(CARD, 12, true));
        f.setPadding(dp(14), dp(10), dp(14), dp(10));
        f.setMinHeight(dp(48));
        f.setMinimumHeight(dp(48));
    }

    private TextView statusLine(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(MUTED);
        t.setLineSpacing(0, 1.3f);
        t.setPadding(dp(4), dp(8), dp(4), dp(4));
        return t;
    }

    private void addSection(LinearLayout box, String title) {
        TextView t = label(title.toUpperCase(Locale.GERMANY), ORANGE_INK);
        t.setPadding(dp(4), dp(12), dp(4), dp(6));
        box.addView(t);
    }

    // Schalter-Zeile in einer ruhigen Gruppe.
    private void addSwitch(LinearLayout group, String key, String title, String subtitle, boolean def) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(0, dp(4), 0, dp(4));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(15);
        t.setTextColor(INK);
        text.addView(t);
        if (subtitle != null) {
            TextView sub = new TextView(this);
            sub.setText(subtitle);
            sub.setTextSize(12);
            sub.setTextColor(MUTED);
            sub.setPadding(0, dp(2), 0, 0);
            text.addView(sub);
        }
        row.addView(text, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        android.widget.Switch sw = new android.widget.Switch(this);
        boolean on = prefs.getBoolean(key, def);
        sw.setChecked(on);
        sw.setContentDescription(title);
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
        group.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    // Antippbare Zeile mit Titel, Erklärung und Zustand rechts.
    private TextView addAction(LinearLayout group, String title, String subtitle,
                               String trailingText, int trailingColor, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(50));
        row.setPadding(0, dp(4), 0, dp(4));
        LinearLayout text = new LinearLayout(this);
        text.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(15);
        t.setTextColor(title.equals("API-Log löschen") ? DANGER : INK);
        text.addView(t);
        if (subtitle != null) {
            TextView sub = new TextView(this);
            sub.setText(subtitle);
            sub.setTextSize(12);
            sub.setTextColor(MUTED);
            sub.setPadding(0, dp(2), 0, 0);
            text.addView(sub);
        }
        row.addView(text, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView trail = new TextView(this);
        trail.setText(trailingText);
        trail.setTextColor(trailingColor);
        trail.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        trail.setGravity(Gravity.CENTER);
        trail.setTextSize(trailingText != null && trailingText.startsWith("✓") ? 13 : 20);
        LinearLayout.LayoutParams trailParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trailParams.setMarginStart(dp(8));
        row.addView(trail, trailParams);
        if (action != null) {
            row.setFocusable(true);
            row.setBackground(new RippleDrawable(ColorStateList.valueOf(0x14202B78), null,
                    rounded(0xFF202B78, 12, false)));
            row.setOnClickListener(v -> action.run());
        }
        group.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return trail;
    }

    private void tintSwitch(android.widget.Switch sw, boolean on) {
        sw.setThumbTintList(ColorStateList.valueOf(on ? ORANGE : 0xFFBDBDBD));
        sw.setTrackTintList(ColorStateList.valueOf(on ? 0x66EF7C1C : 0x30808080));
    }

    // Kurzes Aufploppen, wenn sich ein Wert ändert: von 1.06 auf 1, 180 ms ease-out.
    // Bei deaktivierten Animationen (System-Einstellung) passiert nichts.
    private void pop(android.view.View v) {
        if (v == null || !motionEnabled()) return;
        v.animate().cancel();
        v.setScaleX(1.06f);
        v.setScaleY(1.06f);
        v.setAlpha(0.7f);
        v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(2f))
                .start();
    }

    // Öffnet den Kamera-Scanner; das Gelesene landet in prefs "scannedCode".
    private void openCodeScanner() {
        startActivityForResult(
                new Intent(this, CodeScannerActivity.class), CodeScannerActivity.REQUEST_CAM);
    }

    // Anzeige des Abo-/Guthaben-Zustands aus den Gespeicherten
    // Angebitsdaten (name, Ablaufdatum, Guthaben in EUR).
    private void showOfferInfo() {
        if (offerValue == null) return;
        String name = prefs.getString("offerName", null);
        String endS = prefs.getString("offerEnd", null);
        String balS = prefs.getString("offerBalance", null);
        if (name == null && endS == null && balS == null) {
            offerValue.setText("Abo: -  Guthaben: -");
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Abo: ").append(name == null ? "-" : name);
        boolean hasEnd = false;
        if (endS != null) {
            try {
                Long end = Long.valueOf(endS.trim());
                sb.append(" · bis ").append(RestParser.formatApiDate(end));
                hasEnd = true;
            } catch (NumberFormatException ignored) {
            }
        }
        if (!hasEnd) sb.append(" · –");
        sb.append("\nGuthaben: ").append(balS == null ? "-" : balS);
        offerValue.setText(sb.toString());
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
        if (checkValue == null) return;
        long t = prefs.getLong("lastCheck", 0);
        long waited = System.currentTimeMillis() - checkRequestedAt;
        if (checkRequestedAt > 0 && t < checkRequestedAt && waited < 90000) {
            checkValue.setText("Prüfung läuft …");
            return;
        }
        if (t >= checkRequestedAt) checkRequestedAt = 0;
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
        if (notificationAccessStatus == null) return;
        boolean on = SmsNotifyListener.enabled(this);
        notificationAccessStatus.setText(on ? "✓ Aktiv" : "›");
        notificationAccessStatus.setTextColor(on ? GREEN : MUTED);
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
            closePortal();
        } else {
            finish();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        // Unter Android 13+ übernimmt der OnBackInvokedCallback; hier der Alt-Pfad.
        if (overlay != null && overlay.getVisibility() == View.VISIBLE) {
            closePortal();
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
