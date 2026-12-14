package com.wifi.child;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
public class BootReceiver extends BroadcastReceiver {
  @Override public void onReceive(Context c, Intent i) {
    // Only if VPN consent was already granted by parent.
    if (VpnService.prepare(c) == null) {
      try { c.startForegroundService(new Intent(c, BlockVpnService.class)); } catch (Exception e) {}
    }
  }
}
