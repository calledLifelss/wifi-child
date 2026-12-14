package com.wifi.child;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.TrafficStats;
import android.provider.Settings;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

public class Usage {
  private static final ZoneId TEHRAN = ZoneId.of("Asia/Tehran");

  public static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("wifi", Context.MODE_PRIVATE);
  }

  private static double number(SharedPreferences p, String key, double fallback) {
    try {
      String text = p.getString(key, null);
      if (text == null || text.isEmpty()) return fallback;
      double value = Double.parseDouble(text);
      return Double.isFinite(value) ? value : fallback;
    } catch (NumberFormatException | ClassCastException e) {
      return fallback;
    }
  }

  static LocalDate dateAt(long now) {
    return Instant.ofEpochMilli(now).atZone(TEHRAN).toLocalDate();
  }

  static long millisToMidnight(long now) {
    return dateAt(now).plusDays(1).atStartOfDay(TEHRAN).toInstant().toEpochMilli() - now;
  }

  public static long millisToMidnight() {
    return millisToMidnight(System.currentTimeMillis());
  }

  private static long totalBytes() {
    long rx = TrafficStats.getTotalRxBytes(), tx = TrafficStats.getTotalTxBytes();
    return rx < 0 || tx < 0 || rx > Long.MAX_VALUE - tx ? -1 : rx + tx;
  }

  private static int bootCount(Context c) {
    try {
      return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    } catch (SecurityException e) {
      return -1; // Counter decreases still detect restarts on restricted devices.
    }
  }

  private static void reset(Context c, SharedPreferences p, String day) {
    // Invalidate yesterday's baseline even if no counters are available at midnight.
    p.edit().putString("lastResetKey", day)
        .putString("usedBytes", "0").putString("bonusPct", "0").putString("tempUntil", "0")
        .putString("lastTotal", Long.toString(totalBytes()))
        .putString("lastBootCount", Integer.toString(bootCount(c))).apply();
  }

  public static synchronized void resetToday(Context c) {
    reset(c, prefs(c), dateAt(System.currentTimeMillis()).toString());
  }

  // Also catch up on a lock check if the monitor slept through midnight.
  private static boolean resetIfNeeded(Context c, SharedPreferences p, long now) {
    String day = dateAt(now).toString();
    // Empty and legacy monthly keys also start a fresh day exactly once.
    if (day.equals(p.getString("lastResetKey", ""))) return false;
    reset(c, p, day);
    return true;
  }

  public static synchronized void account(Context c) {
    SharedPreferences p = prefs(c);
    if (resetIfNeeded(c, p, System.currentTimeMillis())) return;
    long total = totalBytes();
    if (total < 0) return;

    int boot = bootCount(c);
    double last = number(p, "lastTotal", -1);
    int lastBoot = (int) number(p, "lastBootCount", -1);
    if (total == last && boot == lastBoot) return;

    SharedPreferences.Editor edit = p.edit().putString("lastTotal", Long.toString(total));
    if (boot != lastBoot) edit.putString("lastBootCount", Integer.toString(boot));
    // A reboot can go unnoticed by comparing totals alone if traffic caught up.
    boolean rebooted = boot >= 0 && lastBoot >= 0 && boot != lastBoot;
    if (!rebooted && last >= 0 && total > last) {
      double used = number(p, "usedBytes", 0) + (total - last);
      edit.putString("usedBytes", Double.toString(used));
    }
    edit.apply();
  }

  private static double allowance(SharedPreferences p) {
    double limit = number(p, "limitGB", 3);
    if (limit <= 0) limit = 3;
    return limit * 1073741824.0 * (1 + number(p, "bonusPct", 0) / 100.0);
  }

  public static synchronized boolean locked(Context c) {
    long now = System.currentTimeMillis();
    SharedPreferences p = prefs(c);
    resetIfNeeded(c, p, now);
    return now >= number(p, "tempUntil", 0) && number(p, "usedBytes", 0) >= allowance(p);
  }
}
