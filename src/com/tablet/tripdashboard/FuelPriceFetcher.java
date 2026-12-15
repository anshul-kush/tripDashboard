package com.tablet.tripdashboard;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * On-demand lightweight fetcher for current New Delhi diesel price (INR/litre).
 */
public final class FuelPriceFetcher {

    private static final String GOODRETURNS_URL =
            "https://www.goodreturns.in/diesel-price-in-new-delhi.html";
    private static final Pattern PRICE_PATTERN = Pattern.compile(
            "(?:Diesel[^0-9]{0,40}Rs\\.?\\s*|Rs\\.?\\s*)([6-9][0-9]\\.[0-9]{2}|1[0-4][0-9]\\.[0-9]{2})(?:/Ltr|\\s*per\\s*litre)",
            Pattern.CASE_INSENSITIVE);

    private FuelPriceFetcher() {
    }

    public static double fetchDelhiDieselPrice() {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(GOODRETURNS_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 10)");

            if (conn.getResponseCode() != 200) {
                return -1.0;
            }

            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder head = new StringBuilder();
                char[] buf = new char[2048];
                int total = 0;
                int n;
                while (total < 16384 && (n = reader.read(buf)) != -1) {
                    head.append(buf, 0, n);
                    total += n;
                    Matcher m = PRICE_PATTERN.matcher(head.toString());
                    if (m.find()) {
                        return Double.parseDouble(m.group(1));
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return -1.0;
    }
}
