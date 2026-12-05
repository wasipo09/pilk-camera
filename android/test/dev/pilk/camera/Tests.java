package dev.pilk.camera;

import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;

public final class Tests {
  static void ck(boolean b) {
    if (!b) throw new AssertionError();
  }

  static void pass(String s) {
    System.out.println("PASS " + s);
  }

  static final byte[] jpg = jpeg(0x3580ac), other = jpeg(0x935122);

  static byte[] jpeg(int color) {
    try {
      BufferedImage im = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
      for (int i = 0; i < 16; i++) for (int j = 0; j < 16; j++) im.setRGB(i, j, color);
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      ImageIO.write(im, "jpg", o);
      return o.toByteArray();
    } catch (Exception e) {
      throw new AssertionError(e);
    }
  }

  static String stage(File f, byte[] b) throws Exception {
    return Copies.stage(
        f,
        b.length,
        (off, n) -> Arrays.copyOfRange(b, (int) off, (int) off + Math.min(n, 13)),
        (a, z) -> {});
  }

  static class FilesLib implements Copies.Library {
    final Path dir;
    final List<String> known = new ArrayList<>();
    boolean refuse;

    FilesLib(Path d) {
      dir = d;
    }

    public Iterable<String> candidates(String h) {
      return known;
    }

    public InputStream open(String id) throws IOException {
      return new FileInputStream(dir.resolve(id).toFile());
    }

    public void install(File f, String name) throws Exception {
      if (refuse) throw new IOException("disk full");
      Files.copy(f.toPath(), dir.resolve(name));
      if (!known.contains(name)) known.add(name);
    }
  }

  static byte[] info(boolean jpeg, int n) {
    ByteBuffer b = Fuji.le(200);
    b.putShort(4, (short) (jpeg ? 0x3801 : 0xb103));
    b.putInt(8, n);
    b.position(52);
    for (String s : new String[] {jpeg ? "DSCF0001.JPG" : "DSCF0001.RAF", "20261011T140501"}) {
      b.put((byte) (s.length() + 1));
      b.put((s + "\0").getBytes(StandardCharsets.UTF_16LE));
    }
    return Arrays.copyOf(b.array(), b.position());
  }

  // Independent camera-side script: refuses any operation outside the expected wire sequence.
  static class Peer implements Callable<Void> {
    ServerSocket srv;
    boolean truncate;
    DataInputStream in;
    OutputStream out;
    int id = 0;

    Peer(ServerSocket s, boolean t) {
      srv = s;
      truncate = t;
    }

    byte[] read() throws Exception {
      int n = Integer.reverseBytes(in.readInt());
      ck(n >= 8 && n < 2048);
      byte[] raw = new byte[n - 4];
      in.readFully(raw);
      return raw;
    }

    void cmd(int op, int... params) throws Exception {
      ByteBuffer b = Fuji.buf(read());
      ck(b.getShort() == 1 && (b.getShort() & 65535) == op && b.getInt() == ++id);
      for (int p : params) ck(b.getInt() == p);
      ck(!b.hasRemaining());
    }

    void send(int kind, int code, byte[] p) throws Exception {
      byte[] a =
          Fuji.le(12 + p.length)
              .putInt(12 + p.length)
              .putShort((short) kind)
              .putShort((short) code)
              .putInt(id)
              .put(p)
              .array();
      out.write(a, 0, 3);
      out.write(a, 3, a.length - 3);
    }

    void ok() throws Exception {
      send(3, 0x2001, new byte[0]);
    }

    void reply(int op, byte[] p, int... args) throws Exception {
      cmd(op, args);
      send(2, op, p);
      ok();
    }

    void get(int p, int v) throws Exception {
      reply(0x1015, Fuji.le(4).putInt(v).array(), p);
    }

    void events() throws Exception {
      reply(
          0x1015,
          new byte[] {2, 0, 0, (byte) 0xdf, 6, 0, 0, 0, 0x22, (byte) 0xd2, 2, 0, 0, 0},
          0xd212);
    }

    void set(int p, int v, int w) throws Exception {
      cmd(0x1016, p);
      ByteBuffer b = Fuji.buf(read());
      ck(
          b.getShort() == 2
              && (b.getShort() & 65535) == 0x1016
              && b.getInt() == id
              && b.remaining() == w
              && (w == 2 ? b.getShort() : b.getInt()) == v);
      ok();
    }

