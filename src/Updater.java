package cn.family.cookbook;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.*;

final class Updater {
  static final int REQ_UNKNOWN_SOURCES = 49;
  private static final String ACTION_INSTALL = "cn.family.cookbook.ACTION_INSTALL_RESULT";
  private static final String PAGE_URL = "https://1938321675.github.io/FamilyRecipes/";
  private static final String[] MANIFEST_URLS = {
      "https://raw.githubusercontent.com/1938321675/FamilyRecipes/master/docs/versions.json",
      "https://1938321675.github.io/FamilyRecipes/versions.json"
  };
  private static final String[] DOMAINS = {"github.com", "github.io", "githubusercontent.com"};
  private static final String PREFS = "app_updater", KEY_LAST = "last_check_at", KEY_SKIP = "skip_version_code";
  private static final long DAY_MS = 86_400_000L, INTERVAL_MS = 7_200_000L, RETRY_MS = 900_000L;
  private static final String KEY_FAILED = "check_failed", KEY_LATER = "later_code", KEY_LATER_AT = "later_at";
  private static final String KEY_PENDING_CODE = "pending_apk_code", KEY_PENDING_SHA = "pending_apk_sha";
  private static final String INSTALL_CHANNEL = "app_update_install";
  private static final int INSTALL_NOTIFY_ID = 4901;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final Runnable tick = this::checkSilent, prompt = this::showPending;
  private volatile boolean resumed;
  private Info pending;
  private AlertDialog.Builder deferredDialog;
  private static final int MAX_MANIFEST = 256 * 1024, MAX_APK = 120 * 1024 * 1024;
  private final Main act;
  private final SharedPreferences prefs;
  private volatile boolean checking, downloading;
  private final AtomicBoolean installing = new AtomicBoolean(false);
  private volatile AtomicBoolean activeCancel;
  private volatile HttpURLConnection activeConn;
  private volatile Thread activeThread;
  private AlertDialog dialog;
  private File pendingApk;

