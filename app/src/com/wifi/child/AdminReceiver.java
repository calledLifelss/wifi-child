package com.wifi.child;
import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;
// Active device admin = app cannot be uninstalled until a parent
// deactivates it in Settings > Security > Device admin apps.
public class AdminReceiver extends DeviceAdminReceiver {
  @Override public CharSequence onDisableRequested(Context c, Intent i) {
    return "Parent only: deactivating removes the Wi-Fi limit and slow-app rule.";
  }
  @Override public void onEnabled(Context c, Intent i) {
    try { c.startForegroundService(new Intent(c, BlockVpnService.class)); } catch (Exception e) {}
  }
}
