package cn.family.cookbook;

import android.app.AlertDialog;
import android.content.*;
import android.media.*;
import android.os.*;
import android.widget.*;
import com.k2fsa.sherpa.onnx.*;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import java.util.zip.*;

final class LocalTts {
  static final int MODE_AUTO = 0, MODE_LOCAL = 1;
  private static final String PREF_MODE = "_tts_mode", DIR_NAME = "tts-zh-xiao_ya-int8-v1";
  private static final String PACK_URL = "https://github.com/1938321675/FamilyRecipes/releases/download/tts-voice-v1/tts-zh-xiao_ya-int8-v1.zip";
  private static final long PACK_SIZE = 13769503L, MAX_UNZIPPED = 40L * 1024 * 1024, MIN_FREE_SPACE = 48L * 1024 * 1024;
  private static final String PACK_SHA256 = "dd018d3d33ae72b38f073987202dce600fd68792532a338fdd8c67c8d203f02f";
  private static final String[] DOMAINS = {"github.com", "githubusercontent.com"};
  private static final float GAIN = 1.35f;
  private static final String[] REQUIRED = {"zh_CN-xiao_ya-medium.onnx", "lexicon.txt", "tokens.txt", "phone.fst", "date.fst", "number.fst"};
  private static final Set<String> ALLOWED = new HashSet<>(Arrays.asList("zh_CN-xiao_ya-medium.onnx", "lexicon.txt", "tokens.txt", "phone.fst", "date.fst", "number.fst", "MODEL_CARD"));

  private static final Object PLAY_LOCK = new Object();
  private static final AtomicInteger PLAY_GEN = new AtomicInteger();
  private static final ExecutorService SYNTH = Executors.newSingleThreadExecutor(r -> {
    Thread t = new Thread(r, "local-tts");
    t.setDaemon(true);
    return t;
  });
  private static final Handler MAIN = new Handler(Looper.getMainLooper());
  private static final AtomicBoolean downloading = new AtomicBoolean(false);
  private static OfflineTts engine;
  private static String engineDir;
  private static volatile AudioTrack track;
  private static int trackRate;

  private LocalTts() {}

  private static SharedPreferences prefs(Context ctx) { return ctx.getSharedPreferences(CookAssistant.PREFS, Context.MODE_PRIVATE); }
  static int mode(Context ctx) { return prefs(ctx).getInt(PREF_MODE, MODE_AUTO) == MODE_LOCAL ? MODE_LOCAL : MODE_AUTO; }
  static void setMode(Context ctx, int m) { prefs(ctx).edit().putInt(PREF_MODE, m == MODE_LOCAL ? MODE_LOCAL : MODE_AUTO).apply(); }
  private static File packDir(Context ctx) { return new File(ctx.getNoBackupFilesDir(), DIR_NAME); }

  static boolean isInstalled(Context ctx) {
    File dir = packDir(ctx);
    if (!dir.isDirectory()) return false;
    for (String name : REQUIRED) { File f = new File(dir, name); if (!f.isFile() || f.length() <= 0) return false; }
    return true;
  }

  private static long packBytes(Context ctx) {
    File[] fs = packDir(ctx).listFiles();
    long sum = 0;
    if (fs != null) for (File f : fs) if (f.isFile()) sum += f.length();
    return sum;
  }

  static String statusSummary(Context ctx) {
    if (!isInstalled(ctx)) return "未安装（约 13.1 MB，离线播报）";
    return "已安装（" + mb(packBytes(ctx)) + "） · " + (mode(ctx) == MODE_LOCAL ? "优先内置离线" : "自动兜底");
  }

  static void stop() { PLAY_GEN.incrementAndGet(); interruptTrack(); }

  private static void interruptTrack() {
    AudioTrack cur = track;
    if (cur != null) {
      try { cur.pause(); } catch (Exception ignored) {}
      try { cur.flush(); } catch (Exception ignored) {}
      try { cur.stop(); } catch (Exception ignored) {}
    }
  }

  static void releaseEngine() {
    stop();
    SYNTH.execute(() -> { synchronized (PLAY_LOCK) { releaseEngineLocked(); } });
  }

