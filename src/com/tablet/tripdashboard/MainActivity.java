package com.tablet.tripdashboard;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight on-demand Trip Dashboard optimized for landscape car tablet use.
 * Clean single-bar header, collapsible fuel/export drawer, airy trip rail,
 * 4 non-wrapping hero tiles, 2x2 metric grid, and route preview with replay.
 */
public class MainActivity extends Activity {

    private static final int REQ_STORAGE = 101;
    private static final String SHARED_FOLDER_NAME = "GPSLogger";
    private static final String PREFS_NAME = "trip_dashboard_prefs";
    private static final String KEY_MILEAGE = "mileage_kmpl";
    private static final String KEY_DIESEL_PRICE = "diesel_price_inr";
    private static final String KEY_PRICE_UPDATED = "diesel_price_updated";
    private static final String KEY_DARK_MODE = "dark_mode";
    private static final double DEFAULT_MILEAGE_KMPL = 22.0;
    private static final double DEFAULT_DIESEL_INR = 95.20;

    private enum DateFilter {
        ALL("All"), TODAY("Today"), WEEK("7d"), MONTH("30d");
        final String label;
        DateFilter(String label) { this.label = label; }
    }

    private enum AppScreen {
        CAR_STATS("Car Stats"), TRIPS("Trips");
        final String label;
        AppScreen(String label) { this.label = label; }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ObdClient obdClient = new ObdClient();

    private SharedPreferences prefs;
    private Button analyzeBtn;
    private Button obdBtn;
    private Button fuelChipBtn;
    private Button fetchPriceBtn;
    private Button refreshLocBtn;
    private Button exportBtn;
    private LinearLayout fuelDrawer;
    private EditText mileageInput;
    private EditText dieselPriceInput;
    private TextView statusText;
    private TextView cacheInfoText;

    private LinearLayout tripListContainer;
    private TextView detailTitleText;
    private TextView detailSubText;

    // 4 Hero KPI tiles
    private TextView heroDistVal, heroDurVal, heroSpdVal, heroCostVal;

    // Driving mix + 2x2 metric grid
    private LinearLayout drivingBarContainer;
    private TextView drivingLegendText, mixPerKmText;
    private TextView gridMovVal, gridIdleSub;
    private TextView gridFuelVal, gridRateSub;
    private TextView gridStopsVal, gridMaxStopSub;
    private TextView gridAltVal, gridGpsSub;

    // Route + Replay
    private RoutePreviewView routePreviewView;
    private Button playReplayBtn;
    private SeekBar replaySeekBar;
    private TextView replayReadoutText;
    private boolean isPlayingReplay = false;
    private final Runnable replayTick = new Runnable() {
        @Override
        public void run() {
            if (!isPlayingReplay || selectedTrip == null || selectedTrip.routeLatLon == null) return;
            int total = selectedTrip.routeLatLon.length / 2;
            if (total <= 1) {
                stopReplay();
                return;
            }
            int next = replaySeekBar.getProgress() + 1;
            if (next >= total) {
                stopReplay();
                return;
            }
            replaySeekBar.setProgress(next);
            mainHandler.postDelayed(this, 120);
        }
    };

    private final Map<DateFilter, Button> filterButtons = new HashMap<>();
    private final Map<AppScreen, Button> screenButtons = new HashMap<>();
    private LinearLayout carStatsPane;
    private LinearLayout tripsBodyPane;

    // Car Stats screen views
    private TextView stDistVal, stDistSub, stSpdVal, stSpdSub, stTimeVal, stTimeSub, stCostVal, stCostSub;
    private TextView stBadgeText, stStopsAvgText, stMixLegendText;
    private LinearLayout stMixBarContainer, stTodContainer, stRecordsGrid;

    // Auto-hidden OBD live panel on Car Stats
    private LinearLayout obdPanel;
    private TextView obdFuelVal, obdFuelSub, obdHealthVal, obdHealthSub, obdRpmVal, obdRpmSub, obdBoostVal, obdBoostSub;
    private ObdClient.ObdSnapshot lastObdSnapshot = new ObdClient.ObdSnapshot();

    private TripParser.DashboardSummary lastSummary;
    private TripParser.TripStats selectedTrip;
    private DateFilter activeFilter = DateFilter.ALL;
    private AppScreen activeScreen = AppScreen.CAR_STATS;
    private boolean suppressWatcher = false;
    private boolean isDarkMode = true;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        isDarkMode = prefs.getBoolean(KEY_DARK_MODE, true);
        buildUi();
        loadPersistedCache();
        ensureLoggerRunningIfPluggedIn();
    }

    private void ensureLoggerRunningIfPluggedIn() {
        if (TripLoggerService.isLogging()) return;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int plugged = bat != null ? bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) : 0;
        if (plugged != 0) {
            Intent svc = new Intent(this, TripLoggerService.class);
            svc.setAction(TripLoggerService.ACTION_START);
            startForegroundService(svc);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopReplay();
        obdClient.disconnect();
        executor.shutdownNow();
    }

    private void loadPersistedCache() {
        executor.execute(() -> {
            TripParser.DashboardSummary cached = TripCache.load(this);
            if (cached != null && !cached.trips.isEmpty()) {
                if (cached.parserVersion < TripCache.PARSER_VERSION && hasStoragePermissions()) {
                    Map<String, TripParser.TripStats> prevMeta = new HashMap<>();
                    for (TripParser.TripStats t : cached.trips) {
                        prevMeta.put(t.fileName, t);
                    }
                    File primaryDir = new File(Environment.getExternalStorageDirectory(), SHARED_FOLDER_NAME);
                    File legacyDir = new File(Environment.getExternalStorageDirectory(),
                            "Android/data/com.mendhak.gpslogger/files");
                    TripParser.DashboardSummary reparsed = TripParser.parseDirectories(
                            new HashMap<>(), getMileageKmpl(), getDieselPriceInr(), primaryDir, legacyDir);
                    for (TripParser.TripStats t : reparsed.trips) {
                        TripParser.TripStats old = prevMeta.get(t.fileName);
                        if (old != null) {
                            t.customName = old.customName;
                            t.startPlace = old.startPlace;
                            t.endPlace = old.endPlace;
                            if (old.mileageKmpl > 0) t.mileageKmpl = old.mileageKmpl;
                            if (old.dieselPriceInr > 0) t.dieselPriceInr = old.dieselPriceInr;
                        }
                    }
                    if (!reparsed.trips.isEmpty()) {
                        TripCache.save(this, reparsed);
                        cached = reparsed;
                    }
                }
                final TripParser.DashboardSummary finalCached = cached;
                mainHandler.post(() -> {
                    lastSummary = finalCached;
                    selectedTrip = finalCached.trips.get(0);
                    statusText.setText(String.format(Locale.US, "%d saved trips", finalCached.trips.size()));
                    refreshCostDisplay();
                });
            }
        });
    }

    private String cBg() { return isDarkMode ? "#0F131A" : "#F1F5F9"; }
    private String cCard() { return isDarkMode ? "#171D26" : "#FFFFFF"; }
    private String cSubCard() { return isDarkMode ? "#11161E" : "#F8FAFC"; }
    private String cBorder() { return isDarkMode ? "#25303E" : "#CBD5E1"; }
    private int cText() { return isDarkMode ? Color.WHITE : Color.parseColor("#0F172A"); }
    private int cMuted() { return Color.parseColor(isDarkMode ? "#8A93A2" : "#64748B"); }
    private String cAccent() { return isDarkMode ? "#00E5FF" : "#0284C7"; }
    private int cAccentText() { return isDarkMode ? Color.parseColor("#0B0D10") : Color.WHITE; }
    private String cBtnBg() { return isDarkMode ? "#242D3A" : "#E2E8F0"; }

    private void toggleDarkMode() {
        isDarkMode = !isDarkMode;
        prefs.edit().putBoolean(KEY_DARK_MODE, isDarkMode).apply();
        String prevStatus = statusText != null ? statusText.getText().toString() : "Ready";
        buildUi();
        statusText.setText(prevStatus);
        if (lastSummary != null && !lastSummary.trips.isEmpty()) {
            refreshCostDisplay();
        }
    }

    private void buildUi() {
        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        boolean wideLandscape = screenWidthDp >= 720;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor(cBg()));
        root.setPadding(dp(12), dp(8), dp(12), dp(8));

