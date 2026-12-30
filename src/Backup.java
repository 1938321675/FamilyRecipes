package cn.family.cookbook;

import android.content.ContentResolver;
import android.net.Uri;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;
import java.util.zip.*;
import org.json.*;

// 本地 ZIP 备份与恢复（纯 Java + org.json，便于离线验证）。
final class Backup {
  static final String FORMAT = "family-recipes-backup";
  static final int VERSION = 1;
  static final long REMIND_INTERVAL_MS = 14L * 86400000L;
  static final long SNOOZE_MS = 7L * 86400000L;
  static final int MAX_JSON = 4 * 1024 * 1024;
  static final long MAX_ARCHIVE_BYTES = 512L * 1024 * 1024;
  private static final String CACHE_PREFIX = "backup-import-";
  private static final int BUF = 8192, MAX_RECIPES = 10000, MAX_ENTRIES = 200000;
  private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._-]+");
  private static final Pattern BAD_FILE = Pattern.compile("[\\\\/:*?\"<>|\\p{Cntrl}]+");

  static final class Meta {
    final String dirName, title, text, url, id;
    final List<String> images;
    Meta(String dirName, String title, String text, String url, String id, List<String> images) {
      this.dirName = dirName; this.title = title; this.text = text;
      this.url = url; this.id = id; this.images = images;
    }
  }

  static final class Entry {
    final Meta meta;
    final boolean duplicate;
    final String targetDir;
    Entry(Meta meta, boolean duplicate, String targetDir) {
      this.meta = meta; this.duplicate = duplicate; this.targetDir = targetDir;
    }
  }

  static final class Scan {
    final List<Entry> entries = new ArrayList<>();
    int newCount, dupCount;
  }

  static final class Result { int added, overwritten, skipped; }

  static String safeFileName(String raw) {
    String s = raw == null ? "" : BAD_FILE.matcher(raw).replaceAll(" ").trim();
    s = s.replaceAll("\\s+", " ").replaceAll("^[. ]+|[. ]+$", "");
    if (s.length() > 40) s = s.substring(0, 40).trim();
    return s.isEmpty() ? "菜谱" : s;
  }

  static boolean safeName(String s) {
    return s != null && !s.isEmpty() && !".".equals(s) && !"..".equals(s) && !s.contains("..") && SAFE.matcher(s).matches();
  }

  static boolean safeRecipeFile(String s) {
    return safeName(s) && ("recipe.json".equals(s) || "video.mp4".equals(s) || (s.endsWith(".pic") && s.length() > 4));
  }

  static boolean shouldRemindBackup(int recipeCount, long lastBackupAt, int lastBackupCount, long snoozeUntil, long nowMs) {
    if (recipeCount < 5 || nowMs < snoozeUntil) return false;
    if (lastBackupAt <= 0) return true;
    return nowMs - lastBackupAt >= REMIND_INTERVAL_MS || recipeCount - lastBackupCount >= 5;
  }

  static String backupStatusText(long lastBackupAt, int lastBackupCount, long nowMs) {
    if (lastBackupAt <= 0) return "尚未备份过";
    long days = Math.max(0L, (nowMs - lastBackupAt) / 86400000L);
    return days == 0 ? "上次备份：今天（共 " + lastBackupCount + " 道）"
        : "上次备份：" + days + " 天前（共 " + lastBackupCount + " 道）";
  }

  static int export(List<File> dirs, OutputStream rawOut, BiConsumer<Integer, Integer> progress) throws Exception {
    List<File> valid = new ArrayList<>();
    for (File d : dirs) if (d != null && safeName(d.getName()) && new File(d, "recipe.json").isFile()) valid.add(d);
    if (valid.isEmpty()) throw new IOException("还没有可导出的菜谱");
    try (ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(rawOut, BUF))) {
      byte[] buf = new byte[BUF];
      int done = 0;
      for (File dir : valid) {
        byte[] jsonBytes = readBounded(new File(dir, "recipe.json"), MAX_JSON);
        Meta meta = parseMeta(dir.getName(), jsonBytes);
        List<String> kept = new ArrayList<>();
        Set<String> missing = new HashSet<>();
        for (String img : meta.images) {
          if (new File(dir, img).isFile()) kept.add(img);
          else missing.add(img);
        }
        if (!missing.isEmpty()) {
          JSONObject o = new JSONObject(new String(jsonBytes, StandardCharsets.UTF_8));
          o.put("images", new JSONArray(kept));
          JSONObject readings = o.optJSONObject("readings");
          if (readings != null) for (String m : missing) readings.remove(m);
          jsonBytes = o.toString().getBytes(StandardCharsets.UTF_8);
        }
        String prefix = "recipes/" + meta.dirName + "/";
        putBytes(zos, prefix + "recipe.json", jsonBytes);
        Set<String> written = new HashSet<>();
        for (String img : kept) {
          if (written.add(img)) putFile(zos, prefix + img, new File(dir, img), buf);
        }
        File video = new File(dir, "video.mp4");
        if (video.isFile()) putFile(zos, prefix + "video.mp4", video, buf);
        done++;
        if (progress != null) progress.accept(done, valid.size());
      }
      JSONObject manifest = new JSONObject().put("format", FORMAT).put("version", VERSION)
          .put("exportedAt", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(new Date()))
          .put("count", done);
      putBytes(zos, "manifest.json", manifest.toString().getBytes(StandardCharsets.UTF_8));
      zos.finish();
      return done;
    }
  }

  static Scan scan(InputStream rawIn, File root) throws Exception {
    if (rawIn == null) throw new IOException("无法打开所选文件");
    List<Meta> local = readLocal(root);
    Map<String, Meta> found = new LinkedHashMap<>();
    boolean hasManifest = false;
    int entries = 0;
    byte[] buf = new byte[BUF];
    try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(rawIn, BUF))) {
      ZipEntry ze;
      while ((ze = zin.getNextEntry()) != null) {
        if (++entries > MAX_ENTRIES) throw new IOException("备份文件条目过多，已拒绝");
        String[] p = parseEntryPath(ze.getName(), ze.isDirectory());
        if (p != null) {
          if ("manifest".equals(p[0])) { checkManifest(readStream(zin, MAX_JSON, buf)); hasManifest = true; }
          else if ("recipe.json".equals(p[2])) {
            if (found.containsKey(p[1])) throw new IOException("备份包含重复菜谱目录：" + p[1]);
            if (found.size() >= MAX_RECIPES) throw new IOException("备份菜谱数量超出上限");
            found.put(p[1], parseMeta(p[1], readStream(zin, MAX_JSON, buf)));
          } else drain(zin, buf);
        }
        zin.closeEntry();
      }
    } catch (ZipException | EOFException e) {
      throw new IOException("备份文件已损坏或格式不受支持", e);
    }
    if (entries == 0) throw new IOException("文件不是有效的备份包");
    if (!hasManifest) throw new IOException("备份文件缺少清单，格式不受支持");
    if (found.isEmpty()) throw new IOException("备份文件中没有可恢复的菜谱");
    Scan scan = new Scan();
    Map<String, Meta> matched = new HashMap<>();
    Set<String> claimed = new HashSet<>();
    for (Meta m : found.values()) {
      Meta dup = findByDir(m.dirName, local, claimed);
      if (dup != null) { matched.put(m.dirName, dup); claimed.add(dup.dirName); }
    }
    for (Meta m : found.values()) {
      if (matched.containsKey(m.dirName)) continue;
      Meta dup = findDuplicate(m, local, claimed);
      if (dup != null) { matched.put(m.dirName, dup); claimed.add(dup.dirName); }
    }
    for (Meta m : found.values()) {
      Meta dup = matched.get(m.dirName);
      scan.entries.add(new Entry(m, dup != null, dup != null ? dup.dirName : m.dirName));
      if (dup != null) scan.dupCount++; else scan.newCount++;
    }
    return scan;
  }

  static Result restore(InputStream rawIn, File root, Scan scan, boolean overwrite,
      BiConsumer<Integer, Integer> progress) throws Exception {
    if (rawIn == null) throw new IOException("无法再次读取所选文件，请重新选择");
    if (!root.exists() && !root.mkdirs()) throw new IOException("无法创建菜谱目录");
    File parent = root.getParentFile() != null ? root.getParentFile() : root;
    Map<String, Entry> wanted = new LinkedHashMap<>();
    Result res = new Result();
    for (Entry e : scan.entries) {
      if (e.duplicate && !overwrite) res.skipped++; else wanted.put(e.meta.dirName, e);
    }
    if (wanted.isEmpty()) return res;
    File stage = new File(parent, "backup-stage-" + UUID.randomUUID());
    if (!stage.mkdirs()) throw new IOException("无法创建临时目录");
    try {
      int entries = 0;
      boolean hasManifest = false;
      byte[] buf = new byte[BUF];
      try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(rawIn, BUF))) {
        ZipEntry ze;
        while ((ze = zin.getNextEntry()) != null) {
          if (++entries > MAX_ENTRIES) throw new IOException("备份文件条目过多，已拒绝");
          String[] p = parseEntryPath(ze.getName(), ze.isDirectory());
          if (p != null) {
            if ("manifest".equals(p[0])) { checkManifest(readStream(zin, MAX_JSON, buf)); hasManifest = true; }
            else if (wanted.containsKey(p[1])) {
              File dir = new File(stage, p[1]);
              if (!dir.exists() && !dir.mkdirs()) throw new IOException("无法创建临时菜谱目录");
              File outFile = new File(dir, p[2]);
              if ("recipe.json".equals(p[2])) {
                byte[] json = readStream(zin, MAX_JSON, buf);
                parseMeta(p[1], json);
                try (FileOutputStream out = new FileOutputStream(outFile)) { out.write(json); }
              } else {
                try (FileOutputStream out = new FileOutputStream(outFile)) { copy(zin, out, buf); }
              }
            } else drain(zin, buf);
          }
          zin.closeEntry();
        }
      } catch (ZipException | EOFException e) {
        throw new IOException("备份文件已损坏或格式不受支持", e);
      }
      if (!hasManifest) throw new IOException("备份文件格式不受支持");
      // 先在临时目录完整校验再逐道原子替换，避免半截目录或损坏原菜谱。
      for (Entry e : wanted.values()) {
        File staged = new File(stage, e.meta.dirName), jsonFile = new File(staged, "recipe.json");
        if (!jsonFile.isFile()) throw new IOException("备份菜谱缺少信息文件：" + e.meta.dirName);
        for (String img : parseMeta(e.meta.dirName, readBounded(jsonFile, MAX_JSON)).images)
          if (!new File(staged, img).isFile()) throw new IOException("备份菜谱缺少图片文件：" + img);
      }
      int done = 0;
      for (Entry e : wanted.values()) {
        File staged = new File(stage, e.meta.dirName), target = new File(root, e.targetDir);
        if (e.duplicate && target.exists()) {
          File old = new File(parent, "backup-old-" + UUID.randomUUID());
          if (!target.renameTo(old)) throw new IOException("无法替换已有菜谱");
          if (!staged.renameTo(target)) { old.renameTo(target); throw new IOException("写入新菜谱失败，已保留原菜谱"); }
          deleteTree(old);
          res.overwritten++;
        } else {
          if (target.exists()) target = new File(root, UUID.randomUUID().toString());
          if (!staged.renameTo(target)) throw new IOException("保存菜谱失败");
          res.added++;
        }
        if (progress != null) progress.accept(++done, wanted.size());
      }
      return res;
    } finally { deleteTree(stage); }
  }

  private static String[] parseEntryPath(String name, boolean isDir) throws IOException {
    if (name == null || name.isEmpty() || name.indexOf('\\') >= 0 || name.startsWith("/")
        || name.indexOf('\0') >= 0 || name.contains("..")) throw new IOException("备份文件包含非法路径");
    if (isDir) {
      if ("recipes/".equals(name)) return null;
      if (name.startsWith("recipes/") && name.endsWith("/")
          && safeName(name.substring(8, name.length() - 1))) return null;
      throw new IOException("备份文件包含非法目录：" + name);
    }
    if ("manifest.json".equals(name)) return new String[] {"manifest"};
    if (!name.startsWith("recipes/")) throw new IOException("备份文件包含非法条目：" + name);
    String rest = name.substring(8);
    int slash = rest.indexOf('/');
    if (slash <= 0 || slash != rest.lastIndexOf('/')) throw new IOException("备份文件路径层级非法");
    String dir = rest.substring(0, slash), file = rest.substring(slash + 1);
    if (!safeName(dir) || !safeRecipeFile(file)) throw new IOException("备份文件包含非法文件名：" + name);
    return new String[] {"recipe", dir, file};
  }

  private static void checkManifest(byte[] bytes) throws IOException {
    JSONObject o;
    try { o = new JSONObject(new String(bytes, StandardCharsets.UTF_8)); }
    catch (JSONException e) { throw new IOException("备份清单格式损坏", e); }
    if (!FORMAT.equals(o.optString("format"))) throw new IOException("不是家常菜谱备份文件");
    int v = o.optInt("version", 0);
    if (v != VERSION) throw new IOException("不支持的备份版本：" + v);
  }

  static Meta parseMeta(String dirName, byte[] jsonBytes) throws IOException {
    try {
      JSONObject o = new JSONObject(new String(jsonBytes, StandardCharsets.UTF_8));
      JSONArray arr = o.getJSONArray("images");
      List<String> images = new ArrayList<>(arr.length());
      for (int i = 0; i < arr.length(); i++) {
        String img = arr.getString(i);
        if (!safeRecipeFile(img) || !img.endsWith(".pic")) throw new IOException("菜谱包含非法图片名：" + img);
        images.add(img);
      }
      return new Meta(dirName, o.getString("title"), o.getString("text"), o.getString("url"), o.getString("id"), images);
    } catch (JSONException e) {
      throw new IOException("菜谱数据格式损坏：" + dirName, e);
    }
  }

  private static List<Meta> readLocal(File root) {
    List<Meta> list = new ArrayList<>();
    File[] dirs = root == null ? null : root.listFiles();
    if (dirs != null) for (File d : dirs) {
      File json = new File(d, "recipe.json");
      if (d.isDirectory() && json.isFile()) {
        try { list.add(parseMeta(d.getName(), readBounded(json, MAX_JSON))); } catch (Exception ignored) {}
      }
    }
    return list;
  }

  private static Meta findByDir(String dirName, List<Meta> local, Set<String> claimed) {
    for (Meta m : local) if (!claimed.contains(m.dirName) && m.dirName.equals(dirName)) return m;
    return null;
  }

  private static Meta findDuplicate(Meta in, List<Meta> local, Set<String> claimed) {
    Meta dir = findByDir(in.dirName, local, claimed);
    if (dir != null) return dir;
    for (Meta m : local) {
      if (claimed.contains(m.dirName)) continue;
      if (!in.url.isEmpty() && in.url.equals(m.url)) return m;
      if (!in.id.isEmpty() && in.id.equals(m.id)) return m;
      if (in.url.isEmpty() && in.id.isEmpty() && m.url.isEmpty() && m.id.isEmpty()
          && in.title.trim().equals(m.title.trim()) && in.text.trim().equals(m.text.trim())) return m;
    }
    return null;
  }

  private static void putBytes(ZipOutputStream zos, String entry, byte[] bytes) throws IOException {
    zos.putNextEntry(new ZipEntry(entry)); zos.write(bytes); zos.closeEntry();
  }

  private static void putFile(ZipOutputStream zos, String entry, File file, byte[] buf) throws IOException {
    zos.putNextEntry(new ZipEntry(entry));
    try (FileInputStream in = new FileInputStream(file)) { copy(in, zos, buf); }
    zos.closeEntry();
  }

  private static byte[] readBounded(File file, int max) throws IOException {
    if (file.length() > max) throw new IOException("菜谱数据文件过大");
    try (FileInputStream in = new FileInputStream(file)) { return readStream(in, max, new byte[BUF]); }
  }

  private static byte[] readStream(InputStream in, int max, byte[] buf) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    int total = 0, n;
    while ((n = in.read(buf)) >= 0) {
      if ((total += n) > max) throw new IOException("备份中的菜谱数据超过 4 MB 上限");
      out.write(buf, 0, n);
    }
    return out.toByteArray();
  }

  private static void copy(InputStream in, OutputStream out, byte[] buf) throws IOException {
    int n;
    while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
  }

  private static void drain(InputStream in, byte[] buf) throws IOException { while (in.read(buf) >= 0) {} }

  // 将外部 content:// 输入流一次性拷贝到应用私有缓存文件，避免第三方二次打开失效。
  static File copyToCache(ContentResolver resolver, Uri uri, File cacheDir) throws IOException {
    if (resolver == null || uri == null) throw new IOException("无法打开所选文件");
    InputStream in;
    try { in = resolver.openInputStream(uri); } catch (Exception e) { throw new IOException("无法打开所选文件", e); }
    if (in == null) throw new IOException("无法打开所选文件");
    try (InputStream src = in) { return copyToCache(src, cacheDir); }
  }

  static File copyToCache(InputStream rawIn, File cacheDir) throws IOException {
    if (rawIn == null) throw new IOException("无法打开所选文件");
    if (cacheDir == null || (!cacheDir.exists() && !cacheDir.mkdirs())) throw new IOException("无法创建缓存目录");
    File tmp = File.createTempFile(CACHE_PREFIX, ".zip", cacheDir);
    boolean ok = false;
    try (OutputStream out = new BufferedOutputStream(new FileOutputStream(tmp), BUF)) {
      byte[] buf = new byte[BUF]; long total = 0; int n;
      while ((n = rawIn.read(buf)) >= 0) {
        if ((total += n) > MAX_ARCHIVE_BYTES) throw new IOException("备份文件超过 512 MB 上限");
        out.write(buf, 0, n);
      }
      if (total == 0) throw new IOException("所选备份文件为空");
      ok = true;
      return tmp;
    } finally { if (!ok) deleteQuietly(tmp); }
  }

  static Scan scan(File zipFile, File root) throws Exception {
    if (zipFile == null || !zipFile.isFile()) throw new IOException("备份缓存文件不可用，请重新选择");
    try (InputStream in = new FileInputStream(zipFile)) { return scan(in, root); }
  }

  static Result restore(File zipFile, File root, Scan scan, boolean overwrite, BiConsumer<Integer, Integer> progress) throws Exception {
    if (zipFile == null || !zipFile.isFile()) throw new IOException("备份缓存文件已失效，请重新选择");
    try (InputStream in = new FileInputStream(zipFile)) { return restore(in, root, scan, overwrite, progress); }
  }

  static void deleteQuietly(File f) { if (f != null && f.exists()) f.delete(); }

  static void cleanStaleCache(File cacheDir) {
    File[] files = cacheDir == null ? null : cacheDir.listFiles();
    if (files != null) for (File f : files)
      if (f.isFile() && f.getName().startsWith(CACHE_PREFIX) && f.getName().endsWith(".zip")) f.delete();
  }

  static void deleteTree(File f) {
    if (f == null || !f.exists()) return;
    File[] children = f.listFiles();
    if (children != null) for (File c : children) deleteTree(c);
    f.delete();
  }
}