    public Void call() throws Exception {
      try (Socket s = srv.accept()) {
        s.setSoTimeout(3000);
        in = new DataInputStream(s.getInputStream());
        out = s.getOutputStream();
        ByteBuffer h = Fuji.buf(read());
        ck(h.capacity() == 78 && h.getInt() == 1 && h.getInt() == 0x8f53e4f2);
        byte[] ack = Fuji.le(82).putInt(82).putInt(2).array();
        System.arraycopy("X-H1".getBytes(StandardCharsets.UTF_16LE), 0, ack, 28, 8);
        out.write(ack);
        cmd(0x1002, 1);
        ok();
        events();
        get(0xdf25, 4);
        get(0xdf24, 0x20006);
        set(0xdf01, 5, 2);
        events();
        get(0xd244, 1);
        set(0xdf24, 0x2000c, 4);
        reply(0x902b, new byte[4]);
        cmd(0x101c, 0, 0);
        int live = id;
        ok();
        events();
        try (Socket ev = srv.accept();
            Socket video = srv.accept()) {
          events();
          cmd(0x1018, live);
          ok();
          events();
          set(0xdf00, 6, 2);
          events();
          events();
          set(0xdf01, 11, 2);
          events();
          get(0xdf25, 4);
          set(0xdf25, 5, 4);
          events();
          reply(0x1008, info(true, 0), 1);
          reply(0x100a, jpg, 1);
          reply(0x1008, info(false, 987), 2);
          events();
          set(0xd227, 1, 2);
          reply(0x1008, info(true, jpg.length), 1);
          cmd(0x101b, 1, 0, jpg.length);
          if (truncate) {
            out.write(Fuji.le(4).putInt(12 + jpg.length).array());
            out.write(new byte[5]);
            return null;
          }
          send(2, 0x101b, jpg);
          ok();
          events();
          set(0xd227, 0, 2);
        }
      }
      return null;
    }
  }

  static void wire(File file, boolean cut) throws Exception {
    try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getLoopbackAddress())) {
      server.setSoTimeout(4000);
      FutureTask<Void> task = new FutureTask<>(new Peer(server, cut));
      Thread t = new Thread(task);
      t.setDaemon(true);
      t.start();
      List<Integer> ports = new ArrayList<>();
      try (Fuji c =
          new Fuji(
              port -> {
                ports.add(port);
                Socket s = new Socket(InetAddress.getLoopbackAddress(), server.getLocalPort());
                s.setSoTimeout(4000);
                return s;
              })) {
        ck(c.setup().equals("X-H1") && c.count() == 2);
        Fuji.Photo p = c.info(1);
        ck(p.jpeg() && Arrays.equals(c.thumb(1), jpg) && !c.info(2).jpeg());
        try {
          String sha = c.copy(p, file, (a, b) -> {});
          ck(
              !cut
                  && sha.equals(Copies.digest(new ByteArrayInputStream(jpg)))
                  && Arrays.equals(Files.readAllBytes(file.toPath()), jpg));
        } catch (EOFException e) {
          ck(cut && !file.exists());
        }
        ck(ports.equals(Arrays.asList(55740, 55741, 55742)));
      }
      task.get(5, TimeUnit.SECONDS);
    }
  }

  public static void main(String[] args) throws Exception {
    Path d = Files.createTempDirectory(Paths.get("build/test"), "run-");
    File f = d.resolve("stage.part").toFile();
    try {
      FilesLib l = new FilesLib(d);
      String a = stage(f, jpg);
      ck(Copies.publish(l, f, "DSCF0001.JPG", a));
      ck(!Copies.publish(l, f, "renamed.jpeg", a) && l.known.size() == 1);
      pass("same content, different camera filenames: one installed");
      String b = stage(f, other);
      ck(Copies.publish(l, f, "DSCF0001.JPG", b) && l.known.size() == 2);
      ck(Arrays.equals(Files.readAllBytes(d.resolve(l.known.get(0))), jpg));
      pass("same filename, different content: both preserved");
      Files.delete(d.resolve(l.known.get(0)));
      stage(f, jpg);
      ck(Copies.publish(l, f, "DSCF0001.JPG", a));
      pass("deleted local copy restored despite stale index");
      l.refuse = true;
      Files.delete(d.resolve(l.known.get(0)));
      try {
        Copies.publish(l, f, "new.jpg", a);
        throw new AssertionError();
      } catch (IOException expected) {
      }
      l.refuse = false;
      ck(Copies.publish(l, f, "new.jpg", a));
      pass("failed publication can retry");
      for (byte[] bad : new byte[][] {{1, 2, 3, 4}, {-1, -40, 0, 0}}) {
        try {
          stage(f, bad);
          throw new AssertionError();
        } catch (IOException e) {
          ck(!f.exists());
        }
      }
      pass("invalid JPEG markers rejected without stage");
      byte[] large = new byte[Copies.CHUNK + 123];
      large[0] = -1;
      large[1] = -40;
      large[large.length - 2] = -1;
      large[large.length - 1] = -39;
      List<Long> offsets = new ArrayList<>();
      String full =
          Copies.stage(
              f,
              large.length,
              (off, n) -> {
                offsets.add(off);
                return Arrays.copyOfRange(large, (int) off, (int) off + n);
              },
              (x, y) -> {});
      ck(
          offsets.equals(Arrays.asList(0L, (long) Copies.CHUNK))
              && full.equals(Copies.digest(new ByteArrayInputStream(large))));
      pass("multi-chunk copy advances exact byte offsets and hashes all data");
      try {
        Copies.stage(
            f,
            large.length,
            (off, n) -> off == 0 ? Arrays.copyOf(large, n) : new byte[0],
            (x, y) -> {});
        throw new AssertionError();
      } catch (IOException expected) {
        ck(!f.exists());
      }
      pass("interruption after first MiB discards incomplete stage");
      wire(f, false);
      pass(
          "loopback: Fuji remote handshake, three sockets, gallery, RAW excluded, thumbnail, full"
              + " JPEG byte match");
      wire(f, true);
      pass("mid-frame disconnect: no completed or staged file");
    } finally {
      try (java.util.stream.Stream<Path> paths = Files.walk(d)) {
        paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
      }
    }
  }
}
