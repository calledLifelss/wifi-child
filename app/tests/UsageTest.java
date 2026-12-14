package com.wifi.child;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.TrafficStats;
import android.provider.Settings;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.TimeZone;

// From app/ with JDK 17:
// javac --release 8 -sourcepath tests -d tests/classes src/com/wifi/child/Usage.java tests/UsageTest.java
// java -cp tests/classes com.wifi.child.UsageTest
public class UsageTest {
  private static final long GIB = 1073741824L;

  private static void check(boolean ok, String message) {
    if (!ok) throw new AssertionError(message);
  }

  private static void expect(SharedPreferences p, String key, long expected) {
    String value = p.getString(key, "missing");
    check(Double.parseDouble(value) == expected, key + " expected " + expected + ", got " + value);
  }

  private static void midnight() {
    TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"));
    long midnight = Instant.parse("2026-12-31T20:30:00Z").toEpochMilli();
    check(Usage.dateAt(midnight - 1).toString().equals("2026-12-31"), "before midnight");
    check(Usage.dateAt(midnight).toString().equals("2027-01-01"), "at midnight");
    check(Usage.millisToMidnight(midnight - 1) == 1, "last millisecond");
    check(Usage.millisToMidnight(midnight) == 86400000, "next midnight");
    check(Usage.millisToMidnight(midnight + 1234) == 86400000 - 1234, "late wakeup");
  }

  private static void resets() {
    Context c = new Context();
    SharedPreferences p = Usage.prefs(c);
    LocalDate today = LocalDate.now(ZoneId.of("Asia/Tehran"));
    p.edit().putString("lastResetKey", "2026-8").putString("resetDay", "31")
        .putString("usedBytes", "9.0E9").putString("lastTotal", "10")
        .putString("limitGB", "2").putString("parentPin", "0123")
        .putString("bonusPct", "25").putString("tempUntil", "9999999999999").apply();
    TrafficStats.rx = 100;
    TrafficStats.tx = 50;
    Usage.account(c);
    check(p.writes == 2, "migration must be one edit");
    check(today.toString().equals(p.getString("lastResetKey", "")), "ISO date");
    expect(p, "usedBytes", 0);
    expect(p, "bonusPct", 0);
    expect(p, "tempUntil", 0);
    expect(p, "lastTotal", 150);
    TrafficStats.tx += 7;
    Usage.account(c);
    expect(p, "usedBytes", 7);
    Usage.account(c);
    check(!Usage.locked(c) && p.writes == 3, "idle checks must not write");

    p.edit().putString("lastResetKey", today.minusDays(3).toString())
        .putString("usedBytes", "9.0E9").apply();
    TrafficStats.rx += 200;
    check(!Usage.locked(c), "missed midnight must unlock on first check");
    expect(p, "lastTotal", 357);
    expect(p, "usedBytes", 0);
    p.edit().putString("bonusPct", "30").putString("tempUntil", "9999999999999")
        .putString("usedBytes", "100").apply();
    TrafficStats.tx += 12;
    Usage.resetToday(c);
    expect(p, "lastTotal", 369);
    expect(p, "usedBytes", 0);
    expect(p, "bonusPct", 0);
    expect(p, "tempUntil", 0);
    expect(p, "limitGB", 2);
    check("0123".equals(p.getString("parentPin", "")), "PIN preserved");
  }

  private static void counters() {
    Context c = new Context();
    SharedPreferences p = Usage.prefs(c);
    TrafficStats.rx = -1;
    TrafficStats.tx = 100;
    p.edit().putString("lastResetKey", "2020-02-29").putString("lastTotal", "12")
        .putString("usedBytes", "567").apply();
    Usage.account(c);
    expect(p, "usedBytes", 0);
    TrafficStats.rx = 500;
    Usage.account(c);
    expect(p, "usedBytes", 0);
    int writes = p.writes;
    TrafficStats.tx = -1;
    Usage.account(c);
    check(writes == p.writes, "unavailable same-day sample");
    TrafficStats.tx = 106;
    Usage.account(c);
    expect(p, "usedBytes", 6);
    Settings.Global.boot++;
    TrafficStats.rx = 900;
    Usage.account(c);
    expect(p, "usedBytes", 6);
    TrafficStats.rx = 1;
    Usage.account(c);
    expect(p, "usedBytes", 6);
    TrafficStats.rx += 4;
    Usage.account(c);
    expect(p, "usedBytes", 10);
  }

  private static void limits() {
    Context c = new Context();
    SharedPreferences p = Usage.prefs(c);
    Usage.account(c);
    p.edit().putString("limitGB", "1").putString("usedBytes", Long.toString(GIB - 1)).apply();
    check(!Usage.locked(c), "one byte below limit");
    p.edit().putString("usedBytes", Long.toString(GIB)).apply();
    check(Usage.locked(c), "exact limit");
    long extended = GIB * 5 / 4;
    p.edit().putString("bonusPct", "25").putString("usedBytes", Long.toString(extended - 1)).apply();
    check(!Usage.locked(c), "one byte below bonus limit");
    p.edit().putString("usedBytes", Long.toString(extended)).apply();
    check(Usage.locked(c), "exact bonus limit");
    p.edit().putString("tempUntil", "9999999999999").apply();
    check(!Usage.locked(c), "temporary access");
    p.edit().putString("tempUntil", Long.toString(System.currentTimeMillis())).apply();
    check(Usage.locked(c), "expired access");
  }

  public static void main(String[] args) {
    midnight();
    resets();
    counters();
    limits();
    System.out.println("Usage tests passed");
  }
}