  private static void releaseEngineLocked() {
    AudioTrack cur = track; track = null; trackRate = 0;
    if (cur != null) {
      try { cur.pause(); cur.flush(); } catch (Exception ignored) {}
      try { cur.release(); } catch (Exception ignored) {}
    }
    if (engine != null) { try { engine.release(); } catch (Exception ignored) {} engine = null; engineDir = null; }
  }

  private static OfflineTts ensureEngineLocked(Context ctx) {
    File dir = packDir(ctx);
    String path = dir.getAbsolutePath();
    if (engine != null && path.equals(engineDir)) return engine;
    releaseEngineLocked();
    if (!isInstalled(ctx)) throw new IllegalStateException("离线语音包未安装或文件不完整");
    OfflineTtsConfig cfg = new OfflineTtsConfig();
    cfg.model.vits.model = path + "/zh_CN-xiao_ya-medium.onnx";
    cfg.model.vits.lexicon = path + "/lexicon.txt";
    cfg.model.vits.tokens = path + "/tokens.txt";
    cfg.model.numThreads = Math.min(4, Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
    cfg.ruleFsts = path + "/phone.fst," + path + "/date.fst," + path + "/number.fst";
    engine = new OfflineTts(cfg);
    engineDir = path;
    return engine;
  }

  private static AudioTrack ensureTrackLocked(int sr) {
    if (sr <= 0) throw new IllegalStateException("离线语音采样率异常");
    if (track != null && trackRate == sr && track.getState() == AudioTrack.STATE_INITIALIZED) return track;
    if (track != null) { try { track.release(); } catch (Exception ignored) {} track = null; trackRate = 0; }
    int minBuf = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
    AudioTrack at = new AudioTrack.Builder()
        .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(Math.max(minBuf > 0 ? minBuf * 2 : sr, sr / 2))
        .setTransferMode(AudioTrack.MODE_STREAM).build();
    if (at.getState() != AudioTrack.STATE_INITIALIZED) { at.release(); throw new IllegalStateException("无法初始化音频输出"); }
    track = at; trackRate = sr;
    return at;
  }

  static void speak(Context ctx, String text, Consumer<String> onError) {
    if (text == null || text.trim().isEmpty()) return;
    final String clean = text.trim();
    final Context app = ctx.getApplicationContext();
    final int myGen = PLAY_GEN.incrementAndGet();
    interruptTrack();
    SYNTH.execute(() -> {
      if (myGen != PLAY_GEN.get()) return;
      synchronized (PLAY_LOCK) {
        if (myGen != PLAY_GEN.get()) return;
        try {
          OfflineTts t = ensureEngineLocked(app);
          if (myGen != PLAY_GEN.get()) return;
          AudioTrack at = ensureTrackLocked(t.sampleRate());
          if (myGen != PLAY_GEN.get()) return;
          if (at.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) at.play();
          t.generate(clean, 0, 1.0f, samples -> {
            if (myGen != PLAY_GEN.get()) return 0;
            if (samples == null || samples.length == 0) return 1;
            short[] pcm = new short[samples.length];
            for (int i = 0; i < samples.length; i++) {
              float v = samples[i] * GAIN;
              pcm[i] = (short) ((v > 1f ? 1f : (v < -1f ? -1f : v)) * 32767f);
            }
            if (myGen != PLAY_GEN.get()) return 0;
            return (at.write(pcm, 0, pcm.length) < 0 || myGen != PLAY_GEN.get()) ? 0 : 1;
          });
        } catch (UnsatisfiedLinkError e) {
          releaseEngineLocked();
          postError(onError, "当前设备不支持内置离线语音（缺少对应原生库）");
        } catch (Throwable e) {
          if (myGen == PLAY_GEN.get()) {
            String msg = e.getMessage();
            postError(onError, "离线语音播报失败" + (msg == null || msg.trim().isEmpty() ? "" : "：" + msg.trim()));
          }
        }
      }
    });
  }

  private static void postError(Consumer<String> onError, String msg) { if (onError != null) MAIN.post(() -> onError.accept(msg)); }

  static boolean deletePack(Context ctx) {
    if (downloading.get()) return false;
    PLAY_GEN.incrementAndGet();
    interruptTrack();
    synchronized (PLAY_LOCK) {
      if (downloading.get()) return false;
      releaseEngineLocked();
      File root = ctx.getNoBackupFilesDir();
      deleteTree(new File(root, "tts-voice.zip.part"));
      deleteTree(new File(root, "tts-voice-stage"));
      deleteTree(new File(root, "tts-voice-old"));
      return deleteTree(packDir(ctx));
    }
  }

  static void showNeedPackDialog(Main act, Runnable onInstalled) {
    if (!alive(act)) return;
    act.theme.dialog(act).setTitle("缺少系统语音引擎")
        .setMessage("当前设备缺少系统中文语音引擎。可下载约 13.1 MB 的离线中文语音包，下载后无需联网即可播报做菜步骤与计时提醒。")
        .setNegativeButton("暂不下载", null)
        .setPositiveButton("下载离线语音包", (d, w) -> showDownloadDialog(act, onInstalled)).show();
  }

  static void showSettingsDialog(Main act, Runnable onChanged) {
    if (!alive(act)) return;
    if (!isInstalled(act)) {
      act.theme.dialog(act).setTitle("做菜语音包")
          .setMessage("尚未安装离线中文语音包（约 13.1 MB）。安装后，在缺少系统中文语音的设备上也可离线播报步骤与计时提醒。")
          .setNegativeButton("关闭", null)
          .setPositiveButton("下载离线语音包", (d, w) -> showDownloadDialog(act, onChanged)).show();
      return;
    }
    int cur = mode(act);
    String[] items = {(cur == MODE_AUTO ? "✓ " : "") + "自动兜底（系统优先）", (cur == MODE_LOCAL ? "✓ " : "") + "优先内置离线", "试听一句", "删除语音包（" + mb(packBytes(act)) + "）"};
    act.theme.dialog(act).setTitle("做菜语音包").setItems(items, (d, which) -> {
      if (which == 0 || which == 1) {
        setMode(act, which == 1 ? MODE_LOCAL : MODE_AUTO);
        act.say(which == 1 ? "已切换为优先内置离线语音" : "已切换为自动兜底模式");
        if (onChanged != null) onChanged.run();
      } else if (which == 2) {
        speak(act, "离线中文语音已就绪，祝您做菜愉快。", act::say);
      } else if (which == 3) {
        if (downloading.get()) { act.say("正在下载离线语音包，请先取消"); return; }
        act.theme.dialog(act).setTitle("删除离线语音包？")
            .setMessage("删除后可释放 " + mb(packBytes(act)) + " 空间；需要时可重新下载。")
            .setNegativeButton("取消", null).setPositiveButton("删除", (dd, ww) -> {
              if (downloading.get()) { act.say("正在下载离线语音包，请先取消"); return; }
              Context app = act.getApplicationContext();
              new Thread(() -> {
                boolean ok = deletePack(app);
                MAIN.post(() -> {
                  if (!alive(act)) return;
                  act.say(ok ? "已删除离线语音包" : "删除语音包失败，请重试");
                  if (onChanged != null) onChanged.run();
                });
              }, "local-tts-delete").start();
            }).show();
      }
    }).setNegativeButton("关闭", null).show();
  }

  static void showDownloadDialog(Main act, Runnable onSuccess) {
    if (!alive(act)) return;
    if (!downloading.compareAndSet(false, true)) { act.say("离线语音包正在下载，请稍候"); return; }
    AtomicBoolean cancel = new AtomicBoolean(false);
    AtomicReference<HttpURLConnection> connRef = new AtomicReference<>();
    LinearLayout box = new LinearLayout(act);
    box.setOrientation(LinearLayout.VERTICAL);
    int pad = act.dp(20);
    box.setPadding(pad, pad / 2, pad, 0);
    ProgressBar bar = new ProgressBar(act, null, android.R.attr.progressBarStyleHorizontal);
    bar.setMax(100);
    TextView tv = new TextView(act);
    tv.setTextColor(act.theme.ink);
    tv.setText("正在连接下载服务器…");
    tv.setPadding(0, pad / 3, 0, 0);
    box.addView(bar, new LinearLayout.LayoutParams(-1, -2));
    box.addView(tv, new LinearLayout.LayoutParams(-1, -2));
    AlertDialog dlg = act.theme.dialog(act).setTitle("下载离线中文语音包").setView(box).setCancelable(false)
        .setNegativeButton("取消", (d, w) -> {
          cancel.set(true);
          HttpURLConnection c = connRef.get();
          if (c != null) new Thread(() -> { try { c.disconnect(); } catch (Exception ignored) {} }).start();
        }).show();

    Context app = act.getApplicationContext();
    new Thread(() -> {
      File root = app.getNoBackupFilesDir();
      File part = new File(root, "tts-voice.zip.part"), stage = new File(root, "tts-voice-stage"), oldDir = new File(root, "tts-voice-old"), target = packDir(app);
      String err = null; boolean ok = false;
      try {
        if (!root.exists() && !root.mkdirs()) throw new IOException("无法创建语音包目录");
        if (root.getUsableSpace() < MIN_FREE_SPACE) throw new IOException("存储空间不足，至少需要约 48 MB 可用空间");
        deleteTree(part); deleteTree(stage); deleteTree(oldDir);
        downloadAndVerify(part, cancel, connRef, (read, pct) -> MAIN.post(() -> {
          if (!alive(act) || cancel.get()) return;
          bar.setProgress(pct);
          tv.setText(mb(read) + " / " + mb(PACK_SIZE) + "  (" + pct + "%)");
        }));
        if (cancel.get()) throw new InterruptedIOException("已取消");
        MAIN.post(() -> { if (alive(act)) { bar.setIndeterminate(true); tv.setText("正在校验并解压语音包…"); } });
        unzipVerified(part, stage, cancel);
        if (cancel.get()) throw new InterruptedIOException("已取消");
        for (String name : REQUIRED) { File f = new File(stage, name); if (!f.isFile() || f.length() <= 0) throw new IOException("语音包缺少必要文件"); }
        synchronized (PLAY_LOCK) {
          releaseEngineLocked();
          boolean hadOld = target.exists();
          if (hadOld && !target.renameTo(oldDir)) throw new IOException("无法更新现有语音包目录");
          if (!stage.renameTo(target)) { if (hadOld) oldDir.renameTo(target); throw new IOException("无法安装离线语音包"); }
          deleteTree(oldDir);
        }
        ok = true;
      } catch (Exception e) {
        if (!cancel.get()) err = errMsg(e);
      } finally {
        deleteTree(part);
        if (!ok) deleteTree(stage);
        deleteTree(oldDir);
        connRef.set(null);
        downloading.set(false);
        final boolean done = ok; final String failMsg = err;
        MAIN.post(() -> {
          if (dlg.isShowing()) try { dlg.dismiss(); } catch (Exception ignored) {}
          if (!alive(act)) return;
          if (cancel.get()) { act.say("已取消下载"); return; }
          if (!done) { act.theme.dialog(act).setTitle("语音包下载失败").setMessage(failMsg == null ? "请检查网络后重试" : failMsg).setPositiveButton("知道了", null).show(); return; }
          act.say("离线中文语音包已安装");
          if (onSuccess != null) onSuccess.run();
        });
      }
    }, "local-tts-download").start();
  }

  private interface Progress { void onUpdate(long read, int pct); }

  private static void downloadAndVerify(File part, AtomicBoolean cancel, AtomicReference<HttpURLConnection> connRef, Progress progress) throws Exception {
    HttpURLConnection c = openHttps(PACK_URL, cancel, connRef);
    try {
      long len = c.getContentLengthLong();
      if (len > 0 && len != PACK_SIZE) throw new IOException("语音包大小与预期不符");
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      long read = 0, lastUi = 0;
      try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
        byte[] buf = new byte[16384]; int n;
        while ((n = in.read(buf)) != -1) {
          if (cancel.get()) throw new InterruptedIOException("已取消");
          if ((read += n) > PACK_SIZE) throw new IOException("语音包超出预期大小");
          md.update(buf, 0, n); out.write(buf, 0, n);
          long now = System.currentTimeMillis();
          if (now - lastUi >= 120 || read == PACK_SIZE) { lastUi = now; progress.onUpdate(read, (int) Math.min(100, read * 100 / PACK_SIZE)); }
        }
      }
      if (read != PACK_SIZE) throw new IOException("语音包下载不完整，请重试");
      if (!PACK_SHA256.equals(hex(md.digest()))) throw new IOException("语音包校验失败，请重新下载");
    } finally { connRef.set(null); c.disconnect(); }
  }

