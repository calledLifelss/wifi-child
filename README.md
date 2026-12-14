# Wi-Fi Usage

Set a daily data limit on Android and see how much is left before internet access pauses. The counter resets at midnight in `Asia/Tehran`, independently of the phone's time zone. Android's device-wide traffic counters include both Wi-Fi and mobile data.

[Download Wi-Fi Usage v2.5 for Android 8.0 and later](https://github.com/calledLifelss/wifi-child/releases/download/v2.5/WifiChild.apk)

## Features

- Child-friendly usage screen with warning colors and a reset countdown.
- Parent controls protected by a four-digit PIN. Change the initial PIN `1234` in Parent Controls.
- Daily data limit, warning thresholds, bonus data, temporary unlock, and manual reset.
- A local VPN blocks internet access at the limit. Below the limit, it throttles `com.ghsoft.shekarcartoon` if installed.
- Daily usage accounting that recovers after a missed midnight check or device reboot.

## Build

Install JDK 17, Android SDK Platform 35, Android Build Tools 35.0.0 and `zip`. Set `ANDROID_HOME` if the SDK is outside `~/Android/Sdk`.

```sh
bash app/build.sh
```

The build creates `WifiChild.apk` in the project root. It generates a debug key under `app/out/` on the first build. Android requires the same signing key to update an existing installation in place.

## Usage accounting tests

From the `app/` directory, compile and run the JVM tests with JDK 17:

```sh
javac --release 8 -sourcepath tests -d /tmp/wifi-child-tests \
  src/com/wifi/child/Usage.java tests/UsageTest.java
java -cp /tmp/wifi-child-tests com.wifi.child.UsageTest
```

The tests cover Tehran midnight rollover, migration from the older monthly key, missed resets, manual reset, traffic-counter gaps and reboots, and exact limit/bonus handling.

## Android permissions

The app asks the parent to approve its VPN service so it can block traffic at the limit. It also requests device-admin access to make accidental uninstall harder. Both permissions can be reviewed or revoked in Android Settings.