        // 1. SINGLE SLIM HEADER BAR
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(7), dp(12), dp(7));
        topBar.setBackground(makeBorderedBg(cCard(), cBorder(), 10));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(0, 0, dp(10), 0);

        TextView title = new TextView(this);
        title.setText("Trip Dashboard");
        title.setTextColor(cText());
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        statusText = new TextView(this);
        statusText.setText("Ready — /sdcard/GPSLogger");
        statusText.setTextColor(cMuted());
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        statusText.setSingleLine(true);
        titleCol.addView(statusText);
        topBar.addView(titleCol);

        // Screen Switcher Pill: Car Stats | Trips
        LinearLayout screenPill = new LinearLayout(this);
        screenPill.setOrientation(LinearLayout.HORIZONTAL);
        screenPill.setPadding(dp(3), dp(3), dp(3), dp(3));
        screenPill.setBackground(makeBorderedBg(cSubCard(), cBorder(), 8));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.rightMargin = dp(8);
        screenPill.setLayoutParams(spLp);
        screenButtons.clear();
        for (AppScreen scr : AppScreen.values()) {
            Button b = new Button(this);
            b.setText(scr.label);
            b.setAllCaps(false);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setPadding(dp(10), dp(4), dp(10), dp(4));
            b.setMinimumHeight(0);
            b.setMinHeight(0);
            b.setMinimumWidth(0);
            b.setMinWidth(0);
            b.setOnClickListener(v -> {
                activeScreen = scr;
                updateScreenButtonStyles();
            });
            screenButtons.put(scr, b);
            screenPill.addView(b);
        }
        topBar.addView(screenPill);

        // Segmented Date Filter Pill
        LinearLayout filterPill = new LinearLayout(this);
        filterPill.setOrientation(LinearLayout.HORIZONTAL);
        filterPill.setPadding(dp(3), dp(3), dp(3), dp(3));
        filterPill.setBackground(makeBorderedBg(cSubCard(), cBorder(), 8));
        filterButtons.clear();
        for (DateFilter df : DateFilter.values()) {
            Button b = new Button(this);
            b.setText(df.label);
            b.setAllCaps(false);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setPadding(dp(10), dp(4), dp(10), dp(4));
            b.setMinimumHeight(0);
            b.setMinHeight(0);
            b.setMinimumWidth(0);
            b.setMinWidth(0);
            b.setOnClickListener(v -> {
                activeFilter = df;
                updateFilterButtonStyles();
                refreshCostDisplay();
            });
            filterButtons.put(df, b);
            filterPill.addView(b);
        }
        updateFilterButtonStyles();
        topBar.addView(filterPill);

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
        topBar.addView(spacer);

        Button themeBtn = makeSmallButton(isDarkMode ? "☀ Light" : "🌙 Dark", cSubCard(), cText());
        themeBtn.setBackground(makeBorderedBg(cSubCard(), cBorder(), 8));
        themeBtn.setOnClickListener(v -> toggleDarkMode());
        topBar.addView(themeBtn);

        obdBtn = makeSmallButton(lastObdSnapshot.connected ? "OBD • Live" : "OBD",
                lastObdSnapshot.connected ? (isDarkMode ? "#132921" : "#DCFCE7") : cSubCard(),
                lastObdSnapshot.connected ? Color.parseColor(isDarkMode ? "#69F0AE" : "#16A34A") : cText());
        obdBtn.setBackground(makeBorderedBg(
                lastObdSnapshot.connected ? (isDarkMode ? "#132921" : "#DCFCE7") : cSubCard(),
                lastObdSnapshot.connected ? (isDarkMode ? "#69F0AE" : "#16A34A") : cBorder(), 8));
        obdBtn.setOnClickListener(v -> toggleObdConnection());
        topBar.addView(obdBtn);

        fuelChipBtn = makeSmallButton(formatFuelChip(), cSubCard(), cText());
        fuelChipBtn.setBackground(makeBorderedBg(cSubCard(), cBorder(), 8));
        fuelChipBtn.setOnClickListener(v -> {
            int vis = fuelDrawer.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE;
            fuelDrawer.setVisibility(vis);
        });
        topBar.addView(fuelChipBtn);

        analyzeBtn = new Button(this);
        analyzeBtn.setText("Analyze Trips");
        analyzeBtn.setAllCaps(false);
        analyzeBtn.setTextColor(cAccentText());
        analyzeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        analyzeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        analyzeBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        analyzeBtn.setMinimumHeight(0);
        analyzeBtn.setMinHeight(0);
        analyzeBtn.setBackground(makeRoundedBg(cAccent(), 8));
        LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        abLp.leftMargin = dp(8);
        analyzeBtn.setLayoutParams(abLp);
        analyzeBtn.setOnClickListener(v -> onAnalyzeClicked());
        topBar.addView(analyzeBtn);

        root.addView(topBar);

        // Collapsible Fuel & Export Drawer (hidden by default)
        fuelDrawer = new LinearLayout(this);
        fuelDrawer.setOrientation(LinearLayout.HORIZONTAL);
        fuelDrawer.setGravity(Gravity.CENTER_VERTICAL);
        fuelDrawer.setPadding(dp(12), dp(6), dp(12), dp(6));
        fuelDrawer.setBackground(makeBorderedBg(cCard(), cBorder(), 10));
        LinearLayout.LayoutParams fdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fdLp.topMargin = dp(6);
        fuelDrawer.setLayoutParams(fdLp);
        fuelDrawer.setVisibility(View.GONE);

        fuelDrawer.addView(makeLabel("Mileage (km/L):"));
        mileageInput = makeNumericInput(String.format(Locale.US, "%.1f", getMileageKmpl()));
        fuelDrawer.addView(mileageInput);

        fuelDrawer.addView(makeLabel("   Diesel (₹/L):"));
        dieselPriceInput = makeNumericInput(String.format(Locale.US, "%.2f", getDieselPriceInr()));
        fuelDrawer.addView(dieselPriceInput);

        fetchPriceBtn = makeSmallButton("Fetch Delhi Price", cBtnBg(), cText());
        fetchPriceBtn.setOnClickListener(v -> fetchDelhiDieselPrice());
        fuelDrawer.addView(fetchPriceBtn);

        cacheInfoText = new TextView(this);
        cacheInfoText.setText("  " + prefs.getString(KEY_PRICE_UPDATED, "Cached"));
        cacheInfoText.setTextColor(cMuted());
        cacheInfoText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        cacheInfoText.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        fuelDrawer.addView(cacheInfoText);

        exportBtn = makeSmallButton("Export CSV", cBtnBg(), cText());
        exportBtn.setOnClickListener(v -> exportSummaryCsv());
        fuelDrawer.addView(exportBtn);

        refreshLocBtn = makeSmallButton("Refresh Location", cBtnBg(), cText());
        refreshLocBtn.setOnClickListener(v -> onRefreshLocationClicked());
        fuelDrawer.addView(refreshLocBtn);

        TextWatcher fuelWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (!suppressWatcher) {
                    saveFuelPrefs();
                    fuelChipBtn.setText(formatFuelChip());
                }
            }
        };
        mileageInput.addTextChangedListener(fuelWatcher);
        dieselPriceInput.addTextChangedListener(fuelWatcher);

        root.addView(fuelDrawer);

        // 2A. CAR STATS HOME SCREEN
        carStatsPane = buildCarStatsPane(wideLandscape);
        root.addView(carStatsPane);

        // 2B. TRIPS MASTER-DETAIL BODY
        LinearLayout body = new LinearLayout(this);
        tripsBodyPane = body;
        body.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bodyLp.topMargin = dp(8);
        body.setLayoutParams(bodyLp);

        // Left Rail: Airy Trip List
        LinearLayout listCard = makeCard();
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, wideLandscape ? 0.85f : 1f);
        leftLp.rightMargin = dp(8);
        listCard.setLayoutParams(leftLp);
        listCard.addView(makeSectionHeader("RECENT TRIPS"));

        ScrollView listScroll = new ScrollView(this);
        LinearLayout.LayoutParams lsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        lsLp.topMargin = dp(6);
        listScroll.setLayoutParams(lsLp);

        tripListContainer = new LinearLayout(this);
        tripListContainer.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(tripListContainer);
        listCard.addView(listScroll);
        body.addView(listCard);

        // Right Workspace: Selected Trip Detail
        LinearLayout detailWorkspace = makeCard();
        detailWorkspace.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, wideLandscape ? 2.15f : 1.35f));

        // Trip Header + Rename / Delete / Trip Card
        LinearLayout hdrRow = new LinearLayout(this);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout hdrTextCol = new LinearLayout(this);
        hdrTextCol.setOrientation(LinearLayout.VERTICAL);
        hdrTextCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        detailTitleText = new TextView(this);
        detailTitleText.setText("Select a trip");
        detailTitleText.setTextColor(cText());
        detailTitleText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        detailTitleText.setTypeface(Typeface.DEFAULT_BOLD);
        detailTitleText.setSingleLine(true);
        detailTitleText.setEllipsize(TextUtils.TruncateAt.END);
        hdrTextCol.addView(detailTitleText);

        detailSubText = new TextView(this);
        detailSubText.setText("Tap Analyze Trips to load recorded drives");
        detailSubText.setTextColor(cMuted());
        detailSubText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        detailSubText.setSingleLine(true);
        detailSubText.setEllipsize(TextUtils.TruncateAt.END);
        hdrTextCol.addView(detailSubText);
        hdrRow.addView(hdrTextCol);

        Button cardBtn = makeSmallButton("Trip Card", cBtnBg(), cText());
        cardBtn.setOnClickListener(v -> showShareableTripCard());
        hdrRow.addView(cardBtn);

        Button renameBtn = makeSmallButton("Rename", cBtnBg(), cText());
        renameBtn.setOnClickListener(v -> promptRenameSelectedTrip());
        hdrRow.addView(renameBtn);

        Button deleteBtn = makeSmallButton("Delete", isDarkMode ? "#3B2024" : "#FEE2E2",
                Color.parseColor(isDarkMode ? "#FF8A80" : "#DC2626"));
        deleteBtn.setOnClickListener(v -> confirmDeleteSelectedTrip());
        hdrRow.addView(deleteBtn);
        detailWorkspace.addView(hdrRow);

        // 4 Clean Hero KPI Tiles (Zero Wrapping)
        LinearLayout heroRow = new LinearLayout(this);
        heroRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams hrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hrLp.topMargin = dp(8);
        heroRow.setLayoutParams(hrLp);

        heroDistVal = addHeroTile(heroRow, "Distance", "0.0 km", cAccent(), false);
        heroDurVal = addHeroTile(heroRow, "Duration", "0m", isDarkMode ? "#FFFFFF" : "#0F172A", true);
        heroSpdVal = addHeroTile(heroRow, "Avg / Peak", "0 / 0 km/h", isDarkMode ? "#FFD740" : "#D97706", true);
        heroCostVal = addHeroTile(heroRow, "Est. Fuel Cost", "₹0", isDarkMode ? "#69F0AE" : "#16A34A", true);
        detailWorkspace.addView(heroRow);

        // Bottom Split: Left (Driving Mix + 2x2 Grid) | Right (Route + Replay + Maps)
        LinearLayout splitRow = new LinearLayout(this);
        splitRow.setOrientation(wideLandscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        srLp.topMargin = dp(8);
        splitRow.setLayoutParams(srLp);

        // Bottom Left: Driving Mix + 2x2 Metric Grid
        LinearLayout metricsCol = new LinearLayout(this);
        metricsCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mcLp = new LinearLayout.LayoutParams(
                wideLandscape ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                wideLandscape ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
                wideLandscape ? 1f : 0f);
        if (wideLandscape) mcLp.rightMargin = dp(8);
        metricsCol.setLayoutParams(mcLp);

        // Driving Mix Card
        LinearLayout mixCard = new LinearLayout(this);
        mixCard.setOrientation(LinearLayout.VERTICAL);
        mixCard.setPadding(dp(10), dp(8), dp(10), dp(8));
        mixCard.setBackground(makeBorderedBg(cSubCard(), cBorder(), 8));

        LinearLayout mixHdr = new LinearLayout(this);
        mixHdr.setOrientation(LinearLayout.HORIZONTAL);
        TextView mixLbl = makeLabel("Driving Mix");
        mixLbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mixHdr.addView(mixLbl);

        mixPerKmText = new TextView(this);
        mixPerKmText.setText("₹0.00/km");
        mixPerKmText.setTextColor(cText());
        mixPerKmText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        mixPerKmText.setTypeface(Typeface.DEFAULT_BOLD);
        mixHdr.addView(mixPerKmText);
        mixCard.addView(mixHdr);

        drivingBarContainer = new LinearLayout(this);
        drivingBarContainer.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams dbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        dbLp.topMargin = dp(6);
        drivingBarContainer.setLayoutParams(dbLp);
        drivingBarContainer.setBackground(makeRoundedBg(cBtnBg(), 4));
        mixCard.addView(drivingBarContainer);

        drivingLegendText = new TextView(this);
        drivingLegendText.setText("Idle 0% • City 0% • Cruise 0% • 80+ 0%");
        drivingLegendText.setTextColor(cMuted());
        drivingLegendText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlLp.topMargin = dp(5);
        drivingLegendText.setLayoutParams(dlLp);
        mixCard.addView(drivingLegendText);
        metricsCol.addView(mixCard);

        // 2x2 Metric Grid Row 1
        LinearLayout gridRow1 = new LinearLayout(this);
        gridRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams gr1Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        gr1Lp.topMargin = dp(6);
        gridRow1.setLayoutParams(gr1Lp);

        TextView[] gMov = addGridTile(gridRow1, "Moving Time", "0m", "Idle 0m", false);
        gridMovVal = gMov[0]; gridIdleSub = gMov[1];
        TextView[] gFuel = addGridTile(gridRow1, "Fuel Used", "0.00 L", "22.0 km/L", true);
        gridFuelVal = gFuel[0]; gridRateSub = gFuel[1];
        metricsCol.addView(gridRow1);

        // 2x2 Metric Grid Row 2
        LinearLayout gridRow2 = new LinearLayout(this);
        gridRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams gr2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        gr2Lp.topMargin = dp(6);
        gridRow2.setLayoutParams(gr2Lp);

        TextView[] gStp = addGridTile(gridRow2, "Stops (≥15s)", "0", "Max 0s", false);
        gridStopsVal = gStp[0]; gridMaxStopSub = gStp[1];
        TextView[] gAlt = addGridTile(gridRow2, "Eco Score", "0 / 100", "B:0 A:0 T:0", true);
        gridAltVal = gAlt[0]; gridGpsSub = gAlt[1];
        metricsCol.addView(gridRow2);

        splitRow.addView(metricsCol);

        // Bottom Right: Clean Route Preview + Replay + Open in Maps
        LinearLayout routeCol = new LinearLayout(this);
        routeCol.setOrientation(LinearLayout.VERTICAL);
        routeCol.setPadding(dp(10), dp(8), dp(10), dp(8));
        routeCol.setBackground(makeBorderedBg(cSubCard(), cBorder(), 8));
        routeCol.setLayoutParams(new LinearLayout.LayoutParams(
                wideLandscape ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1f));

        LinearLayout routeHdr = new LinearLayout(this);
        routeHdr.setOrientation(LinearLayout.HORIZONTAL);
        TextView rLbl = makeSectionHeader("ROUTE");
        rLbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        routeHdr.addView(rLbl);

        TextView rLeg = new TextView(this);
        rLeg.setText("● <5  ● <40  ● <80  ● 80+");
        rLeg.setTextColor(cMuted());
        rLeg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        routeHdr.addView(rLeg);
        routeCol.addView(routeHdr);

        routePreviewView = new RoutePreviewView(this);
        routePreviewView.setDarkMode(isDarkMode);
        LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        rpLp.topMargin = dp(5);
        routePreviewView.setLayoutParams(rpLp);
        routePreviewView.setOnClickListener(v -> openSelectedTripInGoogleMaps());
        routeCol.addView(routePreviewView);

        routeCol.addView(buildReplayControlsRow());

        Button mapsBtn = new Button(this);
        mapsBtn.setText("Open Route in Google Maps");
        mapsBtn.setAllCaps(false);
        mapsBtn.setTextColor(cAccentText());
        mapsBtn.setTypeface(Typeface.DEFAULT_BOLD);
        mapsBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        mapsBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        mapsBtn.setMinimumHeight(0);
        mapsBtn.setMinHeight(0);
        mapsBtn.setBackground(makeRoundedBg(cAccent(), 7));
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbLp.topMargin = dp(6);
        mapsBtn.setLayoutParams(mbLp);
        mapsBtn.setOnClickListener(v -> openSelectedTripInGoogleMaps());
        routeCol.addView(mapsBtn);

        splitRow.addView(routeCol);
        detailWorkspace.addView(splitRow);
        body.addView(detailWorkspace);

        root.addView(body);
        updateScreenButtonStyles();
        setContentView(root);
    }

    private void updateScreenButtonStyles() {
        for (Map.Entry<AppScreen, Button> entry : screenButtons.entrySet()) {
            boolean selected = entry.getKey() == activeScreen;
            entry.getValue().setBackground(makeRoundedBg(selected ? cAccent() : cSubCard(), 6));
            entry.getValue().setTextColor(selected ? cAccentText() : cMuted());
        }
        if (carStatsPane != null) {
            carStatsPane.setVisibility(activeScreen == AppScreen.CAR_STATS ? View.VISIBLE : View.GONE);
        }
        if (tripsBodyPane != null) {
            tripsBodyPane.setVisibility(activeScreen == AppScreen.TRIPS ? View.VISIBLE : View.GONE);
        }
    }

    private LinearLayout buildCarStatsPane(boolean wideLandscape) {
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        pLp.topMargin = dp(8);
        pane.setLayoutParams(pLp);

        // Top 4 Car KPI Cards
        LinearLayout kpiRow = new LinearLayout(this);
        kpiRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView[] d = addGridTile(kpiRow, "Total Distance", "0.0 km", "0 trips", false);
        stDistVal = d[0]; stDistSub = d[1];
        stDistVal.setTextColor(Color.parseColor(cAccent()));
        stDistVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);

        TextView[] s = addGridTile(kpiRow, "Car Avg Speed", "0.0 km/h", "Top 0 km/h", true);
        stSpdVal = s[0]; stSpdSub = s[1];
        stSpdVal.setTextColor(Color.parseColor(isDarkMode ? "#FFD740" : "#D97706"));
        stSpdVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);

        TextView[] t = addGridTile(kpiRow, "Time Behind Wheel", "0m", "Idle 0m", true);
        stTimeVal = t[0]; stTimeSub = t[1];
        stTimeVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);

        TextView[] c = addGridTile(kpiRow, "Total Fuel & Cost", "₹0", "0.00 L", true);
        stCostVal = c[0]; stCostSub = c[1];
        stCostVal.setTextColor(Color.parseColor(isDarkMode ? "#69F0AE" : "#16A34A"));
        stCostVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);

        for (int i = 0; i < kpiRow.getChildCount(); i++) {
            View child = kpiRow.getChildAt(i);
            child.setBackground(makeBorderedBg(cCard(), cBorder(), 10));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        }
        pane.addView(kpiRow);

        // Auto-hidden Live OBD Strip (visible ONLY when OBDII is connected)
        obdPanel = new LinearLayout(this);
        obdPanel.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams opLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        opLp.topMargin = dp(8);
        obdPanel.setLayoutParams(opLp);

        TextView[] o1 = addGridTile(obdPanel, "True Fuel (OBD)", "-- km/L", "Idle 0.00 L", false);
        obdFuelVal = o1[0]; obdFuelSub = o1[1];
        obdFuelVal.setTextColor(Color.parseColor(isDarkMode ? "#69F0AE" : "#16A34A"));

        TextView[] o2 = addGridTile(obdPanel, "Battery & Coolant", "-- V", "Coolant --°C", true);
        obdHealthVal = o2[0]; obdHealthSub = o2[1];

        TextView[] o3 = addGridTile(obdPanel, "RPM & Eco Zone", "0 RPM", "Max 0 • Eco 0%", true);
        obdRpmVal = o3[0]; obdRpmSub = o3[1];

        TextView[] o4 = addGridTile(obdPanel, "Turbo Boost & Load", "0 kPa", "Load 0% • Peak 0", true);
        obdBoostVal = o4[0]; obdBoostSub = o4[1];

        for (int i = 0; i < obdPanel.getChildCount(); i++) {
            View child = obdPanel.getChildAt(i);
            child.setBackground(makeBorderedBg(cCard(), cBorder(), 10));
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) child.getLayoutParams();
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
        }
        obdPanel.setVisibility(lastObdSnapshot.connected ? View.VISIBLE : View.GONE);
        pane.addView(obdPanel);

        // Bottom 2 Columns: Driving Habits (Left) + Personal Records 2x3 (Right)
        LinearLayout bottomRow = new LinearLayout(this);
        bottomRow.setOrientation(wideLandscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout.LayoutParams brLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        brLp.topMargin = dp(8);
        bottomRow.setLayoutParams(brLp);

        // Left: Driving Habits
        LinearLayout habitsCard = makeCard();
        LinearLayout.LayoutParams hcLp = new LinearLayout.LayoutParams(
                wideLandscape ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                wideLandscape ? ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT,
                wideLandscape ? 0.95f : 0f);
        if (wideLandscape) hcLp.rightMargin = dp(8);
        habitsCard.setLayoutParams(hcLp);

        LinearLayout habitsHdr = new LinearLayout(this);
        habitsHdr.setOrientation(LinearLayout.HORIZONTAL);
        habitsHdr.setGravity(Gravity.CENTER_VERTICAL);
        TextView hLbl = makeSectionHeader("DRIVING HABITS");
        hLbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        habitsHdr.addView(hLbl);

        stBadgeText = new TextView(this);
        stBadgeText.setText("No Data");
        stBadgeText.setTextColor(Color.parseColor(cAccent()));
        stBadgeText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        stBadgeText.setTypeface(Typeface.DEFAULT_BOLD);
        stBadgeText.setPadding(dp(8), dp(3), dp(8), dp(3));
        stBadgeText.setBackground(makeBorderedBg(cSubCard(), cBorder(), 10));
        habitsHdr.addView(stBadgeText);
        habitsCard.addView(habitsHdr);

        LinearLayout mixBox = new LinearLayout(this);
        mixBox.setOrientation(LinearLayout.VERTICAL);
        mixBox.setPadding(dp(10), dp(8), dp(10), dp(8));
        mixBox.setBackground(makeBorderedBg(cSubCard(), cBorder(), 8));
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbLp.topMargin = dp(8);
        mixBox.setLayoutParams(mbLp);

        LinearLayout mixTop = new LinearLayout(this);
        mixTop.setOrientation(LinearLayout.HORIZONTAL);
        TextView mixTitle = makeLabel("Overall Speed Mix");
        mixTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mixTop.addView(mixTitle);

        stStopsAvgText = new TextView(this);
        stStopsAvgText.setText("0.0 stops/trip");
        stStopsAvgText.setTextColor(cText());
        stStopsAvgText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        stStopsAvgText.setTypeface(Typeface.DEFAULT_BOLD);
        mixTop.addView(stStopsAvgText);
        mixBox.addView(mixTop);

        stMixBarContainer = new LinearLayout(this);
        stMixBarContainer.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams smbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(9));
        smbLp.topMargin = dp(6);
        stMixBarContainer.setLayoutParams(smbLp);
        stMixBarContainer.setBackground(makeRoundedBg(cBtnBg(), 4));
        mixBox.addView(stMixBarContainer);

        stMixLegendText = new TextView(this);
        stMixLegendText.setText("Idle 0% • City 0% • Cruise 0% • 80+ 0%");
        stMixLegendText.setTextColor(cMuted());
        stMixLegendText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        LinearLayout.LayoutParams smlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        smlLp.topMargin = dp(5);
        stMixLegendText.setLayoutParams(smlLp);
        mixBox.addView(stMixLegendText);
        habitsCard.addView(mixBox);

        TextView todTitle = makeLabel("When You Drive Most");
        LinearLayout.LayoutParams ttLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ttLp.topMargin = dp(10);
        todTitle.setLayoutParams(ttLp);
        habitsCard.addView(todTitle);

        stTodContainer = new LinearLayout(this);
        stTodContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        tcLp.topMargin = dp(6);
        stTodContainer.setLayoutParams(tcLp);
        habitsCard.addView(stTodContainer);

        bottomRow.addView(habitsCard);

        // Right: Personal Records 2x3 Grid
        LinearLayout recordsCard = makeCard();
        recordsCard.setLayoutParams(new LinearLayout.LayoutParams(
                wideLandscape ? 0 : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                1.25f));

        LinearLayout recHdr = new LinearLayout(this);
        recHdr.setOrientation(LinearLayout.HORIZONTAL);
        TextView recLbl = makeSectionHeader("PERSONAL RECORDS & EXTREMES");
        recLbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        recHdr.addView(recLbl);
        TextView recHint = makeLabel("Tap card → inspect trip");
        recHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        recHdr.addView(recHint);
        recordsCard.addView(recHdr);

        stRecordsGrid = new LinearLayout(this);
        stRecordsGrid.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        rgLp.topMargin = dp(8);
        stRecordsGrid.setLayoutParams(rgLp);
        recordsCard.addView(stRecordsGrid);

        bottomRow.addView(recordsCard);
        pane.addView(bottomRow);
        return pane;
    }

    private TextView addHeroTile(LinearLayout parent, String label, String initial, String accentHex, boolean leftMargin) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(10), dp(7), dp(10), dp(7));
        tile.setBackground(makeBorderedBg(cSubCard(), cBorder(), 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (leftMargin) lp.leftMargin = dp(6);
        tile.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(cMuted());
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        lbl.setSingleLine(true);
        tile.addView(lbl);

        TextView val = new TextView(this);
        val.setText(initial);
        val.setTextColor(Color.parseColor(accentHex));
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setSingleLine(true);
        tile.addView(val);

        parent.addView(tile);
        return val;
    }

    private TextView[] addGridTile(LinearLayout parent, String label, String valInit, String subInit, boolean leftMargin) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_VERTICAL);
        tile.setPadding(dp(10), dp(7), dp(10), dp(7));
        tile.setBackground(makeBorderedBg(cSubCard(), cBorder(), 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        if (leftMargin) lp.leftMargin = dp(6);
        tile.setLayoutParams(lp);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(cMuted());
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        lbl.setSingleLine(true);
        tile.addView(lbl);

        TextView val = new TextView(this);
        val.setText(valInit);
        val.setTextColor(cText());
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setSingleLine(true);
        tile.addView(val);

        TextView sub = new TextView(this);
        sub.setText(subInit);
        sub.setTextColor(cMuted());
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        tile.addView(sub);

        parent.addView(tile);
        return new TextView[]{val, sub};
    }

    private LinearLayout buildReplayControlsRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(5);
        row.setLayoutParams(lp);

        playReplayBtn = makeSmallButton("▶ Play", cBtnBg(), Color.parseColor(cAccent()));
        LinearLayout.LayoutParams pbLp = (LinearLayout.LayoutParams) playReplayBtn.getLayoutParams();
        pbLp.leftMargin = 0;
        playReplayBtn.setOnClickListener(v -> toggleReplay());
        row.addView(playReplayBtn);

        replaySeekBar = new SeekBar(this);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sbLp.leftMargin = dp(4);
        sbLp.rightMargin = dp(4);
        replaySeekBar.setLayoutParams(sbLp);
        replaySeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (selectedTrip == null || selectedTrip.routeLatLon == null) return;
                int total = selectedTrip.routeLatLon.length / 2;
                if (total <= 0) return;
                routePreviewView.setScrubIndex(progress);
                float spd = (selectedTrip.routeSpeedsKmh != null && progress < selectedTrip.routeSpeedsKmh.length)
                        ? selectedTrip.routeSpeedsKmh[progress] : 0f;
                replayReadoutText.setText(String.format(Locale.US, "%.0f km/h", spd));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { stopReplay(); }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        row.addView(replaySeekBar);

        replayReadoutText = new TextView(this);
        replayReadoutText.setText("0 km/h");
        replayReadoutText.setTextColor(cMuted());
        replayReadoutText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        row.addView(replayReadoutText);
        return row;
    }

    private void toggleReplay() {
        if (selectedTrip == null || selectedTrip.routeLatLon == null || selectedTrip.routeLatLon.length < 4) return;
        if (isPlayingReplay) {
            stopReplay();
            return;
        }
        int total = selectedTrip.routeLatLon.length / 2;
        if (replaySeekBar.getProgress() >= total - 1) {
            replaySeekBar.setProgress(0);
        }
        isPlayingReplay = true;
        playReplayBtn.setText("⏸ Pause");
        mainHandler.post(replayTick);
    }

    private void stopReplay() {
        isPlayingReplay = false;
        mainHandler.removeCallbacks(replayTick);
        if (playReplayBtn != null) playReplayBtn.setText("▶ Play");
    }

    private void showShareableTripCard() {
        if (selectedTrip == null) return;
        double m = selectedTrip.mileageKmpl > 0 ? selectedTrip.mileageKmpl : getMileageKmpl();
        double p = selectedTrip.dieselPriceInr > 0 ? selectedTrip.dieselPriceInr : getDieselPriceInr();
        double fuel = selectedTrip.distanceKm / m;
        double cost = fuel * p;
        double perKm = selectedTrip.distanceKm > 0 ? cost / selectedTrip.distanceKm : 0;

        String msg = String.format(Locale.US,
                "Distance: %.2f km\nDuration: %s (Moving %s)\nAvg / Max: %.1f / %.1f km/h\nEst. Diesel: %.2f L • ₹%.0f (₹%.2f/km)\nStops: %d",
                selectedTrip.distanceKm,
                TripParser.formatDuration(selectedTrip.durationMs),
                TripParser.formatDuration(selectedTrip.movingTimeMs),
                selectedTrip.avgMovingSpeedKmh,
                selectedTrip.maxSpeedKmh,
                fuel, cost, perKm,
                selectedTrip.stopCount);

        new AlertDialog.Builder(this)
                .setTitle("🚗 " + selectedTrip.displayTitle())
                .setMessage(msg)
                .setPositiveButton("Close", null)
                .show();
    }

    private void updateFilterButtonStyles() {
        for (Map.Entry<DateFilter, Button> entry : filterButtons.entrySet()) {
            boolean selected = entry.getKey() == activeFilter;
            entry.getValue().setBackground(makeRoundedBg(selected ? cAccent() : cSubCard(), 6));
            entry.getValue().setTextColor(selected ? cAccentText() : cMuted());
        }
    }

    private String formatFuelChip() {
        return String.format(Locale.US, "%.1f km/L • ₹%.2f/L ▾", getMileageKmpl(), getDieselPriceInr());
    }

    private List<TripParser.TripStats> getFilteredTrips() {
        List<TripParser.TripStats> out = new ArrayList<>();
        if (lastSummary == null) return out;
        long cutoffMs = 0L;
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone);
        if (activeFilter == DateFilter.TODAY) {
            cutoffMs = today.atStartOfDay(zone).toInstant().toEpochMilli();
        } else if (activeFilter == DateFilter.WEEK) {
            cutoffMs = today.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli();
        } else if (activeFilter == DateFilter.MONTH) {
            cutoffMs = today.minusDays(29).atStartOfDay(zone).toInstant().toEpochMilli();
        }
        for (TripParser.TripStats t : lastSummary.trips) {
            if (cutoffMs == 0L || t.startEpochMs >= cutoffMs) {
                out.add(t);
            }
        }
        return out;
    }

    private void onAnalyzeClicked() {
        if (!hasStoragePermissions()) {
            requestPermissions(new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
            }, REQ_STORAGE);
            return;
        }
        promptMileageAndAnalyze();
    }

    private boolean hasStoragePermissions() {
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_STORAGE && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            promptMileageAndAnalyze();
        } else {
            statusText.setText("Storage permission denied");
        }
    }

    private void promptMileageAndAnalyze() {
        double currentMileage = getMileageKmpl();

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(12), dp(20), dp(4));

        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        input.setSingleLine(true);
        input.setText(String.format(Locale.US, "%.1f", currentMileage));
        input.setSelectAllOnFocus(true);
        input.selectAll();
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        container.addView(input);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Current Car Mileage (km/L)")
                .setMessage("Tap OK to keep existing value, or type a new mileage for newly analyzed trips:")
                .setView(container)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("OK", (d, which) -> {
                    double chosenMileage = parsePositiveDouble(input.getText().toString(), currentMileage);
                    suppressWatcher = true;
                    mileageInput.setText(String.format(Locale.US, "%.1f", chosenMileage));
                    suppressWatcher = false;
                    prefs.edit().putFloat(KEY_MILEAGE, (float) chosenMileage).apply();
                    fuelChipBtn.setText(formatFuelChip());
                    runAnalysis(chosenMileage, getDieselPriceInr());
                })
                .create();

        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dialog.show();
        input.requestFocus();
        input.selectAll();
    }

    private void promptRenameSelectedTrip() {
        if (selectedTrip == null) return;
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(20), dp(12), dp(20), dp(4));

        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(selectedTrip.customName != null ? selectedTrip.customName : "");
        input.setHint("e.g. Home to Office");
        input.setSelectAllOnFocus(true);
        container.addView(input);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Rename Trip")
                .setView(container)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    selectedTrip.customName = input.getText().toString().trim();
                    TripCache.save(this, lastSummary);
                    refreshCostDisplay();
                })
                .create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        dialog.show();
    }

    private void confirmDeleteSelectedTrip() {
        if (selectedTrip == null || lastSummary == null) return;
        TripParser.TripStats target = selectedTrip;
        new AlertDialog.Builder(this)
                .setTitle("Delete Trip?")
                .setMessage("Remove \"" + target.displayTitle() + "\" from dashboard and delete its CSV file?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> {
                    if (target.filePath != null && !target.filePath.isEmpty()) {
                        File f = new File(target.filePath);
                        if (f.exists()) f.delete();
                    }
                    lastSummary.trips.remove(target);
                    TripParser.recomputeSummaryTotals(lastSummary);
                    selectedTrip = lastSummary.trips.isEmpty() ? null : lastSummary.trips.get(0);
                    TripCache.save(this, lastSummary);
                    refreshCostDisplay();
                    statusText.setText("Deleted " + target.fileName);
                })
                .show();
    }

    private void toggleObdConnection() {
        if (obdClient.isRunning()) {
            obdClient.disconnect();
            lastObdSnapshot.connected = false;
            updateObdUi();
            statusText.setText("OBD disconnected");
            return;
        }
        obdClient.connect(new ObdClient.Listener() {
            @Override
            public void onObdUpdate(ObdClient.ObdSnapshot snapshot) {
                mainHandler.post(() -> {
                    lastObdSnapshot = snapshot;
                    updateObdUi();
                });
            }

            @Override
            public void onObdStatus(String status, boolean connected) {
                mainHandler.post(() -> {
                    statusText.setText(status);
                    lastObdSnapshot.connected = connected;
                    updateObdUi();
                });
            }
        });
    }

    private void updateObdUi() {
        boolean conn = lastObdSnapshot != null && lastObdSnapshot.connected;
        if (obdBtn != null) {
            obdBtn.setText(conn ? "OBD • Live" : "OBD");
            obdBtn.setTextColor(conn ? Color.parseColor(isDarkMode ? "#69F0AE" : "#16A34A") : cText());
            obdBtn.setBackground(makeBorderedBg(
                    conn ? (isDarkMode ? "#132921" : "#DCFCE7") : cSubCard(),
                    conn ? (isDarkMode ? "#69F0AE" : "#16A34A") : cBorder(), 8));
        }
        if (obdPanel == null) return;
        obdPanel.setVisibility(conn ? View.VISIBLE : View.GONE);
        if (!conn) return;

        ObdClient.ObdSnapshot s = lastObdSnapshot;
        double idleCost = s.idleFuelL * getDieselPriceInr();
        obdFuelVal.setText(s.sessionAvgKmpl > 0
                ? String.format(Locale.US, "%.1f km/L", s.sessionAvgKmpl)
                : (s.instantKmpl > 0 ? String.format(Locale.US, "%.1f km/L", s.instantKmpl) : "-- km/L"));
        obdFuelSub.setText(String.format(Locale.US, "Idle %.2f L (₹%.0f)", s.idleFuelL, idleCost));

        String voltWarn = (s.batteryVolts > 0 && s.batteryVolts < 12.2) ? " (Low)" : "";
        String coolWarn = s.coolantC > 100 ? " (Hot!)" : "";
        obdHealthVal.setText(s.batteryVolts > 0 ? String.format(Locale.US, "%.1f V%s", s.batteryVolts, voltWarn) : "-- V");
        obdHealthSub.setText(String.format(Locale.US, "Coolant %d°C%s", s.coolantC, coolWarn));

        obdRpmVal.setText(String.format(Locale.US, "%d RPM", s.rpm));
        obdRpmSub.setText(String.format(Locale.US, "Max %d • Eco %d%%", s.maxRpm, s.ecoRpmPct));

        obdBoostVal.setText(String.format(Locale.US, "%d kPa", s.boostKpa));
        obdBoostSub.setText(String.format(Locale.US, "Load %d%% • Peak %d", s.engineLoadPct, s.peakBoostKpa));
    }

    private void onRefreshLocationClicked() {
        if (lastSummary == null || lastSummary.trips.isEmpty()) {
            statusText.setText("No trips to refresh — analyze trips first");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Refresh Location Names")
                .setMessage("Choose which trips to resolve via Geocoder (existing names are kept if offline):")
                .setNeutralButton("Cancel", null)
                .setNegativeButton("Refresh All", (d, w) -> startLocationRefresh(true))
                .setPositiveButton("Missing Only", (d, w) -> startLocationRefresh(false))
                .show();
    }

    private void startLocationRefresh(boolean forceAll) {
        if (lastSummary == null || lastSummary.trips.isEmpty()) return;
        final int total = lastSummary.trips.size();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(12));

        TextView msgTv = new TextView(this);
        msgTv.setText(String.format(Locale.US, "Checking 0 / %d trips...", total));
        msgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        box.addView(msgTv);

        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(total);
        bar.setProgress(0);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(10);
        bar.setLayoutParams(bLp);
        box.addView(bar);

        AlertDialog progressDialog = new AlertDialog.Builder(this)
                .setTitle(forceAll ? "Refreshing All Locations" : "Updating Missing Locations")
                .setView(box)
                .setCancelable(false)
                .create();
        progressDialog.show();
        refreshLocBtn.setEnabled(false);

        executor.execute(() -> {
            int updated = LocationResolver.refreshPlaces(this, lastSummary.trips, forceAll,
                    (current, count, updatedSoFar) -> mainHandler.post(() -> {
                        bar.setProgress(current);
                        msgTv.setText(String.format(Locale.US,
                                "Processed %d / %d trips (%d updated)...", current, count, updatedSoFar));
                    }));
            if (updated > 0) {
                TripCache.save(this, lastSummary);
            }
            mainHandler.post(() -> {
                if (progressDialog.isShowing()) {
                    progressDialog.dismiss();
                }
                refreshLocBtn.setEnabled(true);
                if (updated > 0) {
                    statusText.setText(String.format(Locale.US, "Updated locations for %d trip(s)", updated));
                    refreshCostDisplay();
                } else {
                    statusText.setText("No locations updated (all set or offline)");
                }
            });
        });
    }

    private void exportSummaryCsv() {
        List<TripParser.TripStats> trips = getFilteredTrips();
        if (trips.isEmpty()) {
            statusText.setText("No trips to export");
            return;
        }
        if (!hasStoragePermissions()) {
            requestPermissions(new String[]{
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
            }, REQ_STORAGE);
            return;
        }
        executor.execute(() -> {
            try {
                File dir = new File(Environment.getExternalStorageDirectory(), SHARED_FOLDER_NAME);
                if (!dir.exists()) dir.mkdirs();
                File out = new File(dir, "trip_summary.csv");
                StringBuilder csv = new StringBuilder();
                csv.append("file_name,custom_name,start_time,end_time,distance_km,duration_sec,moving_sec,stopped_sec,max_speed_kmh,avg_moving_kmh,avg_overall_kmh,stops,mileage_kmpl,diesel_price_inr,est_fuel_l,est_cost_inr\n");
                for (TripParser.TripStats t : trips) {
                    double m = t.mileageKmpl > 0 ? t.mileageKmpl : getMileageKmpl();
                    double p = t.dieselPriceInr > 0 ? t.dieselPriceInr : getDieselPriceInr();
                    double fuel = t.distanceKm / m;
                    double cost = fuel * p;
                    String label = t.customName != null ? t.customName.replace(",", " ") : "";
                    csv.append(String.format(Locale.US,
                            "%s,%s,%s,%s,%.3f,%d,%d,%d,%.1f,%.1f,%.1f,%d,%.1f,%.2f,%.3f,%.2f\n",
                            t.fileName, label, TripParser.formatIso(t.startEpochMs), TripParser.formatIso(t.endEpochMs),
                            t.distanceKm, t.durationMs / 1000L, t.movingTimeMs / 1000L, t.stoppedTimeMs / 1000L,
                            t.maxSpeedKmh, t.avgMovingSpeedKmh, t.avgSpeedKmh, t.stopCount, m, p, fuel, cost));
                }
                try (FileOutputStream fos = new FileOutputStream(out, false)) {
                    fos.write(csv.toString().getBytes(StandardCharsets.UTF_8));
                }
                mainHandler.post(() -> statusText.setText("Exported → /sdcard/GPSLogger/trip_summary.csv"));
            } catch (Exception e) {
                mainHandler.post(() -> statusText.setText("Export failed: " + e.getMessage()));
            }
        });
    }

    private void fetchDelhiDieselPrice() {
        fetchPriceBtn.setEnabled(false);
        fetchPriceBtn.setText("Fetching...");
        executor.execute(() -> {
            double price = FuelPriceFetcher.fetchDelhiDieselPrice();
            mainHandler.post(() -> {
                fetchPriceBtn.setEnabled(true);
                fetchPriceBtn.setText("Fetch Delhi Price");
                if (price > 0) {
                    suppressWatcher = true;
                    dieselPriceInput.setText(String.format(Locale.US, "%.2f", price));
                    suppressWatcher = false;
                    String stamp = TripParser.formatTime(System.currentTimeMillis());
                    prefs.edit()
                            .putFloat(KEY_DIESEL_PRICE, (float) price)
                            .putString(KEY_PRICE_UPDATED, "Live " + stamp)
                            .apply();
                    cacheInfoText.setText("  Live " + stamp);
                    fuelChipBtn.setText(formatFuelChip());
                    statusText.setText(String.format(Locale.US, "Delhi Diesel: ₹%.2f/L", price));
                } else {
                    statusText.setText("Offline — using cached ₹/L");
                }
            });
        });
    }

    private void saveFuelPrefs() {
        double mileage = parsePositiveDouble(mileageInput.getText().toString(), DEFAULT_MILEAGE_KMPL);
        double price = parsePositiveDouble(dieselPriceInput.getText().toString(), DEFAULT_DIESEL_INR);
        prefs.edit()
                .putFloat(KEY_MILEAGE, (float) mileage)
                .putFloat(KEY_DIESEL_PRICE, (float) price)
                .apply();
    }

    private double getMileageKmpl() {
        if (mileageInput != null) {
            return parsePositiveDouble(mileageInput.getText().toString(),
                    prefs.getFloat(KEY_MILEAGE, (float) DEFAULT_MILEAGE_KMPL));
        }
        return prefs.getFloat(KEY_MILEAGE, (float) DEFAULT_MILEAGE_KMPL);
    }

    private double getDieselPriceInr() {
        if (dieselPriceInput != null) {
            return parsePositiveDouble(dieselPriceInput.getText().toString(),
                    prefs.getFloat(KEY_DIESEL_PRICE, (float) DEFAULT_DIESEL_INR));
        }
        return prefs.getFloat(KEY_DIESEL_PRICE, (float) DEFAULT_DIESEL_INR);
    }

    private static double parsePositiveDouble(String s, double fallback) {
        if (s == null) return fallback;
        try {
            double v = Double.parseDouble(s.trim());
            return v > 0 ? v : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private void runAnalysis(double mileageForNewTrips, double dieselForNewTrips) {
        analyzeBtn.setEnabled(false);
        statusText.setText("Analyzing...");
        Map<String, TripParser.TripStats> cachedByKey = new HashMap<>();
        if (lastSummary != null) {
            for (TripParser.TripStats t : lastSummary.trips) {
                cachedByKey.put(TripParser.cacheKey(t.fileName, t.fileLength, t.fileLastModified), t);
            }
        }
        executor.execute(() -> {
            File primaryDir = new File(Environment.getExternalStorageDirectory(), SHARED_FOLDER_NAME);
            File legacyDir = new File(Environment.getExternalStorageDirectory(),
                    "Android/data/com.mendhak.gpslogger/files");
            long t0 = System.currentTimeMillis();
            TripParser.DashboardSummary summary = TripParser.parseDirectories(
                    cachedByKey, mileageForNewTrips, dieselForNewTrips, primaryDir, legacyDir);
            LocationResolver.populateMissingPlaces(this, summary.trips);
            TripCache.save(this, summary);
            long elapsedMs = System.currentTimeMillis() - t0;
            mainHandler.post(() -> renderSummary(summary, elapsedMs));
        });
    }

    private void renderSummary(TripParser.DashboardSummary summary, long elapsedMs) {
        analyzeBtn.setEnabled(true);
        lastSummary = summary;
        if (summary.trips.isEmpty()) {
            selectedTrip = null;
            tripListContainer.removeAllViews();
            statusText.setText(String.format(Locale.US, "0 trips (%d ms)", elapsedMs));
            routePreviewView.setRoute(null, null);
            detailTitleText.setText("No trips found");
            detailSubText.setText("Trips >= 200 m will appear after driving");
            return;
        }

        statusText.setText(String.format(Locale.US, "%d trips • %d ms", summary.trips.size(), elapsedMs));
        if (selectedTrip == null || !summary.trips.contains(selectedTrip)) {
            selectedTrip = summary.trips.get(0);
        }
        refreshCostDisplay();
    }

    private void refreshCostDisplay() {
        stopReplay();
        List<TripParser.TripStats> filtered = getFilteredTrips();
        if (filtered.isEmpty()) {
            selectedTrip = null;
            tripListContainer.removeAllViews();
            routePreviewView.setRoute(null, null);
            detailTitleText.setText("No trips in " + activeFilter.label);
            detailSubText.setText("Try selecting All or tap Analyze Trips");
            refreshCarStatsDisplay(filtered);
            return;
        }

        if (selectedTrip == null || !filtered.contains(selectedTrip)) {
            selectedTrip = filtered.get(0);
        }

        double totalDist = 0, totalCost = 0;
        for (TripParser.TripStats t : filtered) {
            double m = t.mileageKmpl > 0 ? t.mileageKmpl : getMileageKmpl();
            double p = t.dieselPriceInr > 0 ? t.dieselPriceInr : getDieselPriceInr();
            totalDist += t.distanceKm;
            totalCost += (t.distanceKm / m) * p;
        }
        statusText.setText(String.format(Locale.US, "%d trips • %.1f km • ₹%.0f", filtered.size(), totalDist, totalCost));
        refreshCarStatsDisplay(filtered);

        tripListContainer.removeAllViews();
        for (TripParser.TripStats trip : filtered) {
            double m = trip.mileageKmpl > 0 ? trip.mileageKmpl : getMileageKmpl();
            double p = trip.dieselPriceInr > 0 ? trip.dieselPriceInr : getDieselPriceInr();
            double tripCost = (trip.distanceKm / m) * p;
            boolean isSelected = (trip == selectedTrip);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(10), dp(8), dp(10), dp(8));
            card.setBackground(makeBorderedBg(
                    isSelected ? (isDarkMode ? "#1D2634" : "#E0F2FE") : cSubCard(),
                    isSelected ? cAccent() : cBorder(), 8));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(7);
            card.setLayoutParams(rLp);

            LinearLayout row1 = new LinearLayout(this);
            row1.setOrientation(LinearLayout.HORIZONTAL);
            row1.setGravity(Gravity.CENTER_VERTICAL);

            TextView t1 = new TextView(this);
            t1.setText(trip.displayTitle());
            t1.setTextColor(cText());
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            t1.setSingleLine(true);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            t1.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row1.addView(t1);

            TextView d1 = new TextView(this);
            d1.setText(String.format(Locale.US, "%.1f km", trip.distanceKm));
            d1.setTextColor(Color.parseColor(cAccent()));
            d1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            d1.setTypeface(Typeface.DEFAULT_BOLD);
            row1.addView(d1);
            card.addView(row1);

            LinearLayout row2 = new LinearLayout(this);
            row2.setOrientation(LinearLayout.HORIZONTAL);
            row2.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            r2Lp.topMargin = dp(3);
            row2.setLayoutParams(r2Lp);

            TextView t2 = new TextView(this);
            t2.setText(String.format(Locale.US, "%s • Avg %.0f km/h",
                    TripParser.formatDuration(trip.durationMs), trip.avgMovingSpeedKmh));
            t2.setTextColor(cMuted());
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            t2.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row2.addView(t2);

            TextView c2 = new TextView(this);
            c2.setText(String.format(Locale.US, "₹%.0f", tripCost));
            c2.setTextColor(Color.parseColor(isDarkMode ? "#69F0AE" : "#16A34A"));
            c2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            c2.setTypeface(Typeface.DEFAULT_BOLD);
            row2.addView(c2);
            card.addView(row2);

            card.setOnClickListener(v -> {
                selectedTrip = trip;
                refreshCostDisplay();
            });
            tripListContainer.addView(card);
        }

        showTripDetail(selectedTrip);
    }

    private void refreshCarStatsDisplay(List<TripParser.TripStats> trips) {
        if (stDistVal == null) return;
        if (trips == null || trips.isEmpty()) {
            stDistVal.setText("0.0 km");
            stDistSub.setText("0 trips");
            stSpdVal.setText("0.0 km/h");
            stSpdSub.setText("Top 0 km/h");
            stTimeVal.setText("0m");
            stTimeSub.setText("Idle 0m");
            stCostVal.setText("₹0");
            stCostSub.setText("0.00 L");
            stBadgeText.setText("No Data");
            stStopsAvgText.setText("0.0 stops/trip");
            stMixBarContainer.removeAllViews();
            stMixLegendText.setText("Idle 0% • City 0% • Cruise 0% • 80+ 0%");
            stTodContainer.removeAllViews();
            stRecordsGrid.removeAllViews();
            return;
        }

        double totalDist = 0, totalFuel = 0, totalCost = 0;
        double totalCityKm = 0, totalCruiseKm = 0, totalFastKm = 0;
        long totalMovMs = 0, totalIdleMs = 0;
        long sumStopMs = 0, sumCityMs = 0, sumCruiseMs = 0, sumFastMs = 0;
        int totalStops = 0, sumEco = 0;
        int[] todCounts = new int[4]; // Morning, Afternoon, Evening, Night

        TripParser.TripStats maxDistTrip = trips.get(0);
        TripParser.TripStats maxDurTrip = trips.get(0);
        TripParser.TripStats maxSpdTrip = trips.get(0);
        TripParser.TripStats maxAvgTrip = trips.get(0);
        TripParser.TripStats maxCostTrip = trips.get(0);
        TripParser.TripStats maxStopTrip = trips.get(0);
        double maxCostVal = -1;

        ZoneId zone = ZoneId.systemDefault();
        for (TripParser.TripStats t : trips) {
            double m = t.mileageKmpl > 0 ? t.mileageKmpl : getMileageKmpl();
            double p = t.dieselPriceInr > 0 ? t.dieselPriceInr : getDieselPriceInr();
            double f = t.distanceKm / m;
            double c = f * p;

            totalDist += t.distanceKm;
            totalCityKm += t.cityKm;
            totalCruiseKm += t.cruisingKm;
            totalFastKm += t.fastKm;
            totalFuel += f;
            totalCost += c;
            totalMovMs += t.movingTimeMs;
            totalIdleMs += t.stoppedTimeMs;
            sumStopMs += t.stoppedTimeMs;
            sumCityMs += t.cityTimeMs;
            sumCruiseMs += t.cruisingTimeMs;
            sumFastMs += t.fastTimeMs;
            totalStops += t.stopCount;
            sumEco += t.ecoScore;

            int hr = Instant.ofEpochMilli(t.startEpochMs).atZone(zone).getHour();
            if (hr >= 5 && hr < 12) todCounts[0]++;
            else if (hr >= 12 && hr < 17) todCounts[1]++;
            else if (hr >= 17 && hr < 21) todCounts[2]++;
            else todCounts[3]++;

            if (t.distanceKm > maxDistTrip.distanceKm) maxDistTrip = t;
            if (t.durationMs > maxDurTrip.durationMs) maxDurTrip = t;
            if (t.maxSpeedKmh > maxSpdTrip.maxSpeedKmh) maxSpdTrip = t;
            if (t.avgMovingSpeedKmh > maxAvgTrip.avgMovingSpeedKmh) maxAvgTrip = t;
            if (c > maxCostVal) { maxCostVal = c; maxCostTrip = t; }
            if (t.longestStopMs > maxStopTrip.longestStopMs) maxStopTrip = t;
        }

        double avgDistPerTrip = totalDist / trips.size();
        double carAvgSpeed = totalMovMs > 0 ? totalDist / (totalMovMs / 3600000.0) : 0.0;
        double perKm = totalDist > 0 ? totalCost / totalDist : 0.0;

        stDistVal.setText(String.format(Locale.US, "%.1f km", totalDist));
        stDistSub.setText(String.format(Locale.US, "%d trips • Avg %.1f km", trips.size(), avgDistPerTrip));
        stSpdVal.setText(String.format(Locale.US, "%.1f km/h", carAvgSpeed));
        stSpdSub.setText(String.format(Locale.US, "Moving avg • Top %.0f", maxSpdTrip.maxSpeedKmh));
        stTimeVal.setText(TripParser.formatDuration(totalMovMs));
        stTimeSub.setText("Moving • Idle " + TripParser.formatDuration(totalIdleMs));
        stCostVal.setText(String.format(Locale.US, "₹%.0f", totalCost));
        stCostSub.setText(String.format(Locale.US, "%.2f L • ₹%.2f/km", totalFuel, perKm));

        long totalBuckets = Math.max(1L, sumStopMs + sumCityMs + sumCruiseMs + sumFastMs);
        int pctStop = (int) Math.round(sumStopMs * 100.0 / totalBuckets);
        int pctCity = (int) Math.round(sumCityMs * 100.0 / totalBuckets);
        int pctCruise = (int) Math.round(sumCruiseMs * 100.0 / totalBuckets);
        int pctFast = (int) Math.round(sumFastMs * 100.0 / totalBuckets);

        int avgEco = Math.round(sumEco / (float) trips.size());
        if (pctFast + pctCruise >= 45) stBadgeText.setText("Highway Tourer • Eco " + avgEco);
        else if (pctCity + pctStop >= 65) stBadgeText.setText("Urban Commuter • Eco " + avgEco);
        else stBadgeText.setText("Balanced Cruiser • Eco " + avgEco);

        stStopsAvgText.setText(String.format(Locale.US, "%.1f stops/trip", totalStops / (double) trips.size()));
        stMixBarContainer.removeAllViews();
        addBarSegment(stMixBarContainer, sumStopMs / (float) totalBuckets, "#FF5252");
        addBarSegment(stMixBarContainer, sumCityMs / (float) totalBuckets, "#FFD740");
        addBarSegment(stMixBarContainer, sumCruiseMs / (float) totalBuckets, "#00E5FF");
        addBarSegment(stMixBarContainer, sumFastMs / (float) totalBuckets, "#69F0AE");
        stMixLegendText.setText(String.format(Locale.US,
                "Idle %d%% • City %.0fkm • Cruise %.0fkm • 80+ %.0fkm",
                pctStop, totalCityKm, totalCruiseKm, totalFastKm));

        stTodContainer.removeAllViews();
        String[] todLabels = {"Morning (5a–12p)", "Afternoon (12p–5p)", "Evening (5p–9p)", "Night (9p–5a)"};
        for (int i = 0; i < 4; i++) {
            int pct = (int) Math.round(todCounts[i] * 100.0 / trips.size());
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(6);
            row.setLayoutParams(rLp);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            TextView lbl = new TextView(this);
            lbl.setText(todLabels[i]);
            lbl.setTextColor(cText());
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            top.addView(lbl);

            TextView cnt = new TextView(this);
            cnt.setText(String.format(Locale.US, "%d (%d%%)", todCounts[i], pct));
            cnt.setTextColor(cMuted());
            cnt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            top.addView(cnt);
            row.addView(top);

            LinearLayout track = new LinearLayout(this);
            track.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
            trLp.topMargin = dp(3);
            track.setLayoutParams(trLp);
            track.setBackground(makeRoundedBg(cBtnBg(), 3));
            if (pct > 0) {
                addBarSegment(track, pct / 100f, cAccent());
                addBarSegment(track, (100 - pct) / 100f, isDarkMode ? "#11161E" : "#E2E8F0");
            }
            row.addView(track);
            stTodContainer.addView(row);
        }

        stRecordsGrid.removeAllViews();
        LinearLayout recRow1 = new LinearLayout(this);
        recRow1.setOrientation(LinearLayout.HORIZONTAL);
        recRow1.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        addRecordTile(recRow1, "Longest Distance", String.format(Locale.US, "%.1f km", maxDistTrip.distanceKm),
                maxDistTrip.displayTitle(), cAccent(), maxDistTrip, false);
        addRecordTile(recRow1, "Longest Drive", TripParser.formatDuration(maxDurTrip.durationMs),
                maxDurTrip.displayTitle(), isDarkMode ? "#FFFFFF" : "#0F172A", maxDurTrip, true);
        addRecordTile(recRow1, "Top Speed Ever", String.format(Locale.US, "%.0f km/h", maxSpdTrip.maxSpeedKmh),
                maxSpdTrip.displayTitle(), "#FF5252", maxSpdTrip, true);
        stRecordsGrid.addView(recRow1);

        LinearLayout recRow2 = new LinearLayout(this);
        recRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rr2Lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        rr2Lp.topMargin = dp(8);
        recRow2.setLayoutParams(rr2Lp);
        addRecordTile(recRow2, "Fastest Avg Trip", String.format(Locale.US, "%.1f km/h", maxAvgTrip.avgMovingSpeedKmh),
                maxAvgTrip.displayTitle(), isDarkMode ? "#FFD740" : "#D97706", maxAvgTrip, false);
        addRecordTile(recRow2, "Highest Fuel Cost", String.format(Locale.US, "₹%.0f", maxCostVal),
                maxCostTrip.displayTitle(), isDarkMode ? "#69F0AE" : "#16A34A", maxCostTrip, true);
        addRecordTile(recRow2, "Longest Single Stop", TripParser.formatDuration(maxStopTrip.longestStopMs),
                maxStopTrip.displayTitle(), isDarkMode ? "#FFFFFF" : "#0F172A", maxStopTrip, true);
        stRecordsGrid.addView(recRow2);
    }

    private void addRecordTile(
            LinearLayout parent,
            String label,
            String value,
            String sub,
            String accentHex,
            TripParser.TripStats targetTrip,
            boolean leftMargin) {
        TextView[] tv = addGridTile(parent, label, value, sub, leftMargin);
        tv[0].setTextColor(Color.parseColor(accentHex));
        View card = parent.getChildAt(parent.getChildCount() - 1);
        card.setOnClickListener(v -> {
            selectedTrip = targetTrip;
            activeScreen = AppScreen.TRIPS;
            updateScreenButtonStyles();
            refreshCostDisplay();
        });
    }

    private void populateDrivingBar(LinearLayout bar, TripParser.TripStats trip) {
        bar.removeAllViews();
        long total = Math.max(1L, trip.stoppedTimeMs + trip.cityTimeMs + trip.cruisingTimeMs + trip.fastTimeMs);
        addBarSegment(bar, trip.stoppedTimeMs / (float) total, "#FF5252");
        addBarSegment(bar, trip.cityTimeMs / (float) total, "#FFD740");
        addBarSegment(bar, trip.cruisingTimeMs / (float) total, "#00E5FF");
        addBarSegment(bar, trip.fastTimeMs / (float) total, "#69F0AE");
    }

    private void addBarSegment(LinearLayout bar, float weight, String colorHex) {
        if (weight <= 0.005f) return;
        View seg = new View(this);
        seg.setBackgroundColor(Color.parseColor(colorHex));
        seg.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight));
        bar.addView(seg);
    }

    private void showTripDetail(TripParser.TripStats trip) {
        double m = trip.mileageKmpl > 0 ? trip.mileageKmpl : getMileageKmpl();
        double p = trip.dieselPriceInr > 0 ? trip.dieselPriceInr : getDieselPriceInr();
        double fuelL = trip.distanceKm / m;
        double costInr = fuelL * p;
        double perKm = trip.distanceKm > 0 ? costInr / trip.distanceKm : 0.0;

        detailTitleText.setText(trip.displayTitle());
        String placeInfo = (trip.startPlace != null && !trip.startPlace.isEmpty() && trip.endPlace != null && !trip.endPlace.isEmpty())
                ? (trip.startPlace + " → " + trip.endPlace + " • ") : "";
        detailSubText.setText(String.format(Locale.US, "%s%s → %s • %d stops",
                placeInfo,
                TripParser.formatTime(trip.startEpochMs),
                TripParser.formatTime(trip.endEpochMs),
                trip.stopCount));

        heroDistVal.setText(String.format(Locale.US, "%.1f km", trip.distanceKm));
        heroDurVal.setText(TripParser.formatDuration(trip.durationMs));
        heroSpdVal.setText(String.format(Locale.US, "%.0f / %.0f km/h", trip.avgMovingSpeedKmh, trip.maxSpeedKmh));
        heroCostVal.setText(String.format(Locale.US, "₹%.0f", costInr));

        long totalBuckets = Math.max(1L, trip.stoppedTimeMs + trip.cityTimeMs + trip.cruisingTimeMs + trip.fastTimeMs);
        int pctStop = (int) Math.round(trip.stoppedTimeMs * 100.0 / totalBuckets);
        int pctCity = (int) Math.round(trip.cityTimeMs * 100.0 / totalBuckets);
        int pctCruise = (int) Math.round(trip.cruisingTimeMs * 100.0 / totalBuckets);
        int pctFast = (int) Math.round(trip.fastTimeMs * 100.0 / totalBuckets);

        populateDrivingBar(drivingBarContainer, trip);
        mixPerKmText.setText(String.format(Locale.US, "₹%.2f/km", perKm));
        drivingLegendText.setText(String.format(Locale.US,
                "Idle %d%% • City %.1fkm • Cruise %.1fkm • 80+ %.1fkm",
                pctStop, trip.cityKm, trip.cruisingKm, trip.fastKm));

        gridMovVal.setText(TripParser.formatDuration(trip.movingTimeMs));
        gridIdleSub.setText("Idle " + TripParser.formatDuration(trip.stoppedTimeMs));
        gridFuelVal.setText(String.format(Locale.US, "%.2f L", fuelL));
        gridRateSub.setText(String.format(Locale.US, "%.1f km/L @ ₹%.0f", m, p));
        gridStopsVal.setText(trip.stopCount + (trip.stopCount == 1 ? " stop" : " stops"));
        gridMaxStopSub.setText("Max " + TripParser.formatDuration(trip.longestStopMs));
        gridAltVal.setText(String.format(Locale.US, "%d / 100", trip.ecoScore));
        gridGpsSub.setText(String.format(Locale.US, "Brake %d • Accel %d • Turn %d",
                trip.harshBrakeCount, trip.rapidAccelCount, trip.sharpTurnCount));

        routePreviewView.setRoute(trip.routeLatLon, trip.routeSpeedsKmh);
        if (replaySeekBar != null && trip.routeLatLon != null && trip.routeLatLon.length >= 2) {
            int pts = trip.routeLatLon.length / 2;
            replaySeekBar.setMax(Math.max(1, pts - 1));
            replaySeekBar.setProgress(0);
            float spd0 = (trip.routeSpeedsKmh != null && trip.routeSpeedsKmh.length > 0) ? trip.routeSpeedsKmh[0] : 0f;
            replayReadoutText.setText(String.format(Locale.US, "%.0f km/h", spd0));
        }
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(cMuted());
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        return tv;
    }

    private Button makeSmallButton(String text, String bgHex, int textColor) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setPadding(dp(10), dp(5), dp(10), dp(5));
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setBackground(makeRoundedBg(bgHex, 7));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    private EditText makeNumericInput(String initial) {
        EditText et = new EditText(this);
        et.setText(initial);
        et.setTextColor(cText());
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setSingleLine(true);
        et.setGravity(Gravity.CENTER);
        et.setSelectAllOnFocus(true);
        et.setPadding(dp(8), dp(4), dp(8), dp(4));
        et.setBackground(makeBorderedBg(cSubCard(), cBorder(), 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(62), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        et.setLayoutParams(lp);
        return et;
    }

    private TextView makeSectionHeader(String label) {
        TextView hdr = new TextView(this);
        hdr.setText(label);
        hdr.setTextColor(cMuted());
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        return hdr;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(11), dp(9), dp(11), dp(9));
        card.setBackground(makeBorderedBg(cCard(), cBorder(), 10));
        return card;
    }

    private GradientDrawable makeRoundedBg(String hexColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.parseColor(hexColor));
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private GradientDrawable makeBorderedBg(String fillHex, String strokeHex, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.parseColor(fillHex));
        d.setStroke(dp(1), Color.parseColor(strokeHex));
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void openSelectedTripInGoogleMaps() {
        if (selectedTrip == null) {
            statusText.setText("Analyze and select a trip first");
            return;
        }
        StringBuilder url = new StringBuilder("https://www.google.com/maps/dir/?api=1");
        url.append(String.format(Locale.US, "&origin=%.5f,%.5f", selectedTrip.startLat, selectedTrip.startLon));
        url.append(String.format(Locale.US, "&destination=%.5f,%.5f", selectedTrip.endLat, selectedTrip.endLon));
        url.append("&travelmode=driving");

        float[] pts = selectedTrip.routeLatLon;
        if (pts != null && pts.length >= 6) {
            int totalPts = pts.length / 2;
            int maxWaypoints = Math.min(8, totalPts - 2);
            if (maxWaypoints > 0) {
                StringBuilder wp = new StringBuilder();
                for (int w = 1; w <= maxWaypoints; w++) {
                    int idx = (w * (totalPts - 1)) / (maxWaypoints + 1);
                    if (idx > 0 && idx < totalPts - 1) {
                        if (wp.length() > 0) wp.append("|");
                        wp.append(String.format(Locale.US, "%.5f,%.5f", pts[idx * 2], pts[idx * 2 + 1]));
                    }
                }
                if (wp.length() > 0) {
                    url.append("&waypoints=").append(Uri.encode(wp.toString()));
                }
            }
        }

        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url.toString()));
        intent.setPackage("com.google.android.apps.maps");
        try {
            startActivity(intent);
        } catch (Exception e) {
            intent.setPackage(null);
            try {
                startActivity(intent);
            } catch (Exception ex) {
                statusText.setText("Unable to open Google Maps");
            }
        }
    }
}
