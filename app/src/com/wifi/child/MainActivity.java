package com.wifi.child;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.WindowInsets;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.net.TrafficStats;
import org.json.JSONException;
import org.json.JSONObject;

public class MainActivity extends Activity {
  private WebView web;
  private long lastEnsure;
  private boolean consentShowing, adminAsked;

  public class Bridge {
    @JavascriptInterface public String snapshot() {
      synchronized (Usage.class) {
        Usage.account(MainActivity.this);
        SharedPreferences prefs = Usage.prefs(MainActivity.this);
        JSONObject data = new JSONObject();
        try {
          for (String key : new String[]{"limitGB", "usedBytes", "bonusPct", "tempUntil", "yellow", "orange"})
            data.put(key, prefs.getString(key, ""));
          data.put("locked", Usage.locked(MainActivity.this));
          data.put("midnightIn", Usage.millisToMidnight());
        } catch (JSONException e) { throw new IllegalStateException(e); }
        return data.toString();
      }
    }

    @JavascriptInterface public boolean checkPin(String pin) {
      return Usage.prefs(MainActivity.this).getString("parentPin", "1234").equals(pin);
    }

    @JavascriptInterface public void save(String json) throws JSONException {
      JSONObject values = new JSONObject(json);
      synchronized (Usage.class) {
        Usage.account(MainActivity.this);
        SharedPreferences.Editor edit = Usage.prefs(MainActivity.this).edit();
        for (String key : new String[]{"limitGB", "yellow", "orange", "bonusPct", "tempUntil", "parentPin"})
          if (values.has(key)) edit.putString(key, values.getString(key));
        edit.apply();
      }
      runOnUiThread(BlockVpnService::evaluateNow);
    }

    @JavascriptInterface public void resetToday() {
      Usage.resetToday(MainActivity.this);
      runOnUiThread(BlockVpnService::evaluateNow);
    }
  }

  // Parent/ADB setup: am start -n com.wifi.child/.MainActivity
  //   --es setLimitGB 3 --es setUsedPct 42 (existing PIN is preserved).
  private void applyExtras(Intent intent) {
    if (intent == null) return;
    String limitText = intent.getStringExtra("setLimitGB");
    String percentText = intent.getStringExtra("setUsedPct");
    if (limitText == null && percentText == null) return;
    try {
      Usage.account(this);
      SharedPreferences prefs = Usage.prefs(this);
      double oldLimit = Double.parseDouble(prefs.getString("limitGB", "3"));
      double limit = limitText == null ? oldLimit : Double.parseDouble(limitText);
      if (!Double.isFinite(limit) || limit <= 0) return;
      SharedPreferences.Editor edit = prefs.edit().putString("limitGB", Double.toString(limit));
      if (percentText != null) {
        double percent = Double.parseDouble(percentText);
        if (!Double.isFinite(percent)) return;
        long rx = TrafficStats.getTotalRxBytes(), tx = TrafficStats.getTotalTxBytes();
        edit.putString("usedBytes", Double.toString(percent / 100.0 * limit * 1073741824.0))
            .putString("bonusPct", "0").putString("tempUntil", "0");
        if (rx >= 0 && tx >= 0 && rx <= Long.MAX_VALUE - tx)
          edit.putString("lastTotal", Long.toString(rx + tx));
      }
      edit.apply();
      BlockVpnService.evaluateNow();
    } catch (NumberFormatException | ClassCastException e) { }
  }

  private void ensureAdmin() {
    if (adminAsked) return;
    DevicePolicyManager dpm = getSystemService(DevicePolicyManager.class);
    ComponentName admin = new ComponentName(this, AdminReceiver.class);
    if (dpm != null && !dpm.isAdminActive(admin)) {
      adminAsked = true;
      Intent i = new Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
      i.putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin);
      i.putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION,
          "Keeps the Wi-Fi limit app from being uninstalled.");
      if (i.resolveActivity(getPackageManager()) != null) startActivityForResult(i, 9);
    }
  }

  private void ensureMonitor() {
    long now = SystemClock.elapsedRealtime();
    if (consentShowing || (lastEnsure != 0 && now - lastEnsure < 3000)) return;
    lastEnsure = now;
    Intent consent = VpnService.prepare(this);
    if (consent != null) {
      consentShowing = true;
      startActivityForResult(consent, 7);
    } else {
      startForegroundService(new Intent(this, BlockVpnService.class));
      ensureAdmin();
    }
  }

  @Override protected void onActivityResult(int req, int res, Intent data) {
    super.onActivityResult(req, res, data);
    if (req != 7) return;
    consentShowing = false;
    lastEnsure = SystemClock.elapsedRealtime();
    if (res == RESULT_OK) {
      startForegroundService(new Intent(this, BlockVpnService.class));
      if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0)
        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 8);
      else ensureAdmin();
    }
  }

  @Override public void onRequestPermissionsResult(int req, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(req, permissions, results);
    if (req == 8) ensureAdmin();
  }

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    applyExtras(getIntent());
    web = new WebView(this);
    web.setBackgroundColor(Color.rgb(23, 190, 221));
    web.getSettings().setJavaScriptEnabled(true);
    web.getSettings().setBlockNetworkLoads(true);
    web.setWebViewClient(new WebViewClient() {
      @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
        return true; // This app has a single, bundled document.
      }
    });
    web.addJavascriptInterface(new Bridge(), "AndroidUsage");
    setContentView(web);
    if (Build.VERSION.SDK_INT >= 35) {
      getWindow().getDecorView().setOnApplyWindowInsetsListener((view, insets) -> {
        android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
            | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
        return WindowInsets.CONSUMED;
      });
    }
    web.loadUrl("file:///android_asset/index.html");
  }

  @Override protected void onResume() {
    super.onResume();
    Usage.account(this);
    ensureMonitor();
    BlockVpnService.evaluateNow();
    web.onResume();
    web.evaluateJavascript("window.usage && usage.refresh()", null);
  }

  @Override protected void onPause() {
    web.onPause();
    super.onPause();
  }

  @Override public void onBackPressed() {
    web.evaluateJavascript("window.parentBack && parentBack()", handled -> {
      if (!"true".equals(handled)) super.onBackPressed();
    });
  }

  @Override protected void onDestroy() {
    web.destroy();
    super.onDestroy();
  }
}
