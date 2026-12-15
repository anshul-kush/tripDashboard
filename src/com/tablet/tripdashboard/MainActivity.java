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
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight on-demand Trip Dashboard optimized for landscape car tablet use.
 * Persists analyzed trips across restarts and prompts for current mileage on each Analyze run.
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

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private SharedPreferences prefs;
    private Button analyzeBtn;
    private Button fetchPriceBtn;
    private EditText mileageInput;
    private EditText dieselPriceInput;
    private TextView statusText;
    private TextView summaryValueText;
    private LinearLayout tripListContainer;
    private TextView detailTitleText;
    private TextView detailMetricsText;
    private RoutePreviewView routePreviewView;

    private TripParser.DashboardSummary lastSummary;
    private TripParser.TripStats selectedTrip;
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
        root.setBackgroundColor(Color.parseColor("#121417"));
        root.setPadding(dp(14), dp(10), dp(14), dp(10));

        // Top Bar: Title + Inline Summary + Analyze Button
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(12), dp(8), dp(12), dp(8));
        topBar.setBackground(makeRoundedBg("#1B1F26", 10));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, wideLandscape ? 0.85f : 1f));

        TextView title = new TextView(this);
        title.setText("Trip Dashboard");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(title);

        statusText = new TextView(this);
        statusText.setText("Idle — /sdcard/GPSLogger");
        statusText.setTextColor(Color.parseColor("#8A93A2"));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        titleCol.addView(statusText);

        topBar.addView(titleCol);

        if (wideLandscape) {
            summaryValueText = new TextView(this);
            summaryValueText.setText("Tap Analyze Trips to process recorded drives.");
            summaryValueText.setTextColor(Color.parseColor("#E6EAF0"));
            summaryValueText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            summaryValueText.setPadding(dp(10), 0, dp(10), 0);
            summaryValueText.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.85f));
            topBar.addView(summaryValueText);
        }

        analyzeBtn = new Button(this);
        analyzeBtn.setText("Analyze Trips");
        analyzeBtn.setAllCaps(false);
        analyzeBtn.setTextColor(Color.parseColor("#0B0D10"));
        analyzeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        analyzeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        analyzeBtn.setPadding(dp(18), dp(8), dp(18), dp(8));
        analyzeBtn.setBackground(makeRoundedBg("#00E5FF", 10));
        analyzeBtn.setOnClickListener(v -> onAnalyzeClicked());
        topBar.addView(analyzeBtn);

        root.addView(topBar);

        // Fuel Bar: Car Mileage (km/L) + Delhi Diesel (₹/L) + Fetch Price button
        LinearLayout fuelBar = new LinearLayout(this);
        fuelBar.setOrientation(LinearLayout.HORIZONTAL);
        fuelBar.setGravity(Gravity.CENTER_VERTICAL);
        fuelBar.setPadding(dp(12), dp(6), dp(12), dp(6));
        fuelBar.setBackground(makeRoundedBg("#1B1F26", 10));
        LinearLayout.LayoutParams fbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fbLp.topMargin = dp(8);
        fuelBar.setLayoutParams(fbLp);

        fuelBar.addView(makeLabel("Current Mileage (km/L):"));
        mileageInput = makeNumericInput(String.format(Locale.US, "%.1f", getMileageKmpl()));
        fuelBar.addView(mileageInput);

        fuelBar.addView(makeLabel("    Delhi Diesel (₹/L):"));
        dieselPriceInput = makeNumericInput(String.format(Locale.US, "%.2f", getDieselPriceInr()));
        fuelBar.addView(dieselPriceInput);

        fetchPriceBtn = new Button(this);
        fetchPriceBtn.setText("Fetch Delhi Price");
        fetchPriceBtn.setAllCaps(false);
        fetchPriceBtn.setTextColor(Color.WHITE);
        fetchPriceBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        fetchPriceBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        fetchPriceBtn.setBackground(makeRoundedBg("#2C333F", 8));
        LinearLayout.LayoutParams fpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fpLp.leftMargin = dp(12);
        fetchPriceBtn.setLayoutParams(fpLp);
        fetchPriceBtn.setOnClickListener(v -> fetchDelhiDieselPrice());
        fuelBar.addView(fetchPriceBtn);

        String cachedUpdated = prefs.getString(KEY_PRICE_UPDATED, "Default/Cached");
        TextView cacheInfo = new TextView(this);
        cacheInfo.setText("  (" + cachedUpdated + ")");
        cacheInfo.setTextColor(Color.parseColor("#8A93A2"));
        cacheInfo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        cacheInfo.setTag("cacheInfo");
        fuelBar.addView(cacheInfo);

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
            sumLp.topMargin = dp(8);
            summaryCard.setLayoutParams(sumLp);

            summaryValueText = new TextView(this);
            summaryValueText.setText("Tap Analyze Trips to process recorded drives.");
            summaryValueText.setTextColor(Color.parseColor("#E6EAF0"));
            summaryValueText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            summaryCard.addView(summaryValueText);
            root.addView(summaryCard);
        }

        // Main Body: 3-column in landscape (Trips | Metrics | Route Preview)
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bodyLp.topMargin = dp(8);
        body.setLayoutParams(bodyLp);

        LinearLayout listCard = makeCard();
        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, wideLandscape ? 0.9f : 1f);
        leftLp.rightMargin = dp(8);
        listCard.setLayoutParams(leftLp);
        listCard.addView(makeSectionHeader("TRIPS (TAP TO INSPECT)"));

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
            LinearLayout metricsCard = makeCard();
            LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1.15f);
            midLp.rightMargin = dp(8);
            metricsCard.setLayoutParams(midLp);

            detailTitleText = makeSectionHeader("TRIP METRICS");
            metricsCard.addView(detailTitleText);

            ScrollView detailScroll = new ScrollView(this);
            LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            dsLp.topMargin = dp(6);
            detailScroll.setLayoutParams(dsLp);

            detailMetricsText = new TextView(this);
            detailMetricsText.setText("Tap \"Analyze Trips\" to load your recorded .csv trips.");
            detailMetricsText.setTextColor(Color.parseColor("#E6EAF0"));
            detailMetricsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            detailMetricsText.setLineSpacing(dp(4), 1.0f);
            detailScroll.addView(detailMetricsText);
            metricsCard.addView(detailScroll);
            body.addView(metricsCard);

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
            legend.setText("● Start   ● End   (Tap route to open in Maps)");
            legend.setTextColor(Color.parseColor("#8A93A2"));
            legend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            routeHdrRow.addView(legend);
            routeCard.addView(routeHdrRow);

            routePreviewView = new RoutePreviewView(this);
            LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            rpLp.topMargin = dp(6);
            routePreviewView.setLayoutParams(rpLp);
            routePreviewView.setOnClickListener(v -> openSelectedTripInGoogleMaps());
            routeCard.addView(routePreviewView);
            body.addView(routeCard);
        } else {
            LinearLayout detailCard = makeCard();
            detailCard.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1.25f));

            detailTitleText = makeSectionHeader("TRIP DETAILS");
            detailCard.addView(detailTitleText);

            routePreviewView = new RoutePreviewView(this);
            LinearLayout.LayoutParams rpLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(140));
            rpLp.topMargin = dp(6);
            routePreviewView.setLayoutParams(rpLp);
            routePreviewView.setOnClickListener(v -> openSelectedTripInGoogleMaps());
            detailCard.addView(routePreviewView);

            ScrollView detailScroll = new ScrollView(this);
            LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            dsLp.topMargin = dp(6);
            detailScroll.setLayoutParams(dsLp);

            detailMetricsText = new TextView(this);
            detailMetricsText.setText("Tap \"Analyze Trips\" to load your recorded .csv trips.");
            detailMetricsText.setTextColor(Color.parseColor("#E6EAF0"));
            detailMetricsText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            detailMetricsText.setLineSpacing(dp(4), 1.0f);
            detailScroll.addView(detailMetricsText);
            detailCard.addView(detailScroll);
            body.addView(detailCard);
        }

        root.addView(body);
        setContentView(root);
    }

    private void onAnalyzeClicked() {
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
            return;
        }
        promptMileageAndAnalyze();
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
            cacheInfo.setText("  (" + text + ")");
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
            statusText.setText(String.format(Locale.US, "No trip CSVs found (%d ms)", elapsedMs));
            summaryValueText.setText("Trips: 0  •  Folder: " + summary.sourceFolder);
            routePreviewView.setRoute(null);
            detailTitleText.setText("TRIP METRICS");
            detailMetricsText.setText("No .csv trip files with >= 2 GPS points found yet.\n\nTrips are logged automatically outdoors when driving.");
            return;
        }

        statusText.setText(String.format(Locale.US, "Analyzed %d trip(s) in %d ms (saved)", summary.trips.size(), elapsedMs));
        if (selectedTrip == null || !summary.trips.contains(selectedTrip)) {
            selectedTrip = summary.trips.get(0);
        }
        refreshCostDisplay();
    }

    private void refreshCostDisplay() {
        if (lastSummary == null || lastSummary.trips.isEmpty()) {
            return;
        }
        double totalFuelL = 0.0;
        double totalCostInr = 0.0;
        for (TripParser.TripStats trip : lastSummary.trips) {
            double m = trip.mileageKmpl > 0 ? trip.mileageKmpl : getMileageKmpl();
            double p = trip.dieselPriceInr > 0 ? trip.dieselPriceInr : getDieselPriceInr();
            double f = trip.distanceKm / m;
            totalFuelL += f;
            totalCostInr += f * p;
        }

        summaryValueText.setText(String.format(Locale.US,
                "Trips: %d  •  Total: %.2f km  •  Drive: %s (Moving: %s)\nAvg: %.1f km/h  •  Peak: %.1f km/h  •  Diesel: %.2f L (₹%.0f)",
                lastSummary.trips.size(),
                lastSummary.totalDistanceKm,
                TripParser.formatDuration(lastSummary.totalDurationMs),
                TripParser.formatDuration(lastSummary.totalMovingTimeMs),
                lastSummary.overallAvgSpeedKmh,
                lastSummary.peakSpeedKmh,
                totalFuelL,
                totalCostInr));

        tripListContainer.removeAllViews();
        for (TripParser.TripStats trip : lastSummary.trips) {
            double m = trip.mileageKmpl > 0 ? trip.mileageKmpl : getMileageKmpl();
            double p = trip.dieselPriceInr > 0 ? trip.dieselPriceInr : getDieselPriceInr();
            double tripCost = (trip.distanceKm / m) * p;

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(10), dp(8), dp(10), dp(8));
            row.setBackground(makeRoundedBg(trip == selectedTrip ? "#2D3644" : "#262B34", 8));
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(8);
            row.setLayoutParams(rLp);

            TextView t1 = new TextView(this);
            t1.setText(String.format(Locale.US, "%s  —  %.2f km  (₹%.0f)",
                    TripParser.formatTime(trip.startEpochMs), trip.distanceKm, tripCost));
            t1.setTextColor(Color.WHITE);
            t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            t1.setSingleLine(true);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(t1);

            TextView t2 = new TextView(this);
            t2.setText(String.format(Locale.US, "%s  •  Avg %.1f km/h  •  Max %.1f km/h",
                    TripParser.formatDuration(trip.durationMs), trip.avgMovingSpeedKmh, trip.maxSpeedKmh));
            t2.setTextColor(Color.parseColor("#A5AEBD"));
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            row.addView(t2);

            row.setOnClickListener(v -> {
                selectedTrip = trip;
                refreshCostDisplay();
            });
            tripListContainer.addView(row);
        }

        if (selectedTrip != null) {
            showTripDetail(selectedTrip);
        }
    }

    private void showTripDetail(TripParser.TripStats trip) {
        double m = trip.mileageKmpl > 0 ? trip.mileageKmpl : getMileageKmpl();
        double p = trip.dieselPriceInr > 0 ? trip.dieselPriceInr : getDieselPriceInr();
        double fuelL = trip.distanceKm / m;
        double costInr = fuelL * p;

        detailTitleText.setText("TRIP: " + trip.fileName);
        routePreviewView.setRoute(trip.routeLatLon);

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "Start: %s  (%.5f, %.5f)\n",
                TripParser.formatTime(trip.startEpochMs), trip.startLat, trip.startLon));
        sb.append(String.format(Locale.US, "End:   %s  (%.5f, %.5f)\n\n",
                TripParser.formatTime(trip.endEpochMs), trip.endLat, trip.endLon));
        sb.append(String.format(Locale.US, "Distance:           %.2f km\n", trip.distanceKm));
        sb.append(String.format(Locale.US, "Est. Diesel Used:   %.2f L  (at %.1f km/L)\n", fuelL, m));
        sb.append(String.format(Locale.US, "Est. Diesel Cost:   ₹%.2f  (at ₹%.2f/L)\n", costInr, p));
        sb.append(String.format(Locale.US, "Total Duration:     %s\n", TripParser.formatDuration(trip.durationMs)));
        sb.append(String.format(Locale.US, "Moving Time:        %s\n", TripParser.formatDuration(trip.movingTimeMs)));
        sb.append(String.format(Locale.US, "Stopped / Idle:     %s\n", TripParser.formatDuration(trip.stoppedTimeMs)));
        sb.append(String.format(Locale.US, "Max Speed:          %.1f km/h\n", trip.maxSpeedKmh));
        sb.append(String.format(Locale.US, "Avg Moving Speed:   %.1f km/h\n", trip.avgMovingSpeedKmh));
        sb.append(String.format(Locale.US, "Avg Overall Speed:  %.1f km/h\n", trip.avgSpeedKmh));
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

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#A5AEBD"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        return tv;
    }

    private EditText makeNumericInput(String initial) {
        EditText et = new EditText(this);
        et.setText(initial);
        et.setTextColor(Color.WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        et.setSingleLine(true);
        et.setGravity(Gravity.CENTER);
        et.setSelectAllOnFocus(true);
        et.setPadding(dp(10), dp(4), dp(10), dp(4));
        et.setBackground(makeRoundedBg("#262B34", 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(72), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(8);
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
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackground(makeRoundedBg("#1B1F26", 10));
        return card;
    }

    private GradientDrawable makeRoundedBg(String hexColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(Color.parseColor(hexColor));
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
