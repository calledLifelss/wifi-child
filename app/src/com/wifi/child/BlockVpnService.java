package com.wifi.child;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.VpnService;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import java.io.FileInputStream;
import java.io.InputStream;
// Two modes, one TUN:
//  - usage >= limit (no PIN temp-unlock/bonus): blackhole ALL apps.
//  - otherwise: per-app VPN for کارتون شکارچیان (com.ghsoft.shekarcartoon)
//    only, forwarded through ThrottleEngine at 10 kbps total. Every other
//    app bypasses the VPN and keeps full-speed internet.
public class BlockVpnService extends VpnService {
  static final String THROTTLE_PKG = "com.ghsoft.shekarcartoon";
  private static BlockVpnService instance;
  private ParcelFileDescriptor tun;
  private ThrottleEngine engine;
  private Thread reader;
  private volatile boolean running;
  private int mode = 0; // 0 none, 1 block-all, 2 throttle-app
  private long throttleRetryAt = 0;

  public static void evaluateNow() {
    BlockVpnService s = instance;
    if (s != null) s.evaluate();
  }

  @Override public int onStartCommand(Intent intent, int flags, int startId) {
    instance = this;
    foreground();
    if (!running) {
      running = true;
      Thread t = new Thread(new Runnable(){ public void run() {
        while (running) {
          try { evaluate(); } catch (Exception e) {}
          try { Thread.sleep(Math.min(5000, Usage.millisToMidnight())); }
          catch (InterruptedException e) { break; }
        }
      } });
      t.setDaemon(true); t.start();
    }
    evaluate();
    return START_STICKY;
  }

  private void foreground() {
    if (Build.VERSION.SDK_INT >= 34)
      startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
    else
      startForeground(1, notification());
  }

  private Notification notification() {
    NotificationManager nm = getSystemService(NotificationManager.class);
    if (nm.getNotificationChannel("wifi") == null)
      nm.createNotificationChannel(new NotificationChannel("wifi", "Wi-Fi Usage", NotificationManager.IMPORTANCE_LOW));
    return new Notification.Builder(this, "wifi")
        .setContentTitle("Wi-Fi Usage")
        .setContentText(Usage.locked(this) ? "Limit reached" : "Watching usage")
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setOngoing(true).build();
  }

  private synchronized void evaluate() {
    Usage.account(this);
    int want = Usage.locked(this) ? 1 : 2;
    if (want == mode && tun != null) return;
    if (want == 2 && mode == 0 && System.currentTimeMillis() < throttleRetryAt) return;
    boolean wasBlocked = mode == 1;
    stopTun();
    // Clear the blocked notification even if the optional app isn't installed.
    if (wasBlocked && want == 2) foreground();
    if (want == 1) startBlock(); else startThrottle();
  }

  private void startBlock() {
    try {
      Builder b = new Builder()
          .setSession("Wi-Fi Usage limit")
          .setMtu(1500)
          .addAddress("10.0.0.2", 32)
          .addRoute("0.0.0.0", 0)
          .addDnsServer("10.0.0.1");
      try { b.addAddress("fd00::2", 128); b.addRoute("::", 0); } catch (Exception e) {}
      try { b.addDisallowedApplication(getPackageName()); }
      catch (PackageManager.NameNotFoundException e) {}
      tun = b.establish();
      if (tun == null) { mode = 0; return; }
      mode = 1;
      final ParcelFileDescriptor fd = tun;
      reader = new Thread(new Runnable(){ public void run() {
        try { InputStream in = new FileInputStream(fd.getFileDescriptor());
          byte[] buf = new byte[32767];
          while (in.read(buf) > 0) { }
          in.close();
        } catch (Exception e) {}
      } });
      reader.setDaemon(true); reader.start();
      foreground();
    } catch (Exception e) { try { if (tun != null) tun.close(); } catch (Exception e2) {} tun = null; mode = 0; }
  }

  private void startThrottle() {
    try {
      Builder b = new Builder()
          .setSession("Wi-Fi Usage slow app")
          .setMtu(1500)
          .addAddress("10.0.0.2", 32)
          .addRoute("0.0.0.0", 0)
          .addDnsServer("8.8.8.8");
      // IPv6 routed in and dropped by the engine -> app falls back to IPv4,
      // so it cannot bypass the throttle over IPv6.
      try { b.addAddress("fd00::2", 128); b.addRoute("::", 0); } catch (Exception e) {}
      b.addAllowedApplication(THROTTLE_PKG); // ONLY this app, nothing else
      tun = b.establish();
      if (tun == null) { mode = 0; throttleRetryAt = System.currentTimeMillis() + 60000; return; }
      mode = 2;
      engine = new ThrottleEngine(this, new ThrottleEngine.ParcelFd(tun));
      engine.start();
      foreground();
    } catch (Exception e) {
      // app not installed etc: retry in a minute, other apps unaffected
      try { if (tun != null) tun.close(); } catch (Exception e2) {}
      tun = null; mode = 0;
      throttleRetryAt = System.currentTimeMillis() + 60000;
    }
  }

  private synchronized void stopTun() {
    if (engine != null) { engine.stop(); engine = null; }
    try { if (tun != null) tun.close(); } catch (Exception e) {}
    tun = null; reader = null; mode = 0;
  }

  @Override public void onRevoke() { stopTun(); super.onRevoke(); }
  @Override public void onDestroy() {
    running = false; stopTun();
    if (instance == this) instance = null;
    super.onDestroy();
  }
}
