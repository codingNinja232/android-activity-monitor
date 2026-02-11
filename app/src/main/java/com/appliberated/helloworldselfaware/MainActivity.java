/*
 * Copyright (C) 2017-2025 Appliberated
 * https://www.appliberated.com
 *
 * Licensed under the MIT License.
 * See LICENSE file in the project root for full license information.
 */

package com.appliberated.helloworldselfaware;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.AlarmClock;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * MainActivity: Monitors Wi-Fi and Location status in a background loop,
 * logging transitions and state changes to both the UI and local storage.
 */
public class MainActivity extends Activity implements View.OnLongClickListener {

    private static final int REQUEST_LOCATION_PERMISSION = 123;
    private static final String PREFERENCES_NAME = "AppMonitoringSettings";
    private static final String LOG_FILE_PREFIX = "wifi_location_log_";

    // Monitoring Configuration (Persisted)
    private String targetWifiSsid = "DhruvJio";
    private int monitorIntervalSeconds = 30;
    private float geofenceRadiusMeters = 500f;

    // Location coordinates (Persisted)
    private double homeLatitude = 0.0, homeLongitude = 0.0;
    private double workLatitude = 0.0, workLongitude = 0.0;

    // Runtime State tracking (Persisted to avoid duplicate logs on restart)
    private boolean isMonitoringActive = true;
    private boolean isCurrentlyAtHome = false;
    private boolean isCurrentlyAtWork = false;
    private String lastKnownWifiSsid = null;

    // UI Components
    private TextView landingHeaderTextView;
    private TextView liveStatusSummaryTextView;
    private TextView logConsoleTextView;
    private TextView permissionWarningTextView;
    private ScrollView logScrollView;
    private ImageButton settingsMenuButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        initializeUI();
        loadPersistedSettings();

        // Set the static title for the app
        landingHeaderTextView.setText("Activity Monitor");