  private static HttpURLConnection openHttps(String address, AtomicBoolean cancel, AtomicReference<HttpURLConnection> connRef) throws IOException {
    URL u = new URL(address);
    for (int i = 0; i < 7; i++) {
      if (cancel.get()) throw new InterruptedIOException("已取消");
      String h = u.getHost().toLowerCase(Locale.ROOT);
      if (!"https".equalsIgnoreCase(u.getProtocol()) || u.getUserInfo() != null || u.getPort() != -1
          || !h.matches("[a-zA-Z0-9.-]+") || !Import.domain(h, DOMAINS)) throw new IOException("不受信任的语音包下载地址");
      HttpURLConnection c = (HttpURLConnection) u.openConnection();
      connRef.set(c);
      if (cancel.get()) { c.disconnect(); connRef.set(null); throw new InterruptedIOException("已取消"); }
      c.setConnectTimeout(8000); c.setReadTimeout(20000); c.setUseCaches(false);
      c.setInstanceFollowRedirects(false); c.setRequestProperty("User-Agent", "FamilyRecipes/1.0 (Android)");
      int code = c.getResponseCode();
      if (cancel.get()) { c.disconnect(); connRef.set(null); throw new InterruptedIOException("已取消"); }
      if (code >= 300 && code < 400) {
        String loc = c.getHeaderField("Location"); c.disconnect(); connRef.set(null);
        if (loc == null || loc.isEmpty()) throw new IOException("无效的重定向地址");
        u = new URL(u, loc); continue;
      }
      if (code != 200) { c.disconnect(); connRef.set(null); throw new IOException("服务器返回异常（HTTP " + code + "）"); }
      return c;
    }
    throw new IOException("下载重定向次数过多");
  }

