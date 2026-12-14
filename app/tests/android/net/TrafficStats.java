package android.net;

public class TrafficStats {
  public static long rx, tx;
  public static long getTotalRxBytes() { return rx; }
  public static long getTotalTxBytes() { return tx; }
}
