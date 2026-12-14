package com.wifi.child;
import android.net.VpnService;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

// Userspace IPv4 NAT that forwards ONLY the allowed app's traffic (per-app
// VPN) through protected sockets, pacing every byte through one shared
// token bucket: 1250 B/s = 10 kbps total, up+down combined.
public class ThrottleEngine {
  static final int RATE_BPS = 1250;          // 10 kbps
  static final int BURST = 1500;
  private final VpnService svc;
  private final FileInputStream in;
  private final FileOutputStream out;
  private volatile boolean running = true;
  private final Bucket bucket = new Bucket();
  private final Map<String, Tcp> tcps = new ConcurrentHashMap<String, Tcp>();
  private final Map<String, Udp> udps = new ConcurrentHashMap<String, Udp>();

  static class Bucket {
    private double tokens = BURST;
    private long last = System.nanoTime();
    void acquire(int n) {
      long waitMs;
      synchronized (this) {
        long now = System.nanoTime();
        tokens = Math.min(BURST, tokens + (now - last) / 1e9 * RATE_BPS);
        last = now;
        tokens -= n;
        waitMs = tokens < 0 ? (long) (-tokens / RATE_BPS * 1000) : 0;
      }
      if (waitMs > 0) try { Thread.sleep(waitMs); } catch (InterruptedException e) {}
    }
  }

  public ThrottleEngine(VpnService svc, ParcelFd fd) throws Exception {
    this.svc = svc;
    this.in = new FileInputStream(fd.fd.getFileDescriptor());
    this.out = new FileOutputStream(fd.fd.getFileDescriptor());
  }
  // tiny wrapper to avoid importing ParcelFileDescriptor everywhere
  public static class ParcelFd {
    final android.os.ParcelFileDescriptor fd;
    public ParcelFd(android.os.ParcelFileDescriptor fd) { this.fd = fd; }
  }

  public void start() {
    Thread t = new Thread(new Runnable(){ public void run(){ loop(); } });
    t.setDaemon(true); t.start();
  }
  public void stop() {
    running = false;
    for (Tcp s : tcps.values()) s.closeQuiet();
    for (Udp s : udps.values()) s.closeQuiet();
    tcps.clear(); udps.clear();
    try { in.close(); } catch (Exception e) {}
    try { out.close(); } catch (Exception e) {}
  }

  private void loop() {
    byte[] buf = new byte[32767];
    while (running) {
      int n;
      try { n = in.read(buf); } catch (Exception e) { break; }
      if (n <= 0) break;
      if ((buf[0] >> 4) != 4) continue;              // IPv6: drop, force v4 fallback
      int ihl = (buf[0] & 0xf) * 4;
      if (n < ihl + 8) continue;
      int proto = buf[9] & 0xff;
      byte[] src = Arrays.copyOfRange(buf, 12, 16);
      byte[] dst = Arrays.copyOfRange(buf, 16, 20);
      byte[] pkt = Arrays.copyOf(buf, n);
      try {
        if (proto == 6) handleTcp(pkt, ihl, src, dst);
        else if (proto == 17) handleUdp(pkt, ihl, src, dst);
      } catch (Exception e) {}
    }
  }

  // ---------- helpers ----------
  static int u16(byte[] b, int o) { return ((b[o] & 0xff) << 8) | (b[o+1] & 0xff); }
  static long u32(byte[] b, int o) {
    return ((long)(b[o]&0xff)<<24)|((b[o+1]&0xff)<<16)|((b[o+2]&0xff)<<8)|(b[o+3]&0xff);
  }
  static void p16(byte[] b, int o, int v) { b[o]=(byte)(v>>8); b[o+1]=(byte)v; }
  static void p32(byte[] b, int o, long v) {
    b[o]=(byte)(v>>24); b[o+1]=(byte)(v>>16); b[o+2]=(byte)(v>>8); b[o+3]=(byte)v;
  }
  static int checksum(byte[] b, int off, int len, byte[] src, byte[] dst, int proto) {
    long sum = 0;
    if (src != null) {
      for (int i = 0; i < 4; i += 2) sum += u16(src, i) + u16(dst, i);
      sum += proto + len;
    }
    for (int i = 0; i + 1 < len; i += 2) sum += u16(b, off + i);
    if ((len & 1) == 1) sum += (b[off + len - 1] & 0xff) << 8;
    while ((sum >> 16) != 0) sum = (sum & 0xffff) + (sum >> 16);
    return (int) (~sum & 0xffff);
  }
  private void writeTun(byte[] pkt) {
    bucket.acquire(pkt.length);
    synchronized (out) {
      try { out.write(pkt); } catch (Exception e) {}
    }
  }
  private byte[] ipPacket(byte[] src, byte[] dst, int proto, byte[] payload) {
    byte[] p = new byte[20 + payload.length];
    p[0] = 0x45; p16(p, 2, p.length); p16(p, 4, (int)(Math.random()*65535));
    p[8] = 64; p[9] = (byte) proto;
    System.arraycopy(src, 0, p, 12, 4);
    System.arraycopy(dst, 0, p, 16, 4);
    p16(p, 10, checksum(p, 0, 20, null, null, 0));
    System.arraycopy(payload, 0, p, 20, payload.length);
    return p;
  }