  private static void unzipVerified(File zip, File stage, AtomicBoolean cancel) throws IOException {
    if (!stage.mkdirs()) throw new IOException("无法创建解压临时目录");
    long total = 0; Set<String> seen = new HashSet<>(); byte[] buf = new byte[16384];
    try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new FileInputStream(zip)))) {
      ZipEntry e;
      while ((e = zin.getNextEntry()) != null) {
        if (cancel.get()) throw new InterruptedIOException("已取消");
        String name = e.getName();
        if (e.isDirectory() || name == null || name.contains("/") || name.contains("\\") || name.contains("..") || !ALLOWED.contains(name) || !seen.add(name))
          throw new IOException("语音包内含异常条目");
        try (FileOutputStream out = new FileOutputStream(new File(stage, name))) {
          int n;
          while ((n = zin.read(buf)) != -1) {
            if (cancel.get()) throw new InterruptedIOException("已取消");
            if ((total += n) > MAX_UNZIPPED) throw new IOException("语音包解压体积超出限制");
            out.write(buf, 0, n);
          }
        }
        zin.closeEntry();
      }
    }
  }

  private static boolean deleteTree(File f) {
    if (f == null || !f.exists()) return true;
    if (f.isDirectory()) { File[] cs = f.listFiles(); if (cs != null) for (File c : cs) deleteTree(c); }
    return f.delete();
  }

  private static boolean alive(Main act) { return act != null && !act.isFinishing() && !act.isDestroyed(); }
  private static String hex(byte[] d) {
    char[] h = "0123456789abcdef".toCharArray(), o = new char[d.length * 2];
    for (int i = 0; i < d.length; i++) { int v = d[i] & 0xff; o[i * 2] = h[v >>> 4]; o[i * 2 + 1] = h[v & 0x0f]; }
    return new String(o);
  }
  private static String mb(long b) { return String.format(Locale.CHINA, "%.1f MB", b / (1024.0 * 1024.0)); }
  private static String errMsg(Exception e) {
    if (e instanceof SocketTimeoutException) return "连接或下载超时，请重试";
    if (e instanceof UnknownHostException) return "无法连接下载服务器，请检查网络";
    String m = e.getMessage();
    return m == null || m.trim().isEmpty() ? "下载失败，请检查网络后重试" : m.trim();
  }
}
