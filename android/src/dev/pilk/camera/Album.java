package dev.pilk.camera;

import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import java.io.*;
import java.util.*;

final class Album implements Copies.Library {
  final ContentResolver r;
  final SharedPreferences index;
  static final Uri images =
      MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
  static final String directory = "Pictures/X-H1/";

  Album(Context c) {
    r = c.getContentResolver();
    index = c.getSharedPreferences("completed", 0);
  }

  // Called only on the single I/O executor before starting a new session. Never delete published
  // rows.
  void recover(Context context) throws IOException {
    if (android.os.Build.VERSION.SDK_INT < 30)
      return; // Android 10 expires uncommitted pending rows itself.
    Uri all = MediaStore.setIncludePending(images);
    try (Cursor c =
        r.query(
            all,
            new String[] {"_id"},
            "relative_path=? AND is_pending=1 AND owner_package_name=?",
            new String[] {directory, context.getPackageName()},
            null)) {
      if (c == null) throw new IOException("Cannot recover pending photos");
      while (c.moveToNext())
        r.delete(ContentUris.withAppendedId(images, c.getLong(0)), "is_pending=1", null);
    }
  }

  public Iterable<String> candidates(String hash) throws IOException {
    Set<String> ids = new LinkedHashSet<>();
    String previous = index.getString(hash, null);
    // A direct URI may still open an item in Trash. Query the visible album first.
    if (previous != null) {
      long oldId = ContentUris.parseId(Uri.parse(previous));
      try (Cursor c =
          r.query(
              images,
              new String[] {"_id"},
              "_id=? AND relative_path=? AND is_pending=0",
              new String[] {Long.toString(oldId), directory},
              null)) {
        if (c != null && c.moveToFirst()) ids.add(previous);
      }
    }
    // The digest in the published name also closes the crash window before the preference write.
    try (Cursor c =
        r.query(
            images,
            new String[] {"_id"},
            "relative_path=? AND is_pending=0 AND _display_name LIKE ?",
            new String[] {directory, "%-" + hash + "%"},
            null)) {
      if (c == null) throw new IOException("Cannot inspect Pictures/X-H1");
      while (c.moveToNext()) ids.add(ContentUris.withAppendedId(images, c.getLong(0)).toString());
    }
    return ids;
  }

  public InputStream open(String id) throws IOException {
    return r.openInputStream(Uri.parse(id));
  }

  public void install(File src, String name) throws Exception {
    ContentValues v = new ContentValues();
    v.put("_display_name", name);
    v.put("relative_path", directory);
    v.put("mime_type", "image/jpeg");
    v.put("is_pending", 1);
    Uri uri = r.insert(images, v);
    if (uri == null) throw new IOException("Cannot create private pending photo");
    boolean published = false;
    try {
      ParcelFileDescriptor fd = r.openFileDescriptor(uri, "w");
      if (fd == null) throw new IOException("Cannot open pending photo");
      try (OutputStream stream = new ParcelFileDescriptor.AutoCloseOutputStream(fd);
          InputStream in = new FileInputStream(src)) {
        byte[] b = new byte[65536];
        int n;
        while ((n = in.read(b)) != -1) stream.write(b, 0, n);
        stream.flush();
        fd.getFileDescriptor().sync();
      }
      String hash = name.substring(name.length() - 68, name.length() - 4);
      try (InputStream in = r.openInputStream(uri)) {
        Fuji.require(
            in != null && hash.equals(Copies.digest(in)), "Stored JPEG failed verification");
      }
      v.clear();
      v.put("is_pending", 0);
      Fuji.require(r.update(uri, v, null, null) == 1, "Failed to publish photo");
      published = true;
      index.edit().putString(hash, uri.toString()).apply();
    } finally {
      if (!published) r.delete(uri, null, null);
    }
  }
}
