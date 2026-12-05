package dev.pilk.camera;

import java.io.*;
import java.security.*;

final class Copies {
  interface Chunk {
    byte[] read(long offset, int count) throws IOException;
  }

  static final int CHUNK = 0x100000;

  static String hex(byte[] data) {
    StringBuilder h = new StringBuilder();
    for (byte b : data)
      h.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
    return h.toString();
  }

  static String stage(File target, long size, Chunk source, Fuji.Progress progress)
      throws Exception {
    Fuji.require(size >= 4 && size <= 512L * 1024 * 1024, "Invalid JPEG length");
    boolean complete = false;
    try {
      MessageDigest d = MessageDigest.getInstance("SHA-256");
      int first = 0, last = 0;
      long pos = 0;
      try (FileOutputStream out = new FileOutputStream(target)) {
        while (pos < size) {
          int n = (int) Math.min(CHUNK, size - pos);
          byte[] chunk = source.read(pos, n);
          Fuji.require(chunk.length > 0 && chunk.length <= n, "Invalid or interrupted JPEG chunk");
          for (int i = 0; i < Math.min(chunk.length, Math.max(0, 2 - pos)); i++)
            first = (first << 8) | (chunk[i] & 255);
          for (int i = Math.max(0, chunk.length - 2); i < chunk.length; i++)
            last = ((last << 8) | (chunk[i] & 255)) & 65535;
          d.update(chunk);
          out.write(chunk);
          pos += chunk.length;
          progress.update(pos, size);
        }
        Fuji.require(first == 0xffd8 && last == 0xffd9, "Incomplete or non-JPEG object");
        out.getFD().sync();
      }
      complete = true;
      return hex(d.digest());
    } finally {
      if (!complete) target.delete();
    }
  }

  static String digest(InputStream in) throws Exception {
    MessageDigest d = MessageDigest.getInstance("SHA-256");
    byte[] b = new byte[65536];
    int n;
    while ((n = in.read(b)) != -1) d.update(b, 0, n);
    return hex(d.digest());
  }

  interface Library {
    Iterable<String> candidates(String hash) throws Exception;

    InputStream open(String id) throws Exception;

    void install(File source, String name) throws Exception;
  }

  static boolean publish(Library library, File stage, String name, String hash) throws Exception {
    for (String id : library.candidates(hash)) {
      try (InputStream in = library.open(id)) {
        if (in != null && hash.equals(digest(in))) return false;
      } catch (FileNotFoundException deleted) {
        /* raced a deletion */
      }
    }
    String base = name.replaceFirst("(?i)\\.jpe?g$", "").replaceAll("[^A-Za-z0-9_-]", "_");
    if (base.length() > 80) base = base.substring(0, 80);
    library.install(stage, base + "-" + hash + ".jpg");
    return true;
  }
}
