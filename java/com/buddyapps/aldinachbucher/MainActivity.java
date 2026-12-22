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
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Locale;

/**
 * Ein Bildschirm, ruhig und selbsterklärend: Restvolumen, Netzwerte, ein Knopf.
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
    private static final int MUTED = 0xFF525252;
    private static final int LINE = 0xFFE1E6F9;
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
    private LinearLayout loginCard;
    private LinearLayout loggedInRow;
    private EditText numField;
    private EditText pwField;
    private CheckBox autoBox;
    private SharedPreferences prefs;

    private volatile boolean running = true;
    // Nach onDestroy darf kein nachgelagerter JS-Callback mehr UI/WebView anfassen.
    private volatile boolean destroyed;
    private android.window.OnBackInvokedCallback backCallback;
    // Nur messen, solange die App sichtbar ist - sonst zieht der Speedtest im Hintergrund Daten.
    private volatile boolean visible;
    private Thread worker;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    // Median der letzten 3 Messungen: einzelne Werte springen zu stark.
    private final ArrayDeque<Double> speeds = new ArrayDeque<>();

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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("log", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);

        // Blaue ALDI-TALK-Leiste über die volle Breite.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(BLUE);
        header.setPadding(dp(20), dp(18), dp(20), dp(18));
        TextView title = new TextView(this);
        title.setText("ALDI-Nachbucher");
        title.setTextSize(22);
        title.setTextColor(Color.WHITE);
        title.setLetterSpacing(-0.01f);
        title.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        autoChip = new TextView(this);
        autoChip.setTextSize(12);
        autoChip.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        autoChip.setPadding(dp(10), dp(5), dp(10), dp(5));
        header.addView(autoChip);
        // Zahnrad: Einstellungen.
        TextView gear = new TextView(this);
        gear.setText("⚙");
        gear.setTextSize(22);
        gear.setTextColor(Color.WHITE);
        gear.setGravity(Gravity.CENTER);
        gear.setMinWidth(dp(48));
        gear.setMinHeight(dp(48));
        gear.setContentDescription("Einstellungen");
        gear.setOnClickListener(v -> showSettings());
        header.addView(gear);
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(18), dp(20), dp(20));

        // Große Karte: Restvolumen + selbsterklärender Satz
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setPadding(dp(20), dp(16), dp(20), dp(18));
        hero.setBackground(rounded(CARD, 22, true));
        hero.addView(label("RESTVOLUMEN", ORANGE_INK));
        restValue = new TextView(this);
        restValue.setTextSize(52);
        // ALDI-Orange als Akzent - die Marke ist Blau + Orange.
        restValue.setTextColor(ORANGE);
        restValue.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        hero.addView(restValue);
        statusValue = new TextView(this);
        statusValue.setTextSize(13);
        statusValue.setTextColor(MUTED);
        statusValue.setLineSpacing(0, 1.3f);
        hero.addView(statusValue);
        captureValue = new TextView(this);
        captureValue.setTextSize(11);
        captureValue.setTextColor(BLUE);
        captureValue.setTypeface(Typeface.MONOSPACE);
        captureValue.setPadding(0, dp(6), 0, 0);
        // Lange API-URLs nicht als endlose Zeile - zwei Zeilen mit "…" reichen.
        captureValue.setMaxLines(2);
        captureValue.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hero.addView(captureValue);
        chart = new RestChart(this);
        hero.addView(chart, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(90)));
        checkValue = new TextView(this);
        checkValue.setTextSize(11);
        checkValue.setTextColor(MUTED);
        checkValue.setPadding(0, dp(4), 0, 0);
        hero.addView(checkValue);
        body.addView(hero, matchWrap(0));

        // Netzkarte: Down / Up / Ping + Verbrauch
        LinearLayout netCard = new LinearLayout(this);
        netCard.setOrientation(LinearLayout.VERTICAL);
        netCard.setPadding(dp(20), dp(16), dp(20), dp(16));
        netCard.setBackground(rounded(CARD, 22, true));
        netCard.addView(label("NETZ", MUTED));
        LinearLayout valuesRow = new LinearLayout(this);
        valuesRow.setOrientation(LinearLayout.HORIZONTAL);
        downValue = column(valuesRow, "Mbps ↓");
        upValue = column(valuesRow, "Mbps ↑");
        pingValue = column(valuesRow, "Ping");
        netCard.addView(valuesRow);
        trafficValue = new TextView(this);
        trafficValue.setTextSize(12);
        trafficValue.setTextColor(MUTED);
        netCard.addView(trafficValue);
        body.addView(netCard, matchWrap(dp(12)));

        // Genau eine Hauptaktion.
        Button check = new Button(this);
        check.setText("Jetzt nachbuchen");
        check.setTextSize(17);
        // Blau statt Weiß: Weiß auf Orange erreicht nur 2.8:1.
        check.setTextColor(BLUE);
        check.setAllCaps(false);
        check.setStateListAnimator(null);
        check.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                rounded(ORANGE, 16, false), null));
        pressFeedback(check);
        check.setOnClickListener(v -> startForegroundService(
                new Intent(this, MonitorService.class).setAction("check_now")));
        body.addView(check, matchWrap(dp(16)));

        // Anmeldung: eigene Felder, unsichtbar ins Portal gespiegelt.
        loginCard = new LinearLayout(this);
        loginCard.setOrientation(LinearLayout.VERTICAL);
        loginCard.setPadding(dp(20), dp(16), dp(20), dp(16));
        loginCard.setBackground(rounded(CARD, 22, true));
        loginCard.addView(label("ANMELDUNG", MUTED));
        numField = new EditText(this);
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
        pwField = new EditText(this);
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
        doLogin.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                rounded(BLUE, 14, false), null));
        pressFeedback(doLogin);
        doLogin.setOnClickListener(v -> startLogin());
        loginCard.addView(doLogin, matchWrap(dp(10)));
        body.addView(loginCard, matchWrap(dp(12)));

        loggedInRow = new LinearLayout(this);
        loggedInRow.setOrientation(LinearLayout.HORIZONTAL);
        loggedInRow.setGravity(Gravity.CENTER_VERTICAL);
        loggedInRow.setPadding(dp(8), dp(10), 0, 0);
        loggedInRow.setVisibility(View.GONE);
        TextView loggedIn = new TextView(this);
        loggedIn.setText("✓ Angemeldet");
        loggedIn.setTextSize(16);
        loggedIn.setTextColor(GREEN);
        loggedIn.setTypeface(Typeface.DEFAULT_BOLD);
        loggedInRow.addView(loggedIn);
        body.addView(loggedInRow);

        autoBox = new CheckBox(this);
        autoBox.setText("Automatisch prüfen & nachbuchen");
        autoBox.setTextSize(16);
        autoBox.setTextColor(INK);
        autoBox.setChecked(prefs.getBoolean("auto", true));
        autoBox.setOnCheckedChangeListener((b, checked) -> {
            prefs.edit().putBoolean("auto", checked).apply();
            updateChip();
            Intent svc = new Intent(this, MonitorService.class);
            if (checked) startForegroundService(svc);
            else stopService(svc);
        });
        body.addView(autoBox, matchWrap(dp(8)));
        if (autoBox.isChecked()) startForegroundService(new Intent(this, MonitorService.class));

        // Damit Samsung den Hintergrunddienst nicht im Akku-Sparmodus beendet.
        Button battery = new Button(this);
        battery.setText("Dauerbetrieb erlauben (Akku-Optimierung aus)");
        battery.setTextSize(15);
        battery.setTextColor(BLUE);
        battery.setAllCaps(false);
        battery.setStateListAnimator(null);
        battery.setBackground(new RippleDrawable(ColorStateList.valueOf(0x223B3663),
                rounded(CARD, 16, true), null));
        pressFeedback(battery);
        battery.setOnClickListener(v -> {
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
        body.addView(battery, matchWrap(dp(8)));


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
        close.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                rounded(0x33FFFFFF, 12, false), null));
        close.setOnClickListener(v -> showLogin(false));
        overlayBar.addView(close);
        overlay.addView(overlayBar, matchWrap(0));
        overlay.addView(web, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Alles unter der Kopfleiste ist scrollbar, damit unten nichts abgeschnitten wird.
        android.widget.ScrollView scroller = new android.widget.ScrollView(this);
        scroller.addView(body);
        root.addView(scroller, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        android.widget.FrameLayout container = new android.widget.FrameLayout(this);
        container.addView(root, new android.widget.FrameLayout.LayoutParams(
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

        notificationAccessBtn = new Button(this);
        notificationAccessBtn.setText("Benachrichtigungszugriff erlauben (für den SMS-Code)");
        notificationAccessBtn.setTextSize(15);
        notificationAccessBtn.setTextColor(BLUE);
        notificationAccessBtn.setAllCaps(false);
        notificationAccessBtn.setStateListAnimator(null);
        notificationAccessBtn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x223B3663),
                rounded(CARD, 16, true), null));
        pressFeedback(notificationAccessBtn);
        notificationAccessBtn.setOnClickListener(v -> {
            if (SmsNotifyListener.enabled(this)) {
                Toast.makeText(this, "Ist schon erlaubt", Toast.LENGTH_SHORT).show();
            } else {
                prefs.edit().putBoolean("askedAccess", true).apply();
                startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
            }
        });
        body.addView(notificationAccessBtn, matchWrap(dp(8)));
        refreshNotificationAccess();

        // Anleitung + Direktsprung: Android (Xiaomi, HyperOS, Play Protect) blockt
        // sonst die Installation oder den Benachrichtigungszugriff.
        Button help = new Button(this);
        help.setText("Android blockt? Anleitung & Direktsprung");
        help.setTextSize(15);
        help.setTextColor(BLUE);
        help.setAllCaps(false);
        help.setStateListAnimator(null);
        help.setBackground(new RippleDrawable(ColorStateList.valueOf(0x223B3663),
                rounded(CARD, 16, true), null));
        pressFeedback(help);
        help.setOnClickListener(v -> showHelpDialog());
        body.addView(help, matchWrap(dp(8)));

        // Technisches Log ganz unten: eingeklappt, standardmäßig zu.
        TextView details = new TextView(this);
        details.setText("Details ▸");
        details.setTextSize(13);
        details.setTextColor(BLUE);
        details.setPadding(0, dp(16), 0, 0);
        details.setMinHeight(dp(48));
        details.setGravity(Gravity.CENTER_VERTICAL);
        logValue = new TextView(this);
        logValue.setTextSize(11);
        logValue.setTextColor(MUTED);
        logValue.setTypeface(Typeface.MONOSPACE);
        logValue.setLineSpacing(0, 1.35f);
        logValue.setPadding(dp(14), dp(10), dp(14), dp(10));
        logValue.setBackground(rounded(0xFFEFEDE6, 12, false));
        logValue.setVisibility(View.GONE);
        details.setOnClickListener(v -> {
            boolean show = logValue.getVisibility() != View.VISIBLE;
            details.setText(show ? "Details ▾" : "Details ▸");
            if (show) {
                logValue.setText(prefs.getString("history",
                        prefs.getString("last", "Noch keine Einträge.")));
                logValue.setAlpha(0f);
                logValue.setVisibility(View.VISIBLE);
                logValue.animate().alpha(1f).setDuration(150).start();
            } else {
                // Ausblenden ist schneller als Einblenden - das wirkt flott.
                logValue.animate().alpha(0f).setDuration(120)
                        .withEndAction(() -> logValue.setVisibility(View.GONE)).start();
            }
        });
        // Unten: Details-Pfeil links, Portal-Link daneben rechts.
        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);
        bottomRow.setPadding(0, dp(16), 0, 0);
        bottomRow.addView(details, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView manual = new TextView(this);
        manual.setText("Portal manuell öffnen");
        manual.setTextSize(13);
        manual.setTextColor(BLUE);
        manual.setGravity(Gravity.END);
        manual.setMinHeight(dp(48));
        manual.setOnClickListener(v -> {
            if (web.getUrl() == null) web.loadUrl(MonitorService.PORTAL);
            showLogin(overlay.getVisibility() != View.VISIBLE);
        });
        LinearLayout.LayoutParams manualParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bottomRow.addView(manual, manualParams);
        body.addView(bottomRow);
        body.addView(logValue, matchWrap(dp(6)));

        // API-Log teilen: so kommt die gesammelte Ausbeute zum Auswerten
        // in den Chat, ohne dass jemand sie vom Gerät kratzen muss.
        Button export = new Button(this);
        export.setText("API-Log teilen");
        export.setTextSize(15);
        export.setTextColor(BLUE);
        export.setAllCaps(false);
        export.setStateListAnimator(null);
        export.setBackground(new RippleDrawable(ColorStateList.valueOf(0x223B3663),
                rounded(CARD, 16, true), null));
        pressFeedback(export);
        export.setOnClickListener(v -> shareApiLog());
        body.addView(export, matchWrap(dp(8)));

        worker = new Thread(this::loop);
        worker.start();
    }

    private void startLogin() {
        String num = numField.getText().toString().trim();
        String pw = pwField.getText().toString();
        if (num.isEmpty() || pw.isEmpty()) {
            Toast.makeText(this, "Rufnummer und Passwort eingeben", Toast.LENGTH_SHORT).show();
            return;
        }
        loginNum = num;
        loginPw = pw;
        // Das Passwort lebt nur in loginPw (Speicher) - das Feld wird sofort geleert.
        pwField.setText("");
        loginSteps = 0;
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(pwField.getWindowToken(), 0);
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
        pwField.setText("");
        loginCard.setVisibility(View.GONE);
        loggedInRow.setVisibility(View.VISIBLE);
        prefs.edit().putBoolean("loggedIn", true).apply();
        setStatus("Schritt 3 von 3 · Alles automatisch – du musst nichts tun. Unter 1 GB wird das kostenlose +1 GB gebucht.");
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(pwField.getWindowToken(), 0);
    }

    private void setStatus(String s) {
        statusValue.setText(s);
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
        int tick = 0;
        while (running) {
            if (!visible) {
                try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
                continue;
            }
            // Speedtest spart Daten: nur jede 4. Runde (~2 Min), Upload jede 8. (~4 Min).
            // Jede Messung laedt 1 MB - das war vorher viel zu oft.
            boolean noSpeed = prefs.getBoolean("noSpeedTest", false);
            int round = tick++;
            boolean speedRound = !noSpeed && round % 4 == 0;
            long ping = noSpeed ? -1 : measurePing();
            double mbps = speedRound ? measureSpeed() : -1;
            double up = speedRound && round % 8 == 0 ? measureUpload() : -1;
            if (mbps >= 0) {
                speeds.addLast(mbps);
                if (speeds.size() > 3) speeds.removeFirst();
            }
            Double[] a = speeds.toArray(new Double[0]);
            Arrays.sort(a);
            double med = a.length == 0 ? -1 : a[a.length / 2];
            long rx = TrafficStats.getMobileRxBytes();
            long tx = TrafficStats.getMobileTxBytes();
            double gb = ((rx < 0 ? 0 : rx) + (tx < 0 ? 0 : tx)) / 1073741824.0;
            final double shownMed = med;
            final long shownPing = ping;
            final double shownUp = up;
            final double shownGb = gb;
            runOnUiThread(() -> {
                downValue.setText(shownMed < 0 ? "…" : String.format(Locale.GERMANY, "%.2f", shownMed));
                // Zwischen den Messungen die alten Werte stehen lassen statt "…".
                if (shownUp >= 0) upValue.setText(String.format(Locale.GERMANY, "%.2f", shownUp));
                if (shownPing >= 0) pingValue.setText(shownPing + " ms");
                trafficValue.setText(String.format(Locale.GERMANY, "%.2f GB seit Neustart", shownGb));
                // Restvolumen und Verlauf live nachziehen, während die App offen ist.
                showRest(prefs.getString("rest", null));
                chart.setHistory(prefs.getString("restHistory", ""));
                showLastCheck();
            });
            try { Thread.sleep(30000); } catch (InterruptedException e) { return; }
        }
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
        boolean on = autoBox.isChecked();
        autoChip.setText(on ? "AUTO · AN" : "AUTO · AUS");
        autoChip.setTextColor(on ? BLUE : Color.WHITE);
        autoChip.setBackground(rounded(on ? ORANGE : 0x33FFFFFF, 100, false));
    }

    private void showLogin(boolean show) {
        // Solange die Website offen ist, unsere eigene Anmeldekarte ausblenden - zwei Logins nebeneinander verwirren.
        loginCard.setVisibility(show || prefs.getBoolean("loggedIn", false) ? View.GONE : View.VISIBLE);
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
        refreshNotificationAccess();
        // Der Einstellungs-Dialog kann "auto" umgestellt haben - Schalter nachziehen.
        if (autoBox != null && autoBox.isChecked() != prefs.getBoolean("auto", true)) {
            autoBox.setChecked(prefs.getBoolean("auto", true));
        }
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
        // Letzter abgefangener API-Aufruf (Kandidat fürs Nachbuchen per API).
        String cap = prefs.getString("captured", null);
        try {
            org.json.JSONObject o = cap == null ? null : new org.json.JSONObject(cap);
            captureValue.setText(o == null ? "" :
                    "API: " + o.optString("m") + " " + o.optString("u"));
        } catch (Exception e) {
            captureValue.setText("");
        }
        if (statusValue.getText().length() == 0) {
            setStatus("Unter 1 GB wird das kostenlose +1 GB automatisch gebucht.");
        }
        if (prefs.getBoolean("loggedIn", false)) {
            loginCard.setVisibility(View.GONE);
            loggedInRow.setVisibility(View.VISIBLE);
        } else {
            // Auch wieder anzeigen, wenn die Sitzung im Portal abgelaufen ist.
            loginCard.setVisibility(View.VISIBLE);
            loggedInRow.setVisibility(View.GONE);
        }
        logValue.setText(prefs.getString("last", ""));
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

    // Einstellungen: alles, was die App kann, in einem Dialog -
    // Allgemein und Erweitert, jeder Schalter wirkt sofort.
    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(8));

        addSection(box, "Allgemein");
        addSetting(box, "auto", "Automatisch prüfen & nachbuchen", true);
        addSetting(box, "fastCheck", "Schneller prüfen (alle 5 Min statt 15)", false);
        addSetting(box, "noSpeedTest", "Speedtest sparen (weniger Daten)", false);

        addSection(box, "Erweitert");
        addSetting(box, "apiRest", "Volumen zusätzlich direkt aus der API lesen", true);
        addSetting(box, "recorder", "API-Mitschreiber aktiv (für die Auswertung)", true);
        addSetting(box, "notifAction", "Knopf „Jetzt prüfen\" in der Benachrichtigung", true);

        addSection(box, "Werkzeuge");
        box.addView(settingButton("API-Log teilen", this::shareApiLog));
        box.addView(settingButton("API-Log löschen", this::deleteApiLog));
        box.addView(settingButton("Log leeren", () ->
                prefs.edit().putString("history", "").putString("last", "").apply()));
        box.addView(settingButton("Neu anmelden", () -> {
            prefs.edit().putBoolean("loggedIn", false).apply();
            loginCard.setVisibility(View.VISIBLE);
            loggedInRow.setVisibility(View.GONE);
            Toast.makeText(this, "Anmeldefelder sind wieder da", Toast.LENGTH_SHORT).show();
        }));

        // Eigener Dialog statt Standard-AlertDialog: runde Karte unten,
        // scrollbar, mit Marken-Schaltern - fühlt sich wie Teil der App an.
        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(20), dp(16), dp(20), dp(20));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(24));
        sheet.setBackground(bg);

        TextView title = new TextView(this);
        title.setText("Einstellungen");
        title.setTextSize(20);
        title.setTextColor(INK);
        title.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        sheet.addView(title);

        android.widget.ScrollView sc = new android.widget.ScrollView(this);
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
        done.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                rounded(ORANGE, 16, false), null));
        pressFeedback(done);
        done.setOnClickListener(v -> d.dismiss());
        sheet.addView(done, matchWrap(dp(12)));

        d.setContentView(sheet);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
        }
        d.show();
    }

    private void addSection(LinearLayout box, String title) {
        TextView t = label(title.toUpperCase(), ORANGE);
        t.setPadding(0, dp(12), 0, dp(2));
        box.addView(t);
    }

    private Button settingButton(String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(15);
        b.setTextColor(BLUE);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x223B3663),
                rounded(CARD, 16, true), null));
        pressFeedback(b);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private void addSetting(LinearLayout box, String key, String label) {
        addSetting(box, key, label, false);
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

    // Zeigt, wann zuletzt geprüft wurde (und wie frisch das ist) plus die letzte
    // Meldung des Dienstes - damit man das Ergebnis ohne Toast sieht.
    private void showLastCheck() {
        long t = prefs.getLong("lastCheck", 0);
        if (t == 0) {
            checkValue.setText("");
            return;
        }
        long min = Math.max(0, (System.currentTimeMillis() - t) / 60000);
        String age = min == 0 ? "gerade eben" : "vor " + min + " Min.";
        String last = prefs.getString("last", "").replaceFirst("^\\d{2}:\\d{2}:\\d{2}\\s+", "");
        if (last.length() > 90) last = last.substring(0, 90) + "…";
        checkValue.setText("Letzte Prüfung: "
                + new java.text.SimpleDateFormat("HH:mm", Locale.GERMANY).format(new java.util.Date(t))
                + " (" + age + ")" + (last.isEmpty() ? "" : " · " + last));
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