  // ---------- UDP ----------
  class Udp {
    final byte[] src, dst; final int sport, dport; final String key;
    DatagramSocket sock; volatile long lastUse = System.currentTimeMillis();
    Udp(byte[] src, byte[] dst, int sport, int dport, String key) {
      this.src=src; this.dst=dst; this.sport=sport; this.dport=dport; this.key=key;
    }
    void closeQuiet() { try { if (sock != null) sock.close(); } catch (Exception e) {} }
  }
  private void handleUdp(byte[] pkt, int ihl, byte[] src, byte[] dst) throws Exception {
    int sport = u16(pkt, ihl), dport = u16(pkt, ihl + 2);
    int len = u16(pkt, ihl + 4) - 8;
    if (len < 0 || ihl + 8 + len > pkt.length) return;
    final byte[] payload = Arrays.copyOfRange(pkt, ihl + 8, ihl + 8 + len);
    String key = sport + ">" + InetAddress.getByAddress(dst).getHostAddress() + ":" + dport;
    Udp u = udps.get(key);
    if (u == null) {
      u = new Udp(src, dst, sport, dport, key);
      u.sock = new DatagramSocket();
      svc.protect(u.sock);
      udps.put(key, u);
      final Udp fu = u;
      Thread t = new Thread(new Runnable(){ public void run() {
        byte[] rb = new byte[8192];
        while (running && !fu.sock.isClosed()) {
          DatagramPacket dp = new DatagramPacket(rb, rb.length);
          try { fu.sock.setSoTimeout(60000); fu.sock.receive(dp); }
          catch (Exception e) { break; }
          fu.lastUse = System.currentTimeMillis();
          byte[] seg = new byte[8 + dp.getLength()];
          p16(seg, 0, fu.dport); p16(seg, 2, fu.sport); p16(seg, 4, seg.length);
          System.arraycopy(dp.getData(), dp.getOffset(), seg, 8, dp.getLength());
          p16(seg, 6, checksum(seg, 0, seg.length, fu.dst, fu.src, 17));
          writeTun(ipPacket(fu.dst, fu.src, 17, seg));
        }
        udps.remove(fu.key); fu.closeQuiet();
      } });
      t.setDaemon(true); t.start();
    }
    u.lastUse = System.currentTimeMillis();
    bucket.acquire(pkt.length);
    u.sock.send(new DatagramPacket(payload, payload.length,
        InetAddress.getByAddress(dst), dport));
  }