        checkAndRequestPermissions();
        loadTodayLogHistory();
        startMonitoringLifecycle();
    }

    private void initializeUI() {
        landingHeaderTextView = findViewById(R.id.landing_text_view);
        liveStatusSummaryTextView = findViewById(R.id.current_status_text_view);
        logConsoleTextView = findViewById(R.id.log_text_view);
        permissionWarningTextView = findViewById(R.id.permission_error_text_view);
        logScrollView = findViewById(R.id.log_scroll_view);
        settingsMenuButton = findViewById(R.id.settings_button);

        logConsoleTextView.setOnLongClickListener(this);
        settingsMenuButton.setOnClickListener(v -> displaySettingsDialog());
    }

    private void loadPersistedSettings() {
        SharedPreferences prefs = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE);
        targetWifiSsid = prefs.getString("target_ssid", "DhruvJio");
        monitorIntervalSeconds = prefs.getInt("interval_sec", 30);
        geofenceRadiusMeters = prefs.getFloat("radius_meters", 500f);
        homeLatitude = Double.longBitsToDouble(prefs.getLong("home_lat", Double.doubleToLongBits(0.0)));
        homeLongitude = Double.longBitsToDouble(prefs.getLong("home_long", Double.doubleToLongBits(0.0)));
        workLatitude = Double.longBitsToDouble(prefs.getLong("work_lat", Double.doubleToLongBits(0.0)));
        workLongitude = Double.longBitsToDouble(prefs.getLong("work_long", Double.doubleToLongBits(0.0)));

        // Load state to prevent redundant logging on restart
        lastKnownWifiSsid = prefs.getString("last_ssid_state", null);
        isCurrentlyAtHome = prefs.getBoolean("is_at_home_state", false);
        isCurrentlyAtWork = prefs.getBoolean("is_at_work_state", false);
    }

    private void saveCurrentSettings() {
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                .putString("target_ssid", targetWifiSsid)
                .putInt("interval_sec", monitorIntervalSeconds)
                .putFloat("radius_meters", geofenceRadiusMeters)
                .putLong("home_lat", Double.doubleToLongBits(homeLatitude))
                .putLong("home_long", Double.doubleToLongBits(homeLongitude))
                .putLong("work_lat", Double.doubleToLongBits(workLatitude))
                .putLong("work_long", Double.doubleToLongBits(workLongitude))
                .apply();
    }

    private void saveCurrentMonitoringState() {
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                .putString("last_ssid_state", lastKnownWifiSsid)
                .putBoolean("is_at_home_state", isCurrentlyAtHome)
                .putBoolean("is_at_work_state", isCurrentlyAtWork)
                .apply();
    }

    /**
     * Overriding back button behavior.
     * Using Intent.ACTION_MAIN to reliably minimize the app across all Android versions.
     */
    @Override
    public void onBackPressed() {
        Intent startMain = new Intent(Intent.ACTION_MAIN);
        startMain.addCategory(Intent.CATEGORY_HOME);
        startMain.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(startMain);
    }

    private void displaySettingsDialog() {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null);

        EditText ssidInput = dialogView.findViewById(R.id.ssid_edit_text);
        EditText intervalInput = dialogView.findViewById(R.id.interval_edit_text);
        EditText radiusInput = dialogView.findViewById(R.id.radius_edit_text);
        EditText homeLatInput = dialogView.findViewById(R.id.home_lat_edit_text);
        EditText homeLongInput = dialogView.findViewById(R.id.home_long_edit_text);
        EditText workLatInput = dialogView.findViewById(R.id.work_lat_edit_text);
        EditText workLongInput = dialogView.findViewById(R.id.work_long_edit_text);

        dialogView.findViewById(R.id.btn_set_home_current).setOnClickListener(v ->
                populateCoordinatesFromGPS(homeLatInput, homeLongInput));
        dialogView.findViewById(R.id.btn_set_work_current).setOnClickListener(v ->
                populateCoordinatesFromGPS(workLatInput, workLongInput));

        ssidInput.setText(targetWifiSsid);
        intervalInput.setText(String.valueOf(monitorIntervalSeconds));
        radiusInput.setText(String.valueOf(geofenceRadiusMeters));
        homeLatInput.setText(String.valueOf(homeLatitude));
        homeLongInput.setText(String.valueOf(homeLongitude));
        workLatInput.setText(String.valueOf(workLatitude));
        workLongInput.setText(String.valueOf(workLongitude));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Monitoring Configuration")
                .setView(dialogView)
                .setPositiveButton("Save", (d, id) -> {
                    try {
                        targetWifiSsid = ssidInput.getText().toString();
                        monitorIntervalSeconds = Integer.parseInt(intervalInput.getText().toString());
                        geofenceRadiusMeters = Float.parseFloat(radiusInput.getText().toString());
                        homeLatitude = Double.parseDouble(homeLatInput.getText().toString());
                        homeLongitude = Double.parseDouble(homeLongInput.getText().toString());
                        workLatitude = Double.parseDouble(workLatInput.getText().toString());
                        workLongitude = Double.parseDouble(workLongInput.getText().toString());
                        saveCurrentSettings();
                        logEvent("Configuration manually updated");
                    } catch (NumberFormatException e) {
                        Toast.makeText(this, "Save failed: Invalid number format", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .create();

        dialogView.findViewById(R.id.clear_logs_button).setOnClickListener(v -> {
            performLogFileCleanup();
            dialog.dismiss();
        });

        dialog.show();
    }

    private void populateCoordinatesFromGPS(EditText latField, EditText longField) {
        Location current = fetchBestAvailableLocation();
        if (current != null) {
            latField.setText(String.valueOf(current.getLatitude()));
            longField.setText(String.valueOf(current.getLongitude()));
        } else {
            Toast.makeText(this, "Unable to fetch location. Check GPS/Permissions.", Toast.LENGTH_SHORT).show();
        }
    }

    private Location fetchBestAvailableLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null;
        LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        return (lm != null) ? lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER) : null;
    }

    private void checkAndRequestPermissions() {
        List<String> permissionsNeeded = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            permissionsNeeded.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                permissionsNeeded.add(Manifest.permission.ACCESS_BACKGROUND_LOCATION);
            }
        }

        if (!permissionsNeeded.isEmpty()) {
            permissionWarningTextView.setVisibility(View.VISIBLE);
            requestPermissions(permissionsNeeded.toArray(new String[0]), REQUEST_LOCATION_PERMISSION);
        } else {
            permissionWarningTextView.setVisibility(View.GONE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQUEST_LOCATION_PERMISSION) {
            boolean allGranted = true;
            for (int result : grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
            permissionWarningTextView.setVisibility(allGranted ? View.GONE : View.VISIBLE);
        }
    }

    private void startMonitoringLifecycle() {
        new Thread(() -> {
            while (isMonitoringActive) {
                processMonitoringCycle();
                try {
                    Thread.sleep(monitorIntervalSeconds * 1000L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }).start();
    }

    private void processMonitoringCycle() {
        final String currentSsid = fetchConnectedWifiSsid();
        final String timestamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date());

        StringBuilder logEntryBuilder = new StringBuilder("[" + timestamp + "]");
        boolean stateChanged = false;

        // Wi-Fi State Analysis
        if (currentSsid == null) {
            if (lastKnownWifiSsid != null) {
                logEntryBuilder.append("\nState: DISCONNECTED from Wi-Fi\nLast SSID: ").append(lastKnownWifiSsid);
                lastKnownWifiSsid = null;
                stateChanged = true;
                saveCurrentMonitoringState();
            }
        } else if (!currentSsid.equals(lastKnownWifiSsid)) {
            boolean isTarget = currentSsid.equals("\"" + targetWifiSsid + "\"") || currentSsid.equals(targetWifiSsid);
            logEntryBuilder.append("\nState: ").append(isTarget ? "CONNECTED to target" : "CONNECTED to different network")
                           .append("\nSSID: ").append(currentSsid);
            lastKnownWifiSsid = currentSsid;
            stateChanged = true;
            saveCurrentMonitoringState();
        }

        // Geofence Analysis
        String geofenceAlert = analyzeGeofenceTransitions();
        if (geofenceAlert != null) {
            logEntryBuilder.append("\n").append(geofenceAlert);
            stateChanged = true;
            saveCurrentMonitoringState();
        }

        // Finalize Log & Update UI
        final String logEntry = logEntryBuilder.toString();
        final String locationLabel = isCurrentlyAtHome ? "Home" : (isCurrentlyAtWork ? "Work" : "Unknown");

        runOnUiThread(() -> liveStatusSummaryTextView.setText(String.format("Loc: %s | Updated at: %s",
                locationLabel, timestamp)));

        if (stateChanged) {
            persistLogEntryToFile(logEntry);
            updateLogConsoleUI(logEntry);
        }
    }

    private String analyzeGeofenceTransitions() {
        Location current = fetchBestAvailableLocation();
        if (current == null) return null;

        StringBuilder alertBuilder = new StringBuilder();

        float[] distHome = new float[1];
        Location.distanceBetween(current.getLatitude(), current.getLongitude(), homeLatitude, homeLongitude, distHome);
        boolean atHomeNow = distHome[0] < geofenceRadiusMeters;
        if (atHomeNow != isCurrentlyAtHome) {
            isCurrentlyAtHome = atHomeNow;
            alertBuilder.append(isCurrentlyAtHome ? ">> Entered HOME area" : "<< Left HOME area");
        }

        float[] distWork = new float[1];
        Location.distanceBetween(current.getLatitude(), current.getLongitude(), workLatitude, workLongitude, distWork);
        boolean atWorkNow = distWork[0] < geofenceRadiusMeters;
        if (atWorkNow != isCurrentlyAtWork) {
            if (alertBuilder.length() > 0) alertBuilder.append("\n");
            isCurrentlyAtWork = atWorkNow;
            alertBuilder.append(isCurrentlyAtWork ? ">> Entered WORK area" : "<< Left WORK area");

            // Set alarm when entering Work area
            if (isCurrentlyAtWork) {
                setWorkAlarm();
            }
        }

        return alertBuilder.length() > 0 ? alertBuilder.toString() : null;
    }

    private void setWorkAlarm() {
        Calendar calendar = Calendar.getInstance();
        calendar.add(Calendar.HOUR_OF_DAY, 6);

        int hour = calendar.get(Calendar.HOUR_OF_DAY);
        int minute = calendar.get(Calendar.MINUTE);

        Intent intent = new Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Leave for home")
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true);

        // Always log that we are attempting to set the alarm
        logEvent("Attempting to set work alarm for: " + hour + ":" + String.format("%02d", minute));

        try {
            startActivity(intent);
            logEvent("Alarm intent sent to system.");
        } catch (Exception e) {
            logEvent("CRITICAL ERROR: Failed to set alarm. " + e.getMessage());
        }
    }

    private String fetchConnectedWifiSsid() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null;
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            WifiInfo info = wm.getConnectionInfo();
            if (info != null) {
                String ssid = info.getSSID();
                return (ssid == null || ssid.equals("<unknown ssid>")) ? null : ssid;
            }
        }
        return null;
    }

    private void logEvent(String message) {
        String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(new Date());
        String entry = "[" + ts + "]\n" + message;
        persistLogEntryToFile(entry);
        updateLogConsoleUI(entry);
    }

    private void persistLogEntryToFile(String entry) {
        File logFile = new File(getFilesDir(), getDailyLogFileName());
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(logFile, true))) {
            writer.write(entry + "\n--------------------\n");
        } catch (IOException ignored) {}
    }

    private void updateLogConsoleUI(String entry) {
        runOnUiThread(() -> {
            logConsoleTextView.append(entry + "\n--------------------\n");
            logScrollView.post(() -> logScrollView.fullScroll(View.FOCUS_DOWN));
        });
    }

    private void loadTodayLogHistory() {
        File logFile = new File(getFilesDir(), getDailyLogFileName());
        if (!logFile.exists()) return;

        try (BufferedReader reader = new BufferedReader(new FileReader(logFile))) {
            StringBuilder history = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) history.append(line).append("\n");
            logConsoleTextView.setText(history.toString());
            logScrollView.post(() -> logScrollView.fullScroll(View.FOCUS_DOWN));
        } catch (IOException ignored) {}
    }

    private void performLogFileCleanup() {
        File logFile = new File(getFilesDir(), getDailyLogFileName());
        if (logFile.exists() && logFile.delete()) {
            logConsoleTextView.setText("");
            Toast.makeText(this, "Daily log cleared successfully", Toast.LENGTH_SHORT).show();
        }
    }

    private String getDailyLogFileName() {
        String dateStamp = new SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(new Date());
        return LOG_FILE_PREFIX + dateStamp + ".log";
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        isMonitoringActive = false;
    }

    @Override
    public boolean onLongClick(View view) {
        Utils.copyText(this, "Copied log", logConsoleTextView.getText());
        Toast.makeText(getApplicationContext(), "Log content copied to clipboard", Toast.LENGTH_SHORT).show();
        return true;
    }
}
