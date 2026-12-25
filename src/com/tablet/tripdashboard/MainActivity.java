package com.tablet.tripdashboard;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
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
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight on-demand Trip Dashboard optimized for landscape car tablet use.
 * AutoMate-inspired dark car UI with KPI tiles, visual trip cards, driving-mode bar,
 * Fuel chart & Garage status tabs, route stop pins, and drive replay scrubber.
 */
public class MainActivity extends Activity {

    private static final int REQ_STORAGE = 101;
    private static final String SHARED_FOLDER_NAME = "GPSLogger";
    private static final String PREFS_NAME = "trip_dashboard_prefs";
    private static final String KEY_MILEAGE = "mileage_kmpl";
    private static final String KEY_DIESEL_PRICE = "diesel_price_inr";
    private static final String KEY_PRICE_UPDATED = "diesel_price_updated";
    private static final double DEFAULT_MILEAGE_KMPL = 22.0;
    private static final double DEFAULT_DIESEL_INR = 95.20;

    private static final String[] GARAGE_KEYS = {"service", "insurance", "puc", "tyres", "battery"};
    private static final String[] GARAGE_LABELS = {"Engine Service", "Insurance", "PUC Certificate", "Tyres Check", "Battery Health"};

    private enum DateFilter {
        ALL("All"), TODAY("Today"), WEEK("7d"), MONTH("30d");
        final String label;
        DateFilter(String label) { this.label = label; }
    }

    private enum MidTab {
        OVERVIEW("Overview"), FUEL("Fuel Chart"), GARAGE("Garage");
        final String label;
        MidTab(String label) { this.label = label; }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private Button analyzeBtn;
    private Button fetchPriceBtn;
    private Button exportBtn;
    private EditText mileageInput;
    private EditText dieselPriceInput;
    private TextView statusText;
    private TextView summaryValueText;

    // Top KPI tile views (wideLandscape)
    private TextView kpiDistVal, kpiDistSub;
    private TextView kpiTimeVal, kpiTimeSub;
    private TextView kpiSpeedVal, kpiSpeedSub;
    private TextView kpiCostVal, kpiCostSub;
    private TextView kpiPerKmVal, kpiPerKmSub;

    private LinearLayout tripListContainer;
    private TextView detailTitleText;
    private TextView detailMetricsText;
    private LinearLayout drivingBarContainer;
    private TextView drivingLegendText;

    // Middle column tabs
    private final Map<MidTab, Button> midTabButtons = new HashMap<>();
    private LinearLayout overviewPane, fuelPane, garagePane;
    private FuelChartView fuelChartView;
    private TextView fuelSummaryText;
    private LinearLayout garageListContainer;

    // Right column route + replay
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
    private TripParser.DashboardSummary lastSummary;
    private TripParser.TripStats selectedTrip;
    private DateFilter activeFilter = DateFilter.ALL;
    private MidTab activeMidTab = MidTab.OVERVIEW;
    private boolean suppressWatcher = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        buildUi();
        loadPersistedCache();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        stopReplay();
        executor.shutdownNow();
    }

    private void loadPersistedCache() {
        executor.execute(() -> {
            TripParser.DashboardSummary cached = TripCache.load(this);
            if (cached != null && !cached.trips.isEmpty()) {
                mainHandler.post(() -> {
                    lastSummary = cached;
                    selectedTrip = cached.trips.get(0);
                    statusText.setText(String.format(Locale.US,
                            "Loaded %d saved trip(s) — tap Analyze Trips for new logs", cached.trips.size()));
                    refreshCostDisplay();
                });
            }
        });
    }

