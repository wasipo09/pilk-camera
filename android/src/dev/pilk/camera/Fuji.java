package dev.pilk.camera;

// Java adaptation of Daniel Cook's libfuji/libpict. See assets/licenses/NOTICE.txt.
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class Fuji implements Closeable {
  interface Dial {
    Socket open(int port) throws IOException;
  }

  private final Dial dial;
  private final List<Socket> sockets = new ArrayList<>();
  private boolean closed;
  private DataInputStream in;
  private OutputStream out;
  private int tx = 1, state = -1, count = -1;

  Fuji(Dial dial) {
    this.dial = dial;
  }

  private Socket open(int port) throws IOException {
    Socket s = dial.open(port);
    synchronized (this) {
      if (closed) {
        s.close();
        throw new IOException("Disconnected");
      }
      sockets.add(s);
    }
    return s;
  }

  public synchronized void close() {
    closed = true;
    for (Socket s : sockets)
      try {
        s.close();
      } catch (IOException ignored) {
      }
  }

  static ByteBuffer le(int n) {
    return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN);
  }

  static ByteBuffer buf(byte[] b) {
    return ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
  }

  static void require(boolean ok, String detail) throws IOException {
    if (!ok) throw new IOException(detail);
  }

  private byte[] frame(int limit) throws IOException {
    int n = Integer.reverseBytes(in.readInt());
    require(n >= 8 && n <= limit, "Invalid camera frame length: " + n);
    byte[] body = new byte[n - 4];
    in.readFully(body);
    return body;
  }

  static class Rejected extends IOException {
    final int code;

    Rejected(int op, int code) {
      super(String.format(Locale.ROOT, "Camera rejected %04x: %04x", op, code));
      this.code = code;
    }
  }

  private byte[] request(int op, byte[] data, int... args) throws IOException {
    int id = tx++;
    int n = 12 + 4 * args.length;
    ByteBuffer b = le(n).putInt(n).putShort((short) 1).putShort((short) op).putInt(id);
    for (int v : args) b.putInt(v);
    out.write(b.array());
    if (data != null)
      out.write(
          le(12 + data.length)
              .putInt(12 + data.length)
              .putShort((short) 2)
              .putShort((short) op)
              .putInt(id)
              .put(data)
              .array());
    byte[] result = null;
    for (; ; ) {
      byte[] raw = frame(2 * 1024 * 1024 + 12);
      require(raw.length >= 8, "Short camera header");
      ByteBuffer p = buf(raw);
      int kind = p.getShort() & 65535, code = p.getShort() & 65535;
      require(p.getInt() == id, "Camera transaction mismatch");
      if (kind == 3) {
        if (code != 0x2001) throw new Rejected(op, code);
        return result == null ? new byte[0] : result;
      }
      require(kind == 2 && code == op && result == null, "Unexpected camera data phase");
      result = Arrays.copyOfRange(raw, 8, raw.length);
    }
  }

  private byte[] get(int prop) throws IOException {
    return request(0x1015, null, prop);
  }

  private void set(int prop, int value, int width) throws IOException {
    ByteBuffer b = le(width);
    if (width == 2) b.putShort((short) value);
    else b.putInt(value);
    request(0x1016, b.array(), prop);
  }

  void events() throws IOException {
    byte[] raw;
    try {
      raw = get(0xd212);
    } catch (Rejected noEvents) {
      return;
    }
    ByteBuffer b = buf(raw);
    require(b.remaining() >= 2, "Short event list");
    int n = b.getShort() & 65535;
    require(b.remaining() >= 6 * n, "Incomplete event list");
    while (n-- > 0) {
      int code = b.getShort() & 65535, v = b.getInt();
      if (code == 0xdf00) state = v;
      if (code == 0xd222) count = v;
    }
  }

  String setup() throws Exception {
    Socket s = open(55740);
    in = new DataInputStream(s.getInputStream());
    out = s.getOutputStream();
    byte[] hello =
        le(82)
            .putInt(82)
            .putInt(1)
            .putInt(0x8f53e4f2)
            .putInt(0x5d48a5ad)
            .putInt(0x0b7fb287)
            .putInt(0xd0ded5d3)
            .putInt(0)
            .put("Pilk Camera".getBytes(StandardCharsets.UTF_16LE))
            .array();
    out.write(hello);
    byte[] ack = frame(4096);
    require(ack.length >= 26 && buf(ack).getInt() == 2, "Camera did not accept handshake");
    String model =
        new String(ack, 24, ack.length - 24, StandardCharsets.UTF_16LE).split("\u0000", -1)[0];
    Thread.sleep(55);
    try {
      request(0x1002, null, 1);
    } catch (Rejected e) {
      if (e.code != 0x201e) throw e;
    }
    long end = System.nanoTime() + 60_000_000_000L;
    do {
      events();
      if (state > 0) break;
      require(System.nanoTime() < end, "Timed out waiting for camera approval");
      Thread.sleep(100);
    } while (true);
    require(
        state == 6 || state == 2,
        "Choose Wireless Communication in playback, not selected-image transfer");
    get(0xdf25);
    byte[] ver = get(0xdf24);
    require(ver.length == 4, "Unsupported remote version");
    set(0xdf01, 5, 2);
    events();
    if (state == 6) {
      try {
        get(0xd244);
      } catch (Rejected unsupported) {
      }
    }
    set(0xdf24, 0x2000c, 4);
    if (state == 6) {
      request(0x902b, null);
      int liveTx = tx;
      request(0x101c, null, 0, 0);
      events();
      Thread.sleep(50);
      open(55741);
      open(55742);
      events();
      request(0x1018, null, liveTx);
      events();
      set(0xdf00, 6, 2);
      events();
      events();
      set(0xdf01, 11, 2);
      events();
      get(0xdf25);
      set(0xdf25, 5, 4);
      events();
    }
    if (count < 0) {
      byte[] c = get(0xd222);
      require(c.length == 4, "Missing gallery count");
      count = buf(c).getInt();
    }
    require(count >= 0 && count <= 100000, "Invalid gallery count");
    return model;
  }

  void finish() {
    try {
      request(0x1003, null);
      out.write(le(8).putInt(8).putInt(-1).array());
    } catch (IOException ignored) {
    } finally {
      close();
    }
  }

  int count() {
    return count;
  }

  static final class Photo {
    final int handle, format;
    final long size;
    final String name, date;

    Photo(int handle, byte[] raw) throws IOException {
      require(raw.length >= 54, "Short object information");
      ByteBuffer b = buf(raw);
      this.handle = handle;
      format = b.getShort(4) & 65535;
      size = Integer.toUnsignedLong(b.getInt(8));
      b.position(52);
      name = str(b);
      date = str(b);
    }

    private static String str(ByteBuffer b) throws IOException {
      require(b.remaining() > 0, "Missing string");
      int n = b.get() & 255;
      require(b.remaining() >= n * 2, "Truncated string");
      byte[] text = new byte[n * 2];
      b.get(text);
      return new String(text, StandardCharsets.UTF_16LE).replace("\u0000", "");
    }

    boolean jpeg() {
      return format == 0x3801 && name.toLowerCase(Locale.ROOT).matches(".*\\.jpe?g");
    }
  }

  Photo info(int h) throws IOException {
    return new Photo(h, request(0x1008, null, h));
  }

  byte[] thumb(int h) throws IOException {
    return request(0x100a, null, h);
  }

  interface Progress {
    void update(long current, long total);
  }

  String copy(Photo selected, File target, Progress progress) throws Exception {
    events();
    set(0xd227, 1, 2);
    Photo now = info(selected.handle);
    require(
        now.jpeg() && now.name.equals(selected.name) && now.date.equals(selected.date),
        "Photo changed; reconnect and select again");
    String hash =
        Copies.stage(
            target,
            now.size,
            (offset, n) -> request(0x101b, null, now.handle, (int) offset, n),
            progress);
    events();
    set(0xd227, 0, 2);
    return hash;
  }
}