  Updater(Main act) { this.act = act; this.prefs = act.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

  private static final class Info {
    final int code; final long size; final String name, date, notes, sha; final List<String> urls;
    Info(int code, String name, String date, String notes, long size, String sha, List<String> urls) {
      this.code = code; this.name = name; this.date = date; this.notes = notes; this.size = size; this.sha = sha; this.urls = urls;
    }
  }

  private boolean alive() { return !act.isFinishing() && !act.isDestroyed(); }
  private File cacheDir() { return new File(act.getCacheDir(), "updates"); }
  private PackageInfo pkgInfo() { try { return act.getPackageManager().getPackageInfo(act.getPackageName(), 0); } catch (Exception e) { return null; } }
  private int localCode() { PackageInfo p = pkgInfo(); return p == null ? 0 : (Build.VERSION.SDK_INT >= 28 ? (int) p.getLongVersionCode() : p.versionCode); }
  private static int apkVer(String n) {
    if (!n.startsWith("update-") || !n.endsWith(".apk")) return 0;
    try { return Integer.parseInt(n.substring(7, n.length() - 4)); } catch (Exception e) { return 0; }
  }

  void cleanCache(File keep) {
    File[] fs = cacheDir().listFiles(); if (fs == null) return;
    long now = System.currentTimeMillis(); int local = localCode();
    for (File f : fs) {
      if (keep != null && f.equals(keep)) continue;
      String n = f.getName();
      if (n.endsWith(".part") || now - f.lastModified() > DAY_MS || (n.endsWith(".apk") && (keep != null || apkVer(n) <= local))) f.delete();
    }
  }

  void cancel() {
    AtomicBoolean c = activeCancel; if (c != null) c.set(true);
    HttpURLConnection conn = activeConn;
    if (conn != null) new Thread(() -> { try { conn.disconnect(); } catch (Throwable ignored) {} }, "updater-abort").start();
    Thread t = activeThread; if (t != null) t.interrupt();
    dismiss();
  }

  private void dismiss() { AlertDialog d = dialog; dialog = null; if (d != null) try { d.dismiss(); } catch (Exception ignored) {} }
  private void show(AlertDialog.Builder b) {
    if (!alive()) return;
    if (!resumed) { deferredDialog = b; return; }
    dismiss(); try { dialog = b.show(); } catch (Exception ignored) {}
  }
  private void alert(String title, String msg) { show(act.theme.dialog(act).setTitle(title).setMessage(msg).setPositiveButton("知道了", null)); }

  void resume() {
    resumed = true;
    if (deferredDialog != null) { show(deferredDialog); deferredDialog = null; }
    checkSilent();
    promptPending();
  }

  void pause() {
    resumed = false;
    handler.removeCallbacks(tick);
    handler.removeCallbacks(prompt);
  }

  private void checkSilent() {
    handler.removeCallbacks(tick);
    if (!resumed || !alive() || checking) return;
    long elapsed = System.currentTimeMillis() - prefs.getLong(KEY_LAST, 0L);
    long interval = prefs.getBoolean(KEY_FAILED, false) ? RETRY_MS : INTERVAL_MS;
    if (elapsed >= 0 && elapsed < interval) handler.postDelayed(tick, interval - elapsed);
    else if (downloading || (dialog != null && dialog.isShowing())) handler.postDelayed(tick, 60_000L);
    else startCheck(true);
  }

  void promptPending() {
    if (!resumed || pending == null) return;
    handler.removeCallbacks(prompt);
    handler.post(prompt);
  }

  private void showPending() {
    if (!resumed || !alive() || pending == null || checking || downloading || !act.canPromptUpdate()
        || (dialog != null && dialog.isShowing())) return;
    Info info = pending;
    pending = null;
    if (info.code == prefs.getInt(KEY_SKIP, 0)) return;
    long elapsed = System.currentTimeMillis() - prefs.getLong(KEY_LATER_AT, 0L);
    if (info.code == prefs.getInt(KEY_LATER, 0) && elapsed >= 0 && elapsed < DAY_MS) return;
    showAvailable(info, true);
  }

  void checkManual() {
    if (checking || downloading || installing.get()) { act.say("正在检查、下载或安装更新，请稍候"); return; }
    show(act.theme.dialog(act).setMessage("正在检查更新…").setCancelable(true)
        .setNegativeButton("取消", (d, w) -> cancel())
        .setOnCancelListener(d -> cancel()));
    startCheck(false);
  }

  private void startCheck(boolean silent) {
    checking = true;
    AtomicBoolean cancelled = new AtomicBoolean(false);
    activeCancel = cancelled;
    handler.removeCallbacks(tick);
    Thread t = new Thread(() -> {
      Info info = null; int local = 0; Exception err = null;
      try {
        local = localCode(); info = fetchManifest(silent, local, cancelled);
      } catch (Exception e) {
        err = e;
      } finally {
        activeConn = null;
        if (activeCancel == cancelled) activeCancel = null;
        if (activeThread == Thread.currentThread()) { activeThread = null; checking = false; }
      }
      final Info fi = info; final int fl = local; final Exception fe = err;
      act.runOnUiThread(() -> finishCheck(silent, cancelled.get(), fi, fl, fe));
    }, "updater-check");
    activeThread = t;
    t.start();
  }

  private void finishCheck(boolean silent, boolean wasCancelled, Info info, int local, Exception error) {
    if (!alive()) return;
    if (wasCancelled) {
      if (!silent && !checking && !downloading) act.say("已取消检查更新");
      return;
    }
    prefs.edit().putLong(KEY_LAST, System.currentTimeMillis()).putBoolean(KEY_FAILED, error != null).apply();
    checkSilent();
    if (!silent) dismiss();
    if (error != null) {
      if (!silent) alert("检查更新失败", errMsg(error) + "\n请检查网络或代理后重试。");
      return;
    }
    pending = null;
    if (info != null && info.code > local) {
      if (silent) { pending = info; promptPending(); }
      else showAvailable(info, false);
    } else if (!silent) showUpToDate(local);
  }

  private void showAvailable(Info info, boolean silent) {
    String msg = "新版本：v" + info.name + (info.date.isEmpty() ? "" : "\n发布日期：" + info.date)
        + (info.size > 0 ? "\n安装包大小：" + mb(info.size) : "") + "\n\n更新说明：\n" + (info.notes.isEmpty() ? "优化体验与修复已知问题" : info.notes);
    AlertDialog.Builder b = act.theme.dialog(act).setTitle("发现新版本").setMessage(msg)
        .setPositiveButton("立即更新", (d, w) -> startDownload(info))
        .setNegativeButton("稍后再说", (d, w) -> prefs.edit().putInt(KEY_LATER, info.code)
            .putLong(KEY_LATER_AT, System.currentTimeMillis()).apply());
    if (silent) b.setNeutralButton("忽略此版本", (d, w) -> prefs.edit().putInt(KEY_SKIP, info.code).apply());
    show(b);
  }

  private void showUpToDate(int local) {
    PackageInfo pi = pkgInfo();
    String ver = pi == null || pi.versionName == null || pi.versionName.isEmpty() ? "（" + local + "）" : " v" + pi.versionName;
    show(act.theme.dialog(act).setTitle("已是最新版本").setMessage("当前家常菜谱" + ver + "已是最新版本。").setPositiveButton("知道了", null)
        .setNeutralButton("打开版本网页", (d, w) -> {
          try { act.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(PAGE_URL))); } catch (Exception e) { act.say("无法打开浏览器"); }
        }));
  }

  private void startDownload(Info info) {
    if (downloading || installing.get()) return;
    if (info.size > MAX_APK) { alert("无法更新", "安装包超过安全大小限制（120 MB）。"); return; }
    downloading = true; AtomicBoolean cancelled = new AtomicBoolean(false); activeCancel = cancelled;
    LinearLayout box = new LinearLayout(act); box.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(20 * act.getResources().getDisplayMetrics().density); box.setPadding(pad, pad / 2, pad, 0);
    ProgressBar bar = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal); bar.setMax(100);
    TextView tv = new TextView(act); tv.setTextColor(act.theme.ink); tv.setText("正在连接下载服务器…"); tv.setPadding(0, pad / 3, 0, 0);
    box.addView(bar, new LinearLayout.LayoutParams(-1, -2)); box.addView(tv, new LinearLayout.LayoutParams(-1, -2));
    show(act.theme.dialog(act).setTitle("正在下载 v" + info.name).setView(box).setCancelable(false).setNegativeButton("取消", (d, w) -> cancel()));
    Thread t = new Thread(() -> {
      cleanCache(null); File dir = cacheDir(); dir.mkdirs();
      File part = new File(dir, "update-" + info.code + ".apk.part"), apk = new File(dir, "update-" + info.code + ".apk");
      Exception lastErr = null; boolean badHash = false;
      try {
        for (String url : info.urls) {
          if (isCancelled(cancelled)) break;
          part.delete(); apk.delete(); HttpURLConnection conn = null;
          try {
            conn = open(url, cancelled); long len = conn.getContentLengthLong();
            if (len > MAX_APK) throw new IOException("安装包超过 120 MB 上限");
            long total = len > 0 ? len : info.size, read = 0, lastUi = 0; MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
              byte[] buf = new byte[16384]; int n;
              while ((n = in.read(buf)) != -1) {
                if (isCancelled(cancelled)) throw new InterruptedIOException();
                if ((read += n) > MAX_APK) throw new IOException("安装包超过 120 MB 上限");
                md.update(buf, 0, n); out.write(buf, 0, n); long now = System.currentTimeMillis();
                if (now - lastUi >= 120 || (total > 0 && read == total)) {
                  lastUi = now; final int pct = total > 0 ? (int) Math.min(100, read * 100 / total) : 0;
                  final String text = total > 0 ? mb(read) + " / " + mb(total) + "  (" + pct + "%)" : "已下载 " + mb(read);
                  act.runOnUiThread(() -> { if (alive() && !cancelled.get()) { bar.setIndeterminate(total <= 0); if (total > 0) bar.setProgress(pct); tv.setText(text); } });
                }
              }
            }
            if (isCancelled(cancelled)) { part.delete(); return; }
            if (!hex(md.digest()).equals(info.sha)) { part.delete(); badHash = true; throw new IOException("安装包 SHA-256 校验失败，已拒绝安装"); }
            if (!part.renameTo(apk)) throw new IOException("保存安装包失败");
            prefs.edit().putInt(KEY_PENDING_CODE, info.code).putString(KEY_PENDING_SHA, info.sha).apply();
            pendingApk = apk; lastErr = null; break;
          } catch (Exception e) { part.delete(); lastErr = e; if (isCancelled(cancelled) || badHash) break; }
          finally { if (activeConn == conn) activeConn = null; if (conn != null) conn.disconnect(); }
        }
        final boolean wasCancelled = cancelled.get(), hashFail = badHash; final Exception err = lastErr;
        act.runOnUiThread(() -> {
          if (!alive()) return;
          dismiss();
          if (wasCancelled) act.say("已取消下载");
          else if (err != null) alert(hashFail ? "校验失败" : "下载失败", errMsg(err) + (hashFail ? "" : "\n请检查网络或代理后重试。"));
          else triggerInstall(apk);
        });
      } finally {
        if (cancelled.get()) part.delete();
        activeConn = null;
        if (activeThread == Thread.currentThread()) activeThread = null;
        if (activeCancel == cancelled) activeCancel = null;
        downloading = false;
      }
    }, "updater-download");
    activeThread = t; t.start();
  }

  void onUnknownSourcesResult() {
    if (!act.getPackageManager().canRequestPackageInstalls()) return;
    if (!installing.compareAndSet(false, true)) { act.say("正在准备安装，请稍候"); return; }
    new Thread(() -> {
      File apk = findCachedApk();
      if (apk == null) { installing.set(false); return; }
      commitApk(apk);
    }, "updater-verify").start();
  }

  private File findCachedApk() {
    File best = pendingApk != null && pendingApk.isFile() ? pendingApk : null;
    if (best == null) {
      File[] fs = cacheDir().listFiles(); if (fs == null) return null;
      int bestVer = localCode();
      for (File f : fs) { int v = apkVer(f.getName()); if (f.isFile() && v > bestVer) { bestVer = v; best = f; } }
    }
    if (best == null) return null;
    int expCode = prefs.getInt(KEY_PENDING_CODE, 0);
    String expSha = prefs.getString(KEY_PENDING_SHA, "");
    boolean ok = expCode > localCode() && apkVer(best.getName()) == expCode
        && expSha.matches("[0-9a-f]{64}") && expSha.equals(sha256File(best));
    if (!ok) {
      best.delete();
      if (best.equals(pendingApk)) pendingApk = null;
      prefs.edit().remove(KEY_PENDING_CODE).remove(KEY_PENDING_SHA).apply();
      act.runOnUiThread(() -> { if (alive()) alert("校验失败", "本地缓存安装包校验未通过，已自动删除，请重新检查更新。"); });
      return null;
    }
    pendingApk = best;
    return best;
  }

  private void triggerInstall(File apk) {
    if (installing.get()) { act.say("正在准备安装，请稍候"); return; }
    cleanCache(apk);
    if (apk == null || !apk.isFile()) { act.say("安装包不存在，请重新下载"); return; }
    pendingApk = apk;
    if (!act.getPackageManager().canRequestPackageInstalls()) {
      show(act.theme.dialog(act).setTitle("需要允许安装未知应用").setMessage("请在系统设置中允许「家常菜谱」安装应用，返回后将自动继续更新。")
          .setNegativeButton("取消", null).setPositiveButton("去设置", (d, w) -> {
            try { act.startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.getPackageName())), REQ_UNKNOWN_SOURCES); }
            catch (Exception e) { act.say("无法打开系统安装权限设置"); }
          }));
      return;
    }
    installApk(apk);
  }

  private void installApk(File apk) {
    if (!installing.compareAndSet(false, true)) { act.say("正在准备安装，请稍候"); return; }
    new Thread(() -> commitApk(apk), "updater-install").start();
  }

  private void commitApk(File apk) {
    cleanCache(apk); Context ctx = act.getApplicationContext();
    PackageInstaller pi = ctx.getPackageManager().getPackageInstaller(); int sid = -1;
    try {
      PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
      p.setSize(apk.length()); sid = pi.createSession(p);
      try (PackageInstaller.Session s = pi.openSession(sid)) {
        try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("base.apk", 0, apk.length())) {
          byte[] buf = new byte[65536]; int n; while ((n = in.read(buf)) != -1) out.write(buf, 0, n); s.fsync(out);
        }
        Intent r = new Intent(ctx, InstallReceiver.class).setAction(ACTION_INSTALL);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        s.commit(PendingIntent.getBroadcast(ctx, sid, r, flags).getIntentSender());
      }
    } catch (Exception e) {
      if (sid != -1) try { pi.abandonSession(sid); } catch (Exception ignored) {}
      act.runOnUiThread(() -> { if (alive()) alert("安装启动失败", errMsg(e)); });
    } finally {
      installing.set(false);
    }
  }

  private static boolean isCancelled(AtomicBoolean cancel) {
    return (cancel != null && cancel.get()) || Thread.currentThread().isInterrupted();
  }

  private static String sha256File(File f) {
    if (f == null || !f.isFile() || f.length() <= 0 || f.length() > MAX_APK) return "";
    try (InputStream in = new FileInputStream(f)) {
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] buf = new byte[16384]; int n;
      while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
      return hex(md.digest());
    } catch (Exception e) { return ""; }
  }

  private Info fetchManifest(boolean silent, int local, AtomicBoolean cancel) throws Exception {
    Exception last = null;
    Info best = null; boolean sawNull = false;
    for (String url : MANIFEST_URLS) {
      if (isCancelled(cancel)) throw new InterruptedIOException("已取消");
      if (silent && !resumed) break;
      HttpURLConnection c = null;
      try {
        c = open(url + "?t=" + System.currentTimeMillis(), cancel);
        JSONObject root = new JSONObject(new String(Import.read(c.getInputStream(), MAX_MANIFEST), "UTF-8"));
        if (isCancelled(cancel)) throw new InterruptedIOException("已取消");
        JSONObject j = root.optJSONObject("latest");
        if (j == null) {
          if (root.has("latest") && root.isNull("latest")) { sawNull = true; continue; }
          throw new IOException("版本清单格式无效");
        }
        int code = j.getInt("versionCode"); String name = j.optString("versionName", "").trim();
        String sha = j.getString("sha256").trim().toLowerCase(Locale.ROOT);
        if (code <= 0 || !sha.matches("[0-9a-f]{64}")) throw new IOException("版本清单格式无效");
        JSONArray a = j.getJSONArray("urls"); List<String> urls = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) { String u = a.optString(i, "").trim(); if (!u.isEmpty()) urls.add(u); }
        if (urls.isEmpty()) throw new IOException("版本清单缺少下载地址");
        Info info = new Info(code, name.isEmpty() ? String.valueOf(code) : name, j.optString("date", "").trim(),
            j.optString("notes", "").trim(), j.optLong("size", 0L), sha, urls);
        if (best == null || info.code > best.code) best = info;
        if (best.code > local) return best;
      } catch (Exception e) {
        last = e;
        if (isCancelled(cancel)) throw e;
      } finally { if (activeConn == c) activeConn = null; if (c != null) c.disconnect(); }
    }
    if (best != null) return best;
    if (sawNull) return null;
    throw last != null ? last : new IOException("无法获取版本信息");
  }

  private HttpURLConnection open(String address, AtomicBoolean cancel) throws IOException {
    URL u = new URL(address);
    for (int i = 0; i < 7; i++) {
      if (isCancelled(cancel)) throw new InterruptedIOException("已取消");
      String h = u.getHost().toLowerCase(Locale.ROOT);
      if (!"https".equalsIgnoreCase(u.getProtocol()) || u.getUserInfo() != null || u.getPort() != -1
          || !h.matches("[a-zA-Z0-9.-]+") || !Import.domain(h, DOMAINS)) throw new IOException("不支持或不受信任的下载地址");
      HttpURLConnection c = (HttpURLConnection) u.openConnection();
      activeConn = c;
      if (isCancelled(cancel)) { c.disconnect(); activeConn = null; throw new InterruptedIOException("已取消"); }
      c.setConnectTimeout(8000); c.setReadTimeout(15000); c.setUseCaches(false);
      c.setRequestProperty("Cache-Control", "no-cache");
      c.setInstanceFollowRedirects(false); c.setRequestProperty("User-Agent", "FamilyRecipes/1.0 (Android)");
      int code = c.getResponseCode();
      if (isCancelled(cancel)) { c.disconnect(); activeConn = null; throw new InterruptedIOException("已取消"); }
      if (code >= 300 && code < 400) {
        String loc = c.getHeaderField("Location"); c.disconnect(); activeConn = null;
        if (loc == null || loc.isEmpty()) throw new IOException("无效的重定向地址");
        u = new URL(u, loc); continue;
      }
      if (code != 200) { c.disconnect(); activeConn = null; throw new IOException("服务器返回异常（HTTP " + code + "）"); }
      return c;
    }
    throw new IOException("重定向次数过多");
  }

  private static String hex(byte[] d) {
    char[] h = "0123456789abcdef".toCharArray(), o = new char[d.length * 2];
    for (int i = 0; i < d.length; i++) { int v = d[i] & 0xff; o[i * 2] = h[v >>> 4]; o[i * 2 + 1] = h[v & 0x0f]; }
    return new String(o);
  }
  private static String mb(long b) { return String.format(Locale.CHINA, "%.1f MB", b / (1024.0 * 1024.0)); }
  private static String errMsg(Exception e) {
    if (e instanceof SocketTimeoutException) return "连接或读取超时";
    if (e instanceof UnknownHostException) return "无法连接更新服务器";
    String m = e.getMessage(); return m == null || m.trim().isEmpty() ? "网络请求失败" : m.trim();
  }

  public static final class InstallReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context ctx, Intent intent) {
      if (intent == null) return;
      int st = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
      if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
        Intent cf = intent.getParcelableExtra(Intent.EXTRA_INTENT);
        if (cf != null) {
          cf.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
          boolean started = false;
          if (Main.inForeground) {
            try { ctx.startActivity(cf); started = true; } catch (Exception ignored) {}
          }
          if (!started) notifyInstall(ctx, cf);
        }
      } else if (st != PackageInstaller.STATUS_SUCCESS && st != PackageInstaller.STATUS_FAILURE_ABORTED) {
        String m = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        Toast.makeText(ctx.getApplicationContext(), "安装失败" + (m == null || m.isEmpty() ? "，请稍后重试" : "：" + m), Toast.LENGTH_LONG).show();
      }
    }

    private static void notifyInstall(Context ctx, Intent cf) {
      try {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
          nm.createNotificationChannel(new NotificationChannel(INSTALL_CHANNEL, "应用更新安装", NotificationManager.IMPORTANCE_HIGH));
          PendingIntent pi = PendingIntent.getActivity(ctx, INSTALL_NOTIFY_ID, cf,
              PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
          nm.notify(INSTALL_NOTIFY_ID, new Notification.Builder(ctx, INSTALL_CHANNEL)
              .setSmallIcon(ctx.getApplicationInfo().icon)
              .setContentTitle("家常菜谱更新已就绪")
              .setContentText("点击确认安装新版本")
              .setContentIntent(pi)
              .setAutoCancel(true).build());
          return;
        }
      } catch (Exception ignored) {}
      Toast.makeText(ctx.getApplicationContext(), "无法打开系统安装确认界面", Toast.LENGTH_LONG).show();
    }
  }
}