    private void buildUi() {
        int screenWidthDp = getResources().getConfiguration().screenWidthDp;
        boolean wideLandscape = screenWidthDp >= 720;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#10141B"));
        root.setPadding(dp(12), dp(8), dp(12), dp(8));

        // Top Bar: Brand + KPI Metric Tiles + Analyze Button
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(8), dp(12), dp(8));
        topBar.setBackground(makeBorderedBg("#181E27", "#26303D", 10));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, wideLandscape ? 0.72f : 1f));

        TextView title = new TextView(this);
        title.setText("Trip Dashboard");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        statusText = new TextView(this);
        statusText.setText("Idle — /sdcard/GPSLogger");
        statusText.setTextColor(Color.parseColor("#8A93A2"));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statusText.setSingleLine(true);
        statusText.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(statusText);

        topBar.addView(titleCol);

        if (wideLandscape) {
            LinearLayout kpiRow = new LinearLayout(this);
            kpiRow.setOrientation(LinearLayout.HORIZONTAL);
            kpiRow.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 2.15f));
            kpiRow.setPadding(dp(6), 0, dp(8), 0);

            TextView[] d = addKpiTile(kpiRow, "DISTANCE", "0.0 km", "0 trips", "#00E5FF");
            kpiDistVal = d[0]; kpiDistSub = d[1];
            TextView[] t = addKpiTile(kpiRow, "DRIVE TIME", "0m", "Mov 0m", "#69F0AE");
            kpiTimeVal = t[0]; kpiTimeSub = t[1];
            TextView[] s = addKpiTile(kpiRow, "AVG SPEED", "0 km/h", "Peak 0", "#FFD740");
            kpiSpeedVal = s[0]; kpiSpeedSub = s[1];
            TextView[] c = addKpiTile(kpiRow, "FUEL COST", "₹0", "0.00 L", "#FF8A80");
            kpiCostVal = c[0]; kpiCostSub = c[1];
            TextView[] p = addKpiTile(kpiRow, "COST / KM", "₹0.00", "22.0 km/L", "#B388FF");
            kpiPerKmVal = p[0]; kpiPerKmSub = p[1];

            topBar.addView(kpiRow);
        }

        analyzeBtn = new Button(this);
        analyzeBtn.setText("Analyze Trips");
        analyzeBtn.setAllCaps(false);
        analyzeBtn.setTextColor(Color.parseColor("#0B0D10"));
        analyzeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        analyzeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        analyzeBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        analyzeBtn.setBackground(makeRoundedBg("#00E5FF", 10));
        analyzeBtn.setOnClickListener(v -> onAnalyzeClicked());
        topBar.addView(analyzeBtn);

        root.addView(topBar);

        // Fuel & Actions Bar: Mileage + Diesel + Fetch + Export CSV + Date Filter Pills
        LinearLayout fuelBar = new LinearLayout(this);
        fuelBar.setOrientation(LinearLayout.HORIZONTAL);
        fuelBar.setGravity(Gravity.CENTER_VERTICAL);
        fuelBar.setPadding(dp(12), dp(6), dp(12), dp(6));
        fuelBar.setBackground(makeBorderedBg("#181E27", "#26303D", 10));
        LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fbLp.topMargin = dp(6);
        fuelBar.setLayoutParams(fbLp);

        fuelBar.addView(makeLabel("Mileage:"));
        mileageInput = makeNumericInput(String.format(Locale.US, "%.1f", getMileageKmpl()));
        fuelBar.addView(mileageInput);

        fuelBar.addView(makeLabel("   Diesel ₹:"));
        dieselPriceInput = makeNumericInput(String.format(Locale.US, "%.2f", getDieselPriceInr()));
        fuelBar.addView(dieselPriceInput);

        fetchPriceBtn = makeSmallButton("Fetch Price", "#242D3A", Color.WHITE);
        fetchPriceBtn.setOnClickListener(v -> fetchDelhiDieselPrice());
        fuelBar.addView(fetchPriceBtn);

        exportBtn = makeSmallButton("Export CSV", "#242D3A", Color.WHITE);
        exportBtn.setOnClickListener(v -> exportSummaryCsv());
        fuelBar.addView(exportBtn);

        String cachedUpdated = prefs.getString(KEY_PRICE_UPDATED, "Cached");
        TextView cacheInfo = new TextView(this);
        cacheInfo.setText("  " + cachedUpdated);
        cacheInfo.setTextColor(Color.parseColor("#8A93A2"));
        cacheInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        cacheInfo.setTag("cacheInfo");
        cacheInfo.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        fuelBar.addView(cacheInfo);

        for (DateFilter df : DateFilter.values()) {
            Button b = makePillButton(df.label, df == activeFilter);
            b.setOnClickListener(v -> {
                activeFilter = df;
                updateFilterButtonStyles();
                refreshCostDisplay();
            });
            filterButtons.put(df, b);
            fuelBar.addView(b);
        }

        TextWatcher fuelWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override
            public void afterTextChanged(Editable s) {
                if (!suppressWatcher) {
                    saveFuelPrefs();
                }
            }
        };
        mileageInput.addTextChangedListener(fuelWatcher);
        dieselPriceInput.addTextChangedListener(fuelWatcher);

        root.addView(fuelBar);

        if (!wideLandscape) {
            LinearLayout summaryCard = makeCard();
            LinearLayout.LayoutParams sumLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sumLp.topMargin = dp(6);
            summaryCard.setLayoutParams(sumLp);

            summaryValueText = new TextView(this);
            summaryValueText.setText("Tap Analyze Trips to process recorded drives.");
            summaryValueText.setTextColor(Color.parseColor("#E6EAF0"));
            summaryValueText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            summaryCard.addView(summaryValueText);
            root.addView(summaryCard);
        }

        // Main Body: 3-column in landscape (Trips | Metrics/Fuel/Garage | Route + Replay)
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bodyLp.topMargin = dp(6);
        body.setLayoutParams(bodyLp);

        // Left Column: Visual Trip Cards
        LinearLayout listCard = makeCard();
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, wideLandscape ? 0.92f : 1f);
        leftLp.rightMargin = dp(8);
        listCard.setLayoutParams(leftLp);
        listCard.addView(makeSectionHeader("TRIPS"));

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

        if (wideLandscape) {
            // Middle Column: Header + Segmented Tabs + Overview/Fuel/Garage Panes
            LinearLayout metricsCard = makeCard();
            LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1.13f);
            midLp.rightMargin = dp(8);
            metricsCard.setLayoutParams(midLp);

            metricsCard.addView(makeMetricsHeaderRow());
            metricsCard.addView(makeMidTabBar());

            overviewPane = buildOverviewPane();
            fuelPane = buildFuelPane();
            garagePane = buildGaragePane();
            metricsCard.addView(overviewPane);
            metricsCard.addView(fuelPane);
            metricsCard.addView(garagePane);
            updateMidTabVisibility();

            body.addView(metricsCard);

            // Right Column: Route Preview + Legend + Replay Scrubber + Actions
            LinearLayout routeCard = makeCard();
            routeCard.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f));

            LinearLayout routeHdrRow = new LinearLayout(this);
            routeHdrRow.setOrientation(LinearLayout.HORIZONTAL);
            routeHdrRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView routeHdr = makeSectionHeader("ROUTE PREVIEW");
            routeHdr.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            routeHdrRow.addView(routeHdr);

            TextView legend = new TextView(this);
            legend.setText("● <5  ● <40  ● <80  ● 80+ km/h");
            legend.setTextColor(Color.parseColor("#8A93A2"));
            legend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            routeHdrRow.addView(legend);
            routeCard.addView(routeHdrRow);

            routePreviewView = new RoutePreviewView(this);
            LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            rpLp.topMargin = dp(6);
            routePreviewView.setLayoutParams(rpLp);
            routePreviewView.setOnClickListener(v -> openSelectedTripInGoogleMaps());
            routeCard.addView(routePreviewView);

            routeCard.addView(buildReplayControlsRow());
            routeCard.addView(buildRouteActionsRow());
            body.addView(routeCard);
        } else {
            LinearLayout detailCard = makeCard();
            detailCard.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1.25f));

            detailCard.addView(makeMetricsHeaderRow());

            routePreviewView = new RoutePreviewView(this);
            LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(130));
            rpLp.topMargin = dp(6);
            routePreviewView.setLayoutParams(rpLp);
            routePreviewView.setOnClickListener(v -> openSelectedTripInGoogleMaps());
            detailCard.addView(routePreviewView);

            detailCard.addView(buildReplayControlsRow());
            overviewPane = buildOverviewPane();
            detailCard.addView(overviewPane);
            body.addView(detailCard);
        }

        root.addView(body);
        setContentView(root);
    }

    private TextView[] addKpiTile(LinearLayout parent, String label, String val, String sub, String accentHex) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(8), dp(5), dp(8), dp(5));
        tile.setBackground(makeBorderedBg("#12161D", "#26303D", 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.leftMargin = dp(5);
        tile.setLayoutParams(lp);

        TextView lblTv = new TextView(this);
        lblTv.setText(label);
        lblTv.setTextColor(Color.parseColor("#8A93A2"));
        lblTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        lblTv.setTypeface(Typeface.DEFAULT_BOLD);
        lblTv.setSingleLine(true);
        tile.addView(lblTv);

        TextView valTv = new TextView(this);
        valTv.setText(val);
        valTv.setTextColor(Color.parseColor(accentHex));
        valTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        valTv.setTypeface(Typeface.DEFAULT_BOLD);
        valTv.setSingleLine(true);
        tile.addView(valTv);

        TextView subTv = new TextView(this);
        subTv.setText(sub);
        subTv.setTextColor(Color.parseColor("#A5AEBD"));
        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        subTv.setSingleLine(true);
        tile.addView(subTv);

        parent.addView(tile);
        return new TextView[]{valTv, subTv};
    }

    private LinearLayout makeMidTabBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(3), dp(3), dp(3), dp(3));
        bar.setBackground(makeRoundedBg("#12161D", 8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        bar.setLayoutParams(lp);

        for (MidTab tab : MidTab.values()) {
            Button b = new Button(this);
            b.setText(tab.label);
            b.setAllCaps(false);
            b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            b.setTypeface(Typeface.DEFAULT_BOLD);
            b.setPadding(dp(8), dp(4), dp(8), dp(4));
            b.setMinimumHeight(0);
            b.setMinHeight(0);
            b.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            b.setOnClickListener(v -> {
                activeMidTab = tab;
                updateMidTabVisibility();
            });
            midTabButtons.put(tab, b);
            bar.addView(b);
        }
        return bar;
    }

    private void updateMidTabVisibility() {
        for (Map.Entry<MidTab, Button> entry : midTabButtons.entrySet()) {
            boolean sel = entry.getKey() == activeMidTab;
            entry.getValue().setBackground(makeRoundedBg(sel ? "#00E5FF" : "#12161D", 6));
            entry.getValue().setTextColor(sel ? Color.parseColor("#0B0D10") : Color.parseColor("#8A93A2"));
        }
        if (overviewPane != null) overviewPane.setVisibility(activeMidTab == MidTab.OVERVIEW ? View.VISIBLE : View.GONE);
        if (fuelPane != null) fuelPane.setVisibility(activeMidTab == MidTab.FUEL ? View.VISIBLE : View.GONE);
        if (garagePane != null) garagePane.setVisibility(activeMidTab == MidTab.GARAGE ? View.VISIBLE : View.GONE);
    }

    private LinearLayout buildOverviewPane() {
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        drivingBarContainer = new LinearLayout(this);
        drivingBarContainer.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams dbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
        dbLp.topMargin = dp(8);
        drivingBarContainer.setLayoutParams(dbLp);
        drivingBarContainer.setBackground(makeRoundedBg("#12161D", 4));
        pane.addView(drivingBarContainer);

        drivingLegendText = new TextView(this);
        drivingLegendText.setText("Idle 0% • City 0% • Cruise 0% • 80+ 0%");
        drivingLegendText.setTextColor(Color.parseColor("#A5AEBD"));
        drivingLegendText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        LinearLayout.LayoutParams dlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlLp.topMargin = dp(4);
        drivingLegendText.setLayoutParams(dlLp);
        pane.addView(drivingLegendText);

        ScrollView detailScroll = new ScrollView(this);
        LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        dsLp.topMargin = dp(6);
        detailScroll.setLayoutParams(dsLp);

        detailMetricsText = new TextView(this);
        detailMetricsText.setText("Tap \"Analyze Trips\" to load your recorded .csv trips.");
        detailMetricsText.setTextColor(Color.parseColor("#E6EAF0"));
        detailMetricsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        detailMetricsText.setLineSpacing(dp(3), 1.0f);
        detailScroll.addView(detailMetricsText);
        pane.addView(detailScroll);
        return pane;
    }

    private LinearLayout buildFuelPane() {
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        fuelSummaryText = new TextView(this);
        fuelSummaryText.setText("Recent trip fuel cost (₹)");
        fuelSummaryText.setTextColor(Color.parseColor("#A5AEBD"));
        fuelSummaryText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams fsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fsLp.topMargin = dp(8);
        fuelSummaryText.setLayoutParams(fsLp);
        pane.addView(fuelSummaryText);

        fuelChartView = new FuelChartView(this);
        LinearLayout.LayoutParams fcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        fcLp.topMargin = dp(6);
        fuelChartView.setLayoutParams(fcLp);
        pane.addView(fuelChartView);
        return pane;
    }

    private LinearLayout buildGaragePane() {
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        TextView hint = new TextView(this);
        hint.setText("Tap any item to update due date (YYYY-MM-DD)");
        hint.setTextColor(Color.parseColor("#8A93A2"));
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hLp.topMargin = dp(8);
        hint.setLayoutParams(hLp);
        pane.addView(hint);

        ScrollView scroll = new ScrollView(this);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sLp.topMargin = dp(6);
        scroll.setLayoutParams(sLp);

        garageListContainer = new LinearLayout(this);
        garageListContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(garageListContainer);
        pane.addView(scroll);

        refreshGarageCards();
        return pane;
    }

    private void refreshGarageCards() {
        if (garageListContainer == null) return;
        garageListContainer.removeAllViews();
        LocalDate today = LocalDate.now();
        for (int i = 0; i < GARAGE_KEYS.length; i++) {
            final String key = GARAGE_KEYS[i];
            final String label = GARAGE_LABELS[i];
            String dueStr = prefs.getString("garage_due_" + key, "");

            String badgeText = "Set Date";
            String badgeBg = "#262B34";
            int badgeColor = Color.parseColor("#A5AEBD");
            String sub = "No due date set";

            if (!dueStr.isEmpty()) {
                try {
                    LocalDate due = LocalDate.parse(dueStr);
                    long days = ChronoUnit.DAYS.between(today, due);
                    sub = "Due: " + dueStr;
                    if (days < 0) {
                        badgeText = "Overdue";
                        badgeBg = "#4A1E24";
                        badgeColor = Color.parseColor("#FF8A80");
                    } else if (days <= 30) {
                        badgeText = days + "d left";
                        badgeBg = "#423615";
                        badgeColor = Color.parseColor("#FFD740");
                    } else {
                        badgeText = "OK";
                        badgeBg = "#173A2A";
                        badgeColor = Color.parseColor("#69F0AE");
                    }
                } catch (Exception ignored) {
                    sub = "Date: " + dueStr;
                }
            }

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(10), dp(8), dp(10), dp(8));
            card.setBackground(makeBorderedBg("#1E242E", "#2A3441", 8));
            LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cLp.bottomMargin = dp(6);
            card.setLayoutParams(cLp);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            left.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView title = new TextView(this);
            title.setText(label);
            title.setTextColor(Color.WHITE);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            left.addView(title);

            TextView subTv = new TextView(this);
            subTv.setText(sub);
            subTv.setTextColor(Color.parseColor("#8A93A2"));
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            left.addView(subTv);
            card.addView(left);

            TextView badge = new TextView(this);
            badge.setText(badgeText);
            badge.setTextColor(badgeColor);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setPadding(dp(8), dp(4), dp(8), dp(4));
            badge.setBackground(makeRoundedBg(badgeBg, 6));
            card.addView(badge);

            card.setOnClickListener(v -> promptGarageDate(key, label, dueStr));
            garageListContainer.addView(card);
        }
    }

    private void promptGarageDate(String key, String label, String current) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));

        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("YYYY-MM-DD (e.g. " + LocalDate.now().plusMonths(6).format(DateTimeFormatter.ISO_LOCAL_DATE) + ")");
        input.setText(current);
        box.addView(input);

        new AlertDialog.Builder(this)
                .setTitle(label + " Due Date")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save", (d, w) -> {
                    prefs.edit().putString("garage_due_" + key, input.getText().toString().trim()).apply();
                    refreshGarageCards();
                })
                .show();
    }

    private LinearLayout buildReplayControlsRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        row.setLayoutParams(lp);

        playReplayBtn = makeSmallButton("▶ Play", "#242D3A", Color.parseColor("#00E5FF"));
        LinearLayout.LayoutParams pbLp = (LinearLayout.LayoutParams) playReplayBtn.getLayoutParams();
        pbLp.leftMargin = 0;
        playReplayBtn.setOnClickListener(v -> toggleReplay());
        row.addView(playReplayBtn);

        replaySeekBar = new SeekBar(this);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sbLp.leftMargin = dp(6);
        sbLp.rightMargin = dp(6);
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
                replayReadoutText.setText(String.format(Locale.US, "%d/%d • %.0f km/h", progress + 1, total, spd));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { stopReplay(); }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        row.addView(replaySeekBar);

        replayReadoutText = new TextView(this);
        replayReadoutText.setText("0/0 • 0 km/h");
        replayReadoutText.setTextColor(Color.parseColor("#A5AEBD"));
        replayReadoutText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        row.addView(replayReadoutText);
        return row;
    }

    private LinearLayout buildRouteActionsRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        row.setLayoutParams(lp);

        Button cardBtn = makeSmallButton("Trip Card", "#242D3A", Color.WHITE);
        cardBtn.setOnClickListener(v -> showShareableTripCard());
        row.addView(cardBtn);

        Button mapsBtn = makeSmallButton("Open in Maps", "#00E5FF", Color.parseColor("#0B0D10"));
        mapsBtn.setTypeface(Typeface.DEFAULT_BOLD);
        mapsBtn.setOnClickListener(v -> openSelectedTripInGoogleMaps());
        row.addView(mapsBtn);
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

    private LinearLayout makeMetricsHeaderRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        detailTitleText = makeSectionHeader("TRIP METRICS");
        detailTitleText.setSingleLine(true);
        detailTitleText.setEllipsize(TextUtils.TruncateAt.END);
        detailTitleText.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(detailTitleText);

        Button renameBtn = makeSmallButton("Rename", "#242D3A", Color.parseColor("#E6EAF0"));
        renameBtn.setOnClickListener(v -> promptRenameSelectedTrip());
        row.addView(renameBtn);

        Button deleteBtn = makeSmallButton("Delete", "#3B2024", Color.parseColor("#FF8A80"));
        deleteBtn.setOnClickListener(v -> confirmDeleteSelectedTrip());
        row.addView(deleteBtn);
        return row;
    }

    private void updateFilterButtonStyles() {
        for (Map.Entry<DateFilter, Button> entry : filterButtons.entrySet()) {
            boolean selected = entry.getKey() == activeFilter;
            entry.getValue().setBackground(makeRoundedBg(selected ? "#00E5FF" : "#242D3A", 14));
            entry.getValue().setTextColor(selected ? Color.parseColor("#0B0D10") : Color.parseColor("#E6EAF0"));
        }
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
            statusText.setText("Storage permission denied — cannot read trip CSV files.");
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
                    statusText.setText("Deleted trip " + target.fileName);
                })
                .show();
    }

    private void exportSummaryCsv() {
        List<TripParser.TripStats> trips = getFilteredTrips();
        if (trips.isEmpty()) {
            statusText.setText("No trips to export.");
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
                mainHandler.post(() -> statusText.setText("Exported " + trips.size() + " trip(s) → /sdcard/GPSLogger/trip_summary.csv"));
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
                fetchPriceBtn.setText("Fetch Price");
                if (price > 0) {
                    suppressWatcher = true;
                    dieselPriceInput.setText(String.format(Locale.US, "%.2f", price));
                    suppressWatcher = false;
                    String stamp = TripParser.formatTime(System.currentTimeMillis());
                    prefs.edit()
                            .putFloat(KEY_DIESEL_PRICE, (float) price)
                            .putString(KEY_PRICE_UPDATED, "Live " + stamp)
                            .apply();
                    updateCacheLabel("Live " + stamp);
                    statusText.setText(String.format(Locale.US, "Delhi Diesel: ₹%.2f/L", price));
                } else {
                    statusText.setText("Offline or fetch failed — using cached ₹/L");
                }
            });
        });
    }

    private void updateCacheLabel(String text) {
        TextView cacheInfo = getWindow().getDecorView().findViewWithTag("cacheInfo");
        if (cacheInfo != null) {
            cacheInfo.setText("  " + text);
        }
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
            String extra = summary.removedShortTrips > 0
                    ? String.format(Locale.US, " • %d short (<200m) removed", summary.removedShortTrips)
                    : "";
            statusText.setText(String.format(Locale.US, "No valid trips found (%d ms%s)", elapsedMs, extra));
            updateKpiTiles(0, 0, 0, 0, 0, 0, 0, 0);
            routePreviewView.setRoute(null, null);
            detailTitleText.setText("TRIP METRICS");
            detailMetricsText.setText("No .csv trip files >= 200 m found yet.\n\nTrips are logged automatically outdoors when driving.");
            return;
        }

        String extra = summary.removedShortTrips > 0
                ? String.format(Locale.US, " • %d <200m removed", summary.removedShortTrips)
                : "";
        statusText.setText(String.format(Locale.US, "Analyzed %d trip(s) in %d ms (saved%s)",
                summary.trips.size(), elapsedMs, extra));
        if (selectedTrip == null || !summary.trips.contains(selectedTrip)) {
            selectedTrip = summary.trips.get(0);
        }
        refreshCostDisplay();
    }

    private void updateKpiTiles(int count, double dist, long dur, long mov, double avg, double peak, double fuelL, double costInr) {
        if (kpiDistVal != null) {
            kpiDistVal.setText(String.format(Locale.US, "%.1f km", dist));
            kpiDistSub.setText(count + (count == 1 ? " trip" : " trips"));
            kpiTimeVal.setText(TripParser.formatDuration(dur));
            kpiTimeSub.setText("Mov " + TripParser.formatDuration(mov));
            kpiSpeedVal.setText(String.format(Locale.US, "%.1f km/h", avg));
            kpiSpeedSub.setText(String.format(Locale.US, "Peak %.0f", peak));
            kpiCostVal.setText(String.format(Locale.US, "₹%.0f", costInr));
            kpiCostSub.setText(String.format(Locale.US, "%.2f L", fuelL));
            double perKm = dist > 0 ? costInr / dist : 0.0;
            kpiPerKmVal.setText(String.format(Locale.US, "₹%.2f/km", perKm));
            kpiPerKmSub.setText(String.format(Locale.US, "%.1f km/L", getMileageKmpl()));
        } else if (summaryValueText != null) {
            summaryValueText.setText(String.format(Locale.US,
                    "Trips (%s): %d • %.2f km • %s • ₹%.0f",
                    activeFilter.label, count, dist, TripParser.formatDuration(dur), costInr));
        }
    }

    private void refreshCostDisplay() {
        stopReplay();
        List<TripParser.TripStats> filtered = getFilteredTrips();
        if (filtered.isEmpty()) {
            selectedTrip = null;
            tripListContainer.removeAllViews();
            updateKpiTiles(0, 0, 0, 0, 0, 0, 0, 0);
            routePreviewView.setRoute(null, null);
            detailTitleText.setText("TRIP METRICS");
            detailMetricsText.setText("No trips in \"" + activeFilter.label + "\" range.");
            if (fuelChartView != null) fuelChartView.setEntries(null);
            return;
        }

        if (selectedTrip == null || !filtered.contains(selectedTrip)) {
            selectedTrip = filtered.get(0);
        }

        double totalDist = 0, totalFuelL = 0, totalCostInr = 0, peakSpeed = 0;
        long totalDur = 0, totalMov = 0;
        List<FuelChartView.BarEntry> chartEntries = new ArrayList<>();

        for (int i = filtered.size() - 1; i >= 0; i--) {
            TripParser.TripStats trip = filtered.get(i);
            double m = trip.mileageKmpl > 0 ? trip.mileageKmpl : getMileageKmpl();
            double p = trip.dieselPriceInr > 0 ? trip.dieselPriceInr : getDieselPriceInr();
            double f = trip.distanceKm / m;
            double c = f * p;
            totalDist += trip.distanceKm;
            totalDur += trip.durationMs;
            totalMov += trip.movingTimeMs;
            if (trip.maxSpeedKmh > peakSpeed) peakSpeed = trip.maxSpeedKmh;
            totalFuelL += f;
            totalCostInr += c;

            String shortLbl = trip.displayTitle();
            if (shortLbl.length() > 6) shortLbl = shortLbl.substring(0, 6);
            chartEntries.add(new FuelChartView.BarEntry(shortLbl, c, trip.distanceKm));
        }
        double overallAvg = totalDur > 0 ? totalDist / (totalDur / 3600000.0) : 0.0;

        updateKpiTiles(filtered.size(), totalDist, totalDur, totalMov, overallAvg, peakSpeed, totalFuelL, totalCostInr);
        if (fuelChartView != null) {
            fuelChartView.setEntries(chartEntries);
            double perKm = totalDist > 0 ? totalCostInr / totalDist : 0.0;
            fuelSummaryText.setText(String.format(Locale.US,
                    "%d trips • %.2f L • ₹%.0f total (₹%.2f/km)", filtered.size(), totalFuelL, totalCostInr, perKm));
        }

        tripListContainer.removeAllViews();
        for (TripParser.TripStats trip : filtered) {
            double m = trip.mileageKmpl > 0 ? trip.mileageKmpl : getMileageKmpl();
            double p = trip.dieselPriceInr > 0 ? trip.dieselPriceInr : getDieselPriceInr();
            double tripCost = (trip.distanceKm / m) * p;
            boolean isSelected = (trip == selectedTrip);

            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(10), dp(8), dp(10), dp(7));
            card.setBackground(makeBorderedBg(
                    isSelected ? "#222C3A" : "#181E27",
                    isSelected ? "#00E5FF" : "#26303D", 8));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(7);
            card.setLayoutParams(rLp);

            LinearLayout topRow = new LinearLayout(this);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView t1 = new TextView(this);
            t1.setText(trip.displayTitle());
            t1.setTextColor(Color.WHITE);
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            t1.setSingleLine(true);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            t1.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            topRow.addView(t1);

            TextView distPill = new TextView(this);
            distPill.setText(String.format(Locale.US, "%.1f km", trip.distanceKm));
            distPill.setTextColor(Color.parseColor("#00E5FF"));
            distPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            distPill.setTypeface(Typeface.DEFAULT_BOLD);
            distPill.setPadding(dp(6), dp(2), dp(6), dp(2));
            distPill.setBackground(makeRoundedBg("#12232D", 5));
            topRow.addView(distPill);

            TextView costPill = new TextView(this);
            costPill.setText(String.format(Locale.US, "₹%.0f", tripCost));
            costPill.setTextColor(Color.parseColor("#69F0AE"));
            costPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            costPill.setTypeface(Typeface.DEFAULT_BOLD);
            costPill.setPadding(dp(6), dp(2), dp(6), dp(2));
            costPill.setBackground(makeRoundedBg("#132921", 5));
            LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cpLp.leftMargin = dp(4);
            costPill.setLayoutParams(cpLp);
            topRow.addView(costPill);
            card.addView(topRow);

            TextView t2 = new TextView(this);
            t2.setText(String.format(Locale.US, "%s • Avg %.0f • Max %.0f km/h • %d stops",
                    TripParser.formatDuration(trip.durationMs), trip.avgMovingSpeedKmh, trip.maxSpeedKmh, trip.stopCount));
            t2.setTextColor(Color.parseColor("#A5AEBD"));
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            LinearLayout.LayoutParams t2Lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            t2Lp.topMargin = dp(3);
            t2.setLayoutParams(t2Lp);
            card.addView(t2);

            LinearLayout miniBar = new LinearLayout(this);
            miniBar.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(4));
            mbLp.topMargin = dp(5);
            miniBar.setLayoutParams(mbLp);
            populateDrivingBar(miniBar, trip);
            card.addView(miniBar);

            card.setOnClickListener(v -> {
                selectedTrip = trip;
                refreshCostDisplay();
            });
            tripListContainer.addView(card);
        }

        showTripDetail(selectedTrip);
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
        routePreviewView.setRoute(trip.routeLatLon, trip.routeSpeedsKmh);

        if (replaySeekBar != null && trip.routeLatLon != null && trip.routeLatLon.length >= 2) {
            int pts = trip.routeLatLon.length / 2;
            replaySeekBar.setMax(Math.max(1, pts - 1));
            replaySeekBar.setProgress(0);
            float spd0 = (trip.routeSpeedsKmh != null && trip.routeSpeedsKmh.length > 0) ? trip.routeSpeedsKmh[0] : 0f;
            replayReadoutText.setText(String.format(Locale.US, "1/%d • %.0f km/h", pts, spd0));
        }

        long totalBuckets = Math.max(1L, trip.stoppedTimeMs + trip.cityTimeMs + trip.cruisingTimeMs + trip.fastTimeMs);
        int pctStop = (int) Math.round(trip.stoppedTimeMs * 100.0 / totalBuckets);
        int pctCity = (int) Math.round(trip.cityTimeMs * 100.0 / totalBuckets);
        int pctCruise = (int) Math.round(trip.cruisingTimeMs * 100.0 / totalBuckets);
        int pctFast = (int) Math.round(trip.fastTimeMs * 100.0 / totalBuckets);

        if (drivingBarContainer != null) {
            populateDrivingBar(drivingBarContainer, trip);
            drivingLegendText.setText(String.format(Locale.US,
                    "Idle %d%% • City %d%% • Cruise %d%% • 80+ %d%%  |  ₹%.2f/km",
                    pctStop, pctCity, pctCruise, pctFast, perKm));
        }

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "File:  %s\n", trip.fileName));
        sb.append(String.format(Locale.US, "Start: %s  (%.5f, %.5f)\n",
                TripParser.formatTime(trip.startEpochMs), trip.startLat, trip.startLon));
        sb.append(String.format(Locale.US, "End:   %s  (%.5f, %.5f)\n\n",
                TripParser.formatTime(trip.endEpochMs), trip.endLat, trip.endLon));
        sb.append(String.format(Locale.US, "Distance:           %.2f km\n", trip.distanceKm));
        sb.append(String.format(Locale.US, "Est. Diesel Used:   %.2f L  (at %.1f km/L)\n", fuelL, m));
        sb.append(String.format(Locale.US, "Est. Diesel Cost:   ₹%.2f  (₹%.2f/km @ ₹%.2f/L)\n", costInr, perKm, p));
        sb.append(String.format(Locale.US, "Duration:           %s  (Moving: %s, Idle: %s)\n",
                TripParser.formatDuration(trip.durationMs),
                TripParser.formatDuration(trip.movingTimeMs),
                TripParser.formatDuration(trip.stoppedTimeMs)));
        sb.append(String.format(Locale.US, "Speeds (Max/Mov/Avg): %.1f / %.1f / %.1f km/h\n",
                trip.maxSpeedKmh, trip.avgMovingSpeedKmh, trip.avgSpeedKmh));
        sb.append(String.format(Locale.US, "Stops (>=15s):      %d  (Longest: %s)\n",
                trip.stopCount, TripParser.formatDuration(trip.longestStopMs)));
        if (trip.hasAltitude) {
            sb.append(String.format(Locale.US, "Altitude (Min/Max): %.0f m / %.0f m  (Gain: +%.0f m)\n",
                    trip.minAltitudeM, trip.maxAltitudeM, trip.elevationGainM));
        }
        sb.append(String.format(Locale.US, "GPS Quality:        %d pts  •  Acc %.1f m  •  Sats %.1f",
                trip.pointCount, trip.avgAccuracyM, trip.avgSatellites));

        detailMetricsText.setText(sb.toString());
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#A5AEBD"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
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

    private Button makePillButton(String text, boolean selected) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(selected ? Color.parseColor("#0B0D10") : Color.parseColor("#E6EAF0"));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setPadding(dp(12), dp(5), dp(12), dp(5));
        b.setMinimumHeight(0);
        b.setMinHeight(0);
        b.setMinimumWidth(0);
        b.setMinWidth(0);
        b.setBackground(makeRoundedBg(selected ? "#00E5FF" : "#242D3A", 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(5);
        b.setLayoutParams(lp);
        return b;
    }

    private EditText makeNumericInput(String initial) {
        EditText et = new EditText(this);
        et.setText(initial);
        et.setTextColor(Color.WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setSingleLine(true);
        et.setGravity(Gravity.CENTER);
        et.setSelectAllOnFocus(true);
        et.setPadding(dp(8), dp(4), dp(8), dp(4));
        et.setBackground(makeBorderedBg("#12161D", "#26303D", 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        et.setLayoutParams(lp);
        return et;
    }

    private TextView makeSectionHeader(String label) {
        TextView hdr = new TextView(this);
        hdr.setText(label);
        hdr.setTextColor(Color.parseColor("#00E5FF"));
        hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hdr.setTypeface(Typeface.DEFAULT_BOLD);
        return hdr;
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(11), dp(9), dp(11), dp(9));
        card.setBackground(makeBorderedBg("#181E27", "#26303D", 10));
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
            statusText.setText("Analyze and select a trip first.");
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
                statusText.setText("Unable to open Google Maps.");
            }
        }
    }
}
