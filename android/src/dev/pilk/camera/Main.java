package dev.pilk.camera;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.net.*;
import android.os.Bundle;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

public final class Main extends Activity {
  static final int DARK = 0xff151919, WARM = 0xfff6f0df, AMBER = 0xffffbd59;
  // Serialize file publication and recovery even when Android recreates an activity.
  static final ExecutorService io = Executors.newSingleThreadExecutor();
  TextView status;
  Button connect, copy, prev, next;
  GridLayout grid;
  LinearLayout root;
  volatile Fuji camera;
  volatile boolean dead;
  boolean busy;
  int start = 1, total;
  String model = "";
  final Map<Integer, Fuji.Photo> selected = new LinkedHashMap<>();

  int dp(int v) {
    return Math.round(getResources().getDisplayMetrics().density * v);
  }

  TextView label(String s, int size) {
    TextView v = new TextView(this);
    v.setTextColor(WARM);
    v.setTextSize(size);
    v.setText(s);
    return v;
  }

  Button button(LinearLayout row, String name, Runnable click) {
    Button b = new Button(this);
    b.setText(name);
    b.setAllCaps(false);
    row.addView(b);
    b.setOnClickListener(v -> click.run());
    return b;
  }

  public void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().setStatusBarColor(DARK);
    getWindow().setNavigationBarColor(DARK);
    root = new LinearLayout(this);
    root.setOrientation(1);
    root.setPadding(dp(12), dp(12), dp(12), dp(8));
    root.setBackgroundColor(DARK);
    setContentView(root);
    root.addView(label("Pilk Camera", 30));
    root.addView(label("X-H1  /  JPEG CONTACT SHEET", 13));
    status =
        label(
            "Offline · Connect your X-H1 to see photos.",
            16);
    status.setPadding(0,dp(12),0,dp(12));root.addView(status);
    LinearLayout nav = new LinearLayout(this);
    root.addView(nav);
    guide = button(nav, "Connection guide", this::showGuide);
    connect =
        button(
            nav,
            "Connect",
            () -> {
              if (camera == null) connect();
              else disconnect();
            });
    ScrollView scroll = new ScrollView(this);
    root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    grid = new GridLayout(this);
    grid.setColumnCount(2);
    scroll.addView(grid);
    pager = new LinearLayout(this);
    root.addView(pager);
    prev = button(pager, "Previous", () -> page(start - 12));
    next = button(pager, "Next", () -> page(start + 12));
    copy = button(root, "Copy selected", this::copy);
    copy.setBackgroundTintList(android.content.res.ColorStateList.valueOf(AMBER));
    copy.setTextColor(DARK);
    controls();
    if(b==null?!getPreferences(0).getBoolean("guideSeen",false):b.getBoolean("guide"))showGuide();
  }

  boolean showingGuide;
  LinearLayout pager;
  Button guide;
  android.graphics.drawable.GradientDrawable panel(int color, int edge) {
    android.graphics.drawable.GradientDrawable d=new android.graphics.drawable.GradientDrawable();
    d.setColor(color); d.setCornerRadius(dp(12)); d.setStroke(dp(1),edge); return d;
  }
  void step(LinearLayout body, String title, String detail) {
    LinearLayout card=new LinearLayout(this); card.setOrientation(1); card.setPadding(dp(16),dp(12),dp(16),dp(14));
    card.setBackground(panel(0xff202625,0xff35403c)); LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2); lp.bottomMargin=dp(8); body.addView(card,lp);
    TextView t=label(title,18); t.setTextColor(AMBER); card.addView(t); card.addView(label(detail,16));
  }
  void showGuide() {
    if(camera!=null)return; showingGuide=true;
    ScrollView scroll=new ScrollView(this); scroll.setBackgroundColor(DARK); LinearLayout body=new LinearLayout(this);body.setOrientation(1);body.setPadding(dp(20),dp(22),dp(20),dp(18));scroll.addView(body);
    body.addView(label("PILK CAMERA   /   FIELD GUIDE",13)); TextView title=label("Connect your X-H1",32);title.setPadding(0,dp(8),0,dp(16));body.addView(title);
    step(body,"01   On your camera","In playback, choose Wireless Communication. For full-size JPGs, turn Resize Image for Smartphone off in the camera settings first.");
    step(body,"02   On your phone","Open Wi-Fi settings and join the camera’s network. If Android says there’s no internet, stay connected and return here.");
    button(body,"Open Wi-Fi settings",this::wifiSettings);
    step(body,"03   Back in Pilk Camera","Tap Connect to camera below. Approve the connection on the X-H1 if asked, then choose the photos to copy.");
    Button go=button(body,"Connect to camera",()->{leaveGuide();connect();});go.setBackgroundTintList(android.content.res.ColorStateList.valueOf(AMBER));go.setTextColor(DARK);
    button(body,"Skip to contact sheet",this::leaveGuide);setContentView(scroll);
  }
  void wifiSettings(){try{startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));}catch(ActivityNotFoundException e){Toast.makeText(this,"Open Wi-Fi from your phone settings.",Toast.LENGTH_LONG).show();}}
  void leaveGuide(){showingGuide=false; getPreferences(0).edit().putBoolean("guideSeen",true).apply();setContentView(root);}
  @Override public void onBackPressed(){if(showingGuide){leaveGuide();return;}super.onBackPressed();}
  @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putBoolean("guide",showingGuide);}
  void controls() {
    boolean online = camera != null;
    connect.setText(online ? "Disconnect" : "Connect");
    guide.setVisibility(online?View.GONE:View.VISIBLE);
    pager.setVisibility(online && total>12?View.VISIBLE:View.GONE);
    copy.setVisibility(online?View.VISIBLE:View.GONE);
    prev.setEnabled(online && !busy && start > 1);
    next.setEnabled(online && !busy && start + 12 <= total);
    copy.setEnabled(online && !busy && !selected.isEmpty());
    copy.setAlpha(copy.isEnabled()?1f:0.55f);
    copy.setText(selected.isEmpty()?"Select JPGs to copy":"Copy "+selected.size()+(selected.size()==1?" JPG":" JPGs")+" to phone");
  }

  void ui(Fuji c, Runnable f) {
    runOnUiThread(
        () -> {
          if (!dead && camera == c) f.run();
        });
  }

  void disconnect() {
    Fuji old = camera;
    camera = null;
    if (old != null) {
      if (busy) old.close();
      else io.execute(old::finish);
    }
    busy = false;
    selected.clear();
    grid.removeAllViews();
    status.setText("Offline · Camera disconnected.");
    controls();
  }

  void fail(Fuji c, Exception e) {
    ui(
        c,
        () -> {
          disconnect();
          status.setText("Offline · " + e.getMessage() + ". Rejoin camera Wi-Fi and reconnect.");
        });
  }

  void connect() {
    ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
    Network wifi = null;
    for (Network n : cm.getAllNetworks()) {
      NetworkCapabilities cap = cm.getNetworkCapabilities(n);
      if (cap != null
          && cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
          && !cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
        wifi = n;
        break;
      }
    }
    if (wifi == null) {
      status.setText("Offline · Join the X-H1 Wi-Fi in settings first.");
      return;
    }
    final Network net = wifi;
    Fuji c =
        new Fuji(
            port -> {
              Socket s = net.getSocketFactory().createSocket();
              try {
                s.connect(new InetSocketAddress("192.168.0.1", port), 5000);
                s.setSoTimeout(30000);
                s.setTcpNoDelay(true);
                return s;
              } catch (IOException e) {
                s.close();
                throw e;
              }
            });
    camera = c;
    busy = true;
    status.setText("Connecting · Press OK on the X-H1 if asked.");
    controls();
    io.execute(
        () -> {
          try {
            File[] old =
                getCacheDir()
                    .listFiles((d, n) -> n.startsWith("pilk-stage-") && n.endsWith(".part"));
            if (old != null) for (File f : old) f.delete();
            new Album(this).recover(this);
            String name = c.setup();
            ui(
                c,
                () -> {
                  model = name;
                  total = c.count();
                  page(1);
                });
          } catch (Exception e) {
            fail(c, e);
          }
        });
  }

  void page(int first) {
    Fuji c = camera;
    if (c == null) return;
    start = first;
    busy = true;
    grid.removeAllViews();
    status.setText("Connected · Reading contact sheet…");
    controls();
    int last = Math.min(total, first + 11);
    io.execute(
        () -> {
          try {
            for (int i = first; i <= last; i++) {
              Fuji.Photo p;
              try {
                p = c.info(i);
              } catch (Fuji.Rejected e) {
                if (e.code == 0x2009) continue;
                throw e;
              }
              if (!p.jpeg()) continue;
              Bitmap image = null;
              try {
                byte[] data = c.thumb(i);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
                if (o.outWidth > 0 && o.outHeight > 0) {
                  int sample = 1;
                  while (Math.max(o.outWidth, o.outHeight) / sample > 384) sample *= 2;
                  o.inJustDecodeBounds = false;
                  o.inSampleSize = sample;
                  image = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                }
              } catch (Fuji.Rejected unavailable) {
              }
              Bitmap bmp = image;
              ui(c, () -> tile(p, bmp));
            }
            ui(
                c,
                () -> {
                  busy = false;
                  status.setText(
                      "Connected · "
                          + model
                          + " · "
                          + (total == 0
                              ? "Empty card"
                              : first
                                  + "–"
                                  + last
                                  + " of "
                                  + total
                                  + " objects · "
                                  + grid.getChildCount()
                                  + " JPEGs"));
                  controls();
                });
          } catch (Exception e) {
            fail(c, e);
          }
        });
  }

  void tile(Fuji.Photo p, Bitmap bmp) {
    LinearLayout tile = new LinearLayout(this);
    tile.setOrientation(1);
    GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
    lp.width = 0;
    lp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
    lp.setMargins(dp(2), dp(2), dp(2), dp(2));
    tile.setBackground(panel(0xff202625,selected.containsKey(p.handle)?AMBER:0xff35403c));tile.setClipToOutline(true);
    grid.addView(tile, lp);
    if (bmp != null) {
      ImageView img = new ImageView(this);
      img.setImageBitmap(bmp);
      img.setContentDescription(p.name);
      img.setScaleType(ImageView.ScaleType.CENTER_CROP);
      tile.addView(img, -1, dp(96));
    } else tile.addView(label("No preview", 14));
    CheckBox box = new CheckBox(this);
    box.setTextColor(WARM);
    box.setText(p.name);
    box.setChecked(selected.containsKey(p.handle));
    tile.addView(box);
    tile.setOnClickListener(v -> box.toggle());
    box.setOnCheckedChangeListener(
        (v, checked) -> {
          tile.setBackground(panel(0xff202625,checked?AMBER:0xff35403c));
          if (checked) selected.put(p.handle, p);
          else selected.remove(p.handle);
          controls();
        });
  }

  void copy() {
    Fuji c = camera;
    if (c == null || busy) return;
    List<Fuji.Photo> batch = new ArrayList<>(selected.values());
    busy = true;
    controls();
    grid.removeAllViews();
    status.setText("Transfer · Preparing JPEG copy…");
    io.execute(
        () -> {
          int saved = 0, skipped = 0, failed = 0;
          String error = "";
          Album album = new Album(this);
          for (Fuji.Photo p : batch) {
            File f = null;
            try {
              f = File.createTempFile("pilk-stage-", ".part", getCacheDir());
              String hash =
                  c.copy(
                      p,
                      f,
                      (n, t) ->
                          ui(
                              c,
                              () ->
                                  status.setText(
                                      "Transfer · " + p.name + " · " + (n * 100 / t) + "%")));
              if (Copies.publish(album, f, p.name, hash)) saved++;
              else skipped++;
            } catch (Exception e) {
              failed++;
              error = String.valueOf(e.getMessage());
              break;
            } finally {
              if (f != null) f.delete();
            }
          }
          String msg =
              "Copied "
                  + saved
                  + " · Skipped "
                  + skipped
                  + " · Failed "
                  + failed
                  + " · Not attempted "
                  + (batch.size() - saved - skipped - failed);
          final String detail = error;
          ui(
              c,
              () -> {
                if (!detail.isEmpty()) {
                  disconnect();
                  status.setText("Offline · " + msg + "\n" + detail);
                } else {
                  busy = false;
                  selected.clear();
                  status.setText("Connected · " + msg + "\nPictures/X-H1");
                  buttonReload(c);
                  controls();
                }
              });
        });
  }

  void buttonReload(Fuji c) {
    Button b = new Button(this);
    b.setText("Back to photos");
    grid.addView(b);
    b.setOnClickListener(v -> page(start));
  }

  protected void onDestroy() {
    dead = true;
    Fuji c = camera;
    if (c != null) c.close();
    super.onDestroy();
  }
}