  // ---------- TCP ----------
  class Tcp {
    final byte[] src, dst; final int sport, dport; final String key;
    Socket sock; OutputStream sockOut;
    volatile boolean connected, closed, finSent;
    long clientSeq, serverSeq = 1000 + (long)(Math.random() * 1000000);
    volatile long clientAck = 0; volatile int clientWin = 65535;
    volatile long lastUse = System.currentTimeMillis();
    final List<byte[]> pending = new ArrayList<byte[]>();
    Tcp(byte[] src, byte[] dst, int sport, int dport, String key) {
      this.src=src; this.dst=dst; this.sport=sport; this.dport=dport; this.key=key;
    }
    void closeQuiet() {
      closed = true;
      try { if (sock != null) sock.close(); } catch (Exception e) {}
    }
  }
  private void sendTcp(Tcp s, int flags, byte[] payload, boolean mss) {
    int optLen = mss ? 4 : 0;
    byte[] seg = new byte[20 + optLen + (payload == null ? 0 : payload.length)];
    p16(seg, 0, s.dport); p16(seg, 2, s.sport);
    p32(seg, 4, s.serverSeq); p32(seg, 8, s.clientSeq);
    seg[12] = (byte) (((20 + optLen) / 4) << 4);
    seg[13] = (byte) flags;
    p16(seg, 14, 8192);
    if (mss) { seg[20] = 2; seg[21] = 4; p16(seg, 22, 512); }
    if (payload != null) System.arraycopy(payload, 0, seg, 20 + optLen, payload.length);
    p16(seg, 16, checksum(seg, 0, seg.length, s.dst, s.src, 6));
    writeTun(ipPacket(s.dst, s.src, 6, seg));
  }
  private void handleTcp(byte[] pkt, int ihl, byte[] src, byte[] dst) throws Exception {
    int sport = u16(pkt, ihl), dport = u16(pkt, ihl + 2);
    long seq = u32(pkt, ihl + 4), ack = u32(pkt, ihl + 8);
    int doff = ((pkt[ihl + 12] >> 4) & 0xf) * 4;
    int flags = pkt[ihl + 13] & 0xff;
    int win = u16(pkt, ihl + 14);
    int plen = pkt.length - ihl - doff;
    String key = sport + ">" + InetAddress.getByAddress(dst).getHostAddress() + ":" + dport;
    Tcp s = tcps.get(key);
    final int SYN=2, ACKF=16, FIN=1, RST=4, PSH=8;
    if ((flags & RST) != 0) { if (s != null) { tcps.remove(key); s.closeQuiet(); } return; }
    if ((flags & SYN) != 0 && (flags & ACKF) == 0) {
      if (s != null && s.connected) { sendTcp(s, SYN|ACKF, null, true); return; }
      if (s != null) return; // still connecting, ignore SYN retry
      final Tcp ns = new Tcp(src, dst, sport, dport, key);
      ns.clientSeq = seq + 1;
      tcps.put(key, ns);
      Thread t = new Thread(new Runnable(){ public void run() {
        try {
          ns.sock = new Socket();
          svc.protect(ns.sock);
          ns.sock.connect(new InetSocketAddress(
              InetAddress.getByAddress(ns.dst), ns.dport), 15000);
          ns.sock.setTcpNoDelay(true);
          ns.sockOut = ns.sock.getOutputStream();
          ns.connected = true;
          sendTcp(ns, SYN|ACKF, null, true);
          ns.serverSeq++;
          synchronized (ns.pending) {
            for (byte[] d : ns.pending) { ns.sockOut.write(d); }
            ns.pending.clear();
          }
          ns.sockOut.flush();
          // server -> client pump, small chunks paced by bucket in writeTun
          InputStream sin = ns.sock.getInputStream();
          byte[] rb = new byte[256];
          int r;
          while (running && !ns.closed && (r = sin.read(rb)) > 0) {
            // respect client window (local TUN is lossless, no retransmit)
            while (!ns.closed && ns.serverSeq - ns.clientAck > Math.max(512, ns.clientWin))
              Thread.sleep(50);
            byte[] chunk = Arrays.copyOf(rb, r);
            sendTcp(ns, PSH|ACKF, chunk, false);
            ns.serverSeq += r;
            ns.lastUse = System.currentTimeMillis();
          }
          if (!ns.closed && !ns.finSent) {
            ns.finSent = true;
            sendTcp(ns, FIN|ACKF, null, false);
            ns.serverSeq++;
          }
        } catch (Exception e) {
          if (!ns.closed && !ns.connected) {
            // connect failed: RST so app fails fast instead of hanging
            try { sendTcp(ns, RST|ACKF, null, false); } catch (Exception e2) {}
          }
        } finally {
          // keep entry briefly for final ACK/FIN, then drop
          try { Thread.sleep(3000); } catch (Exception e) {}
          tcps.remove(ns.key); ns.closeQuiet();
        }
      } });
      t.setDaemon(true); t.start();
      return;
    }
    if (s == null) return;
    s.lastUse = System.currentTimeMillis();
    s.clientWin = win;
    if ((flags & ACKF) != 0 && ack > s.clientAck) s.clientAck = ack;
    if (plen > 0) {
      long expect = s.clientSeq;
      if (seq + plen > expect) {
        int skip = (int) Math.max(0, expect - seq);
        byte[] data = Arrays.copyOfRange(pkt, ihl + doff + skip, ihl + doff + plen);
        bucket.acquire(pkt.length);
        s.clientSeq = seq + plen;
        try {
          if (s.connected && s.sockOut != null) { s.sockOut.write(data); s.sockOut.flush(); }
          else synchronized (s.pending) { s.pending.add(data); }
        } catch (Exception e) { s.closeQuiet(); }
        sendTcp(s, ACKF, null, false);
      } else {
        sendTcp(s, ACKF, null, false); // duplicate, re-ACK
      }
    }
    if ((flags & FIN) != 0) {
      if (seq + plen >= s.clientSeq) s.clientSeq = seq + plen + 1;
      sendTcp(s, ACKF, null, false);
      try { if (s.sock != null) s.sock.shutdownOutput(); } catch (Exception e) {}
    }
  }
}
