package cn.family.cookbook;

import android.graphics.*;
import android.media.ExifInterface;
import android.util.AtomicFile;
import java.io.*;
import java.util.*;
import org.json.*;

final class Recipe {
  final File dir;
  String title = "", text = "", url = "", id = "", tag = "";
  String alias = "", category = "", kind = "";
  String rawText = "", videoCaptions = "";
  static final List<String> TYPES = Arrays.asList("小炒", "汤", "蒸菜", "烧炖", "凉菜", "主食", "其他");
  static final List<String> TIP_TYPES = Arrays.asList("调味", "备菜", "火候", "保鲜", "其他");
  // null 表示自动提取；非 null 表示手动覆盖（空列表表示已清空）。每条：{subject, detail, imageIndexStr}。
  List<String[]> manualTipPoints;

  boolean isTip() { return "tip".equals(kind); }
  boolean isBuiltin() { return id.startsWith("builtin-"); }
  boolean virtual; // 仅随包原件，尚无本地保存记录。

  // 编辑和单道导出不直接操作内存中的原件；放弃修改时无需从磁盘回读。
  Recipe virtualCopy(File target) {
    Recipe copy = new Recipe(target);
    copy.virtual = true;
    copy.id = id; copy.title = title; copy.url = url; copy.category = category; copy.text = text;
    copy.foods.put("", copyRows(foods.get("")));
    copy.steps.put("", copyRows(steps.get("")));
    return copy;
  }

  String type(String display) {
    if (isTip()) return TIP_TYPES.contains(category) ? category : Import.tipType(display, text + "\n" + photoText());
    return category.isEmpty() ? Import.type(display, text) : category;
  }

  List<String[]> tipPoints() {
    if (manualTipPoints != null) {
      List<String[]> copy = new ArrayList<>(manualTipPoints.size());
      for (String[] row : manualTipPoints) copy.add(row.clone());
      return copy;
    }
    return Import.tipPoints(title, text, images, readings);
  }

  private static List<String[]> copyTipPoints(List<String[]> points) {
    if (points == null) return null;
    List<String[]> copy = new ArrayList<>(points.size());
    for (String[] row : points) {
      if (row == null) continue;
      copy.add(new String[] {
          row.length > 0 && row[0] != null ? row[0].trim() : "",
          row.length > 1 && row[1] != null ? row[1].trim() : "",
          row.length > 2 && row[2] != null && !row[2].trim().isEmpty() ? row[2].trim() : "-1"
      });
    }
    return copy;
  }

  void saveTipPoints(List<String[]> points) throws Exception {
    saveTipEdits(points, lessons, decisions);
  }

  void saveTipEdits(List<String[]> points, List<Learning> samples, Map<String, Boolean> usage) throws Exception {
    List<String[]> oldTips = manualTipPoints;
    List<Learning> oldLessons = lessons;
    Map<String, Boolean> oldDecisions = decisions;
    manualTipPoints = copyTipPoints(points);
    lessons = samples;
    decisions = usage;
    try { save(); }
    catch (Exception e) {
      manualTipPoints = oldTips;
      lessons = oldLessons;
      decisions = oldDecisions;
      throw e;
    }
  }
  boolean star;
  final Set<String> dishStars = new HashSet<>();
  // 单菜用空键，合集复用篇内收藏键，不跟随目录顺序变化。
  final Map<String, int[]> servings = new HashMap<>();
  final Map<String, String> notes = new HashMap<>();
  List<Learning> lessons = new ArrayList<>();
  Map<String, Boolean> decisions = new HashMap<>();

  void saveEdits(Map<String, List<String[]>> newFoods, Map<String, List<String[]>> newSteps,
      List<Learning> samples, Map<String, Boolean> usage) throws Exception {
    Map<String, List<String[]>> oldFoods = foods, oldSteps = steps;
    List<Learning> oldLessons = lessons;
    Map<String, Boolean> oldDecisions = decisions;
    foods = newFoods;
    steps = newSteps;
    lessons = samples;
    decisions = usage;
    try { save(); }
    catch (Exception e) {
      foods = oldFoods;
      steps = oldSteps;
      lessons = oldLessons;
      decisions = oldDecisions;
      throw e;
    }
  }
  final Map<String, long[]> cookLog = new HashMap<>();

  String note(String key) { String v = notes.get(key); return v == null ? "" : v; }
  int cookCount(String key) { long[] e = cookLog.get(key); return e == null ? 0 : (int) e[0]; }
  long lastCooked(String key) { long[] e = cookLog.get(key); return e == null ? 0L : e[1]; }

  int totalCookCount() {
    int sum = 0;
    for (long[] e : cookLog.values()) if (e != null && e[0] > 0) sum += (int) e[0];
    return sum;
  }

  static List<String> splitTags(String tagText) {
    if (tagText == null || tagText.trim().isEmpty()) return Collections.emptyList();
    LinkedHashSet<String> out = new LinkedHashSet<>();
    for (String part : tagText.split("[,，、;；\\s#＃]+")) {
      String clean = part.trim();
      if (!clean.isEmpty()) out.add(clean);
    }
    return new ArrayList<>(out);
  }

  void setNote(String key, String value) throws Exception {
    String old = notes.get(key), clean = value == null ? "" : value.trim();
    if (clean.isEmpty()) notes.remove(key); else notes.put(key, clean);
    try { save(); }
    catch (Exception e) { if (old == null) notes.remove(key); else notes.put(key, old); throw e; }
  }

  void recordCooked(String key) throws Exception {
    long[] old = cookLog.get(key);
    cookLog.put(key, new long[] {(old == null ? 0L : old[0]) + 1L, System.currentTimeMillis()});
    try { save(); }
    catch (Exception e) { if (old == null) cookLog.remove(key); else cookLog.put(key, old); throw e; }
  }

  void setServings(String key, int[] value) throws Exception {
    int[] old = servings.get(key);
    if (value == null) servings.remove(key);
    else servings.put(key, value);
    try { save(); }
    catch (Exception e) {
      if (old == null) servings.remove(key);
      else servings.put(key, old);
      throw e;
    }
  }

  List<String> pages(String key, int image) {
    List<String> pages = new ArrayList<>();
    if (!key.startsWith("photo:")) {
      for (int i = 0; i < images.size(); i++) {
        if (!key.isEmpty() && i != image) continue;
        String value = readings.get(images.get(i));
        if (value != null && !value.trim().isEmpty()) pages.add(value);
      }
    }
    return pages;
  }

  List<String> tipPages() {
    List<String> list = new ArrayList<>(images.size());
    for (String image : images) list.add(readings.getOrDefault(image, ""));
    return list;
  }

  // 没有键表示自动识别；空列表表示用户已清空。人数换算会修改数组，必须使用副本。
  Map<String, List<String[]>> foods = new HashMap<>(), steps = new HashMap<>();

  static volatile OfficialModel officialModel;

  static Import.Detail applyOfficial(Import.Detail d) {
    OfficialModel m = officialModel;
    if (m != null && d != null) m.apply(d);
    return d;
  }

  private static boolean rowsEqual(List<String[]> a, List<String[]> b) {
    if (a == b) return true;
    if (a == null || b == null || a.size() != b.size()) return false;
    for (int i = 0; i < a.size(); i++) if (!Arrays.equals(a.get(i), b.get(i))) return false;
    return true;
  }

  private static List<String[]> copyRows(List<String[]> rows) {
    List<String[]> copy = new ArrayList<>(rows.size());
    for (String[] row : rows) copy.add(row.clone());
    return copy;
  }

  static final String TIPS_HEADER = "\n\n小贴士：\n";

  private Import.Detail baseDetail(String key, String sourceTitle, String body, List<String> pages) {
    Import.Detail d;
    if (isBuiltin() && foods.containsKey(key) && steps.containsKey(key)) {
      d = new Import.Detail();
      int start = body.indexOf(TIPS_HEADER);
      if (start >= 0) d.tips = body.substring(start + TIPS_HEADER.length()).trim();
    } else d = Import.detail(sourceTitle, body, pages);
    d.manualFoods = foods.containsKey(key);
    d.manualSteps = steps.containsKey(key);
    if (d.manualFoods) {
      d.foods.clear();
      for (String[] row : foods.get(key)) d.foods.add(row.clone());
    }
    if (d.manualSteps) {
      d.steps = new ArrayList<>();
      for (String[] row : steps.get(key)) d.steps.add(row.clone());
    }
    return d;
  }

  Import.Detail detail(String key, String sourceTitle, String body, List<String> pages) {
    return applyOfficial(baseDetail(key, sourceTitle, body, pages));
  }

  private static void loadRows(JSONObject data, Map<String, List<String[]>> target, int width) {
    target.clear();
    if (data == null) return;
    for (Iterator<String> keys = data.keys(); keys.hasNext();) {
      String key = keys.next();
      JSONArray rows = data.optJSONArray(key);
      if (rows == null) continue;
      List<String[]> list = new ArrayList<>();
      for (int i = 0; i < rows.length(); i++) {
        JSONArray row = rows.optJSONArray(i);
        if (row == null || row.length() != width) continue;
        String[] values = new String[width];
        for (int j = 0; j < width; j++) values[j] = row.optString(j);
        if (!values[1].isEmpty() || width == 2 && !values[0].isEmpty()) list.add(values);
      }
      if (rows.length() == list.size()) target.put(key, list);
    }
  }

  private static JSONObject saveRows(Map<String, List<String[]>> source) throws JSONException {
    JSONObject data = new JSONObject();
    for (Map.Entry<String, List<String[]>> entry : source.entrySet()) {
      JSONArray rows = new JSONArray();
      for (String[] row : entry.getValue()) rows.put(new JSONArray(Arrays.asList(row)));
      data.put(entry.getKey(), rows);
    }
    return data;
  }

  Import.Detail adjusted(String[] item) {
    boolean child = item.length > 3;
    String key = child ? item[5] : "";
    int[] counts = servings.get(key);
    OfficialModel model = officialModel;
    if (model == null && counts == null && !foods.containsKey(key) && !steps.containsKey(key)) return null;
    Import.Detail detail = baseDetail(key, child ? item[3] : title, item[1],
        pages(key, child ? Integer.parseInt(item[4]) : -1));
    if (model != null) {
      List<String[]> prevFoods = detail.manualFoods ? null : copyRows(detail.foods);
      List<String[]> prevSteps = detail.manualSteps ? null : copyRows(detail.steps);
      model.apply(detail);
      if (prevFoods != null && !rowsEqual(prevFoods, detail.foods)) detail.manualFoods = true;
      if (prevSteps != null && !rowsEqual(prevSteps, detail.steps)) detail.manualSteps = true;
    }
    if (detail.empty()) return null;
    if (counts != null) detail.adjust(counts);
    return detail;
  }

  long version;
  private long cVer = -1;
  private String cTitle, cText, cKind;
  private int cImgs, cReads;
  private List<String[]> cCache;
  private void bumpVersion() { version = Math.max(version + 1, data().getBaseFile().lastModified()); cCache = null; }

  // 菜名、独立正文、原图下标、今日选择键、篇内收藏键。旧编号 #1 指向末道。
  List<String[]> children() {
    if (cCache != null && cVer == version && cImgs == images.size() && cReads == readings.size()
        && Objects.equals(cTitle, title) && Objects.equals(cText, text) && Objects.equals(cKind, kind)) return cCache;
    if (isTip() || isBuiltin()) return Collections.emptyList();
    List<String[]> parts = Import.dishes(title, text);
    boolean photo = parts.isEmpty();
    if (photo && !videoSource && images.size() >= 3 && !new File(dir, "video.mp4").isFile())
      parts = Import.photoDishes(title, text, images, readings);
    List<String[]> result = new ArrayList<>();
    Set<String> names = new HashSet<>();
    Set<String> duplicates = new HashSet<>();
    for (String[] d : parts) if (!names.add(d[0])) duplicates.add(d[0]);
    for (int i = 0; i < parts.size(); i++) {
      String[] d = parts.get(i);
      int image = images.size() == parts.size() + 1 ? i + 1 : -1;
      String key = photo ? "photo:" + images.get(image) : String.valueOf(i == parts.size() - 1 ? 1 : i + 2);
      String favorite = photo ? key : "name:" + d[0];
      if (!photo && duplicates.contains(d[0]))
        favorite += ":" + UUID.nameUUIDFromBytes(d[1].getBytes(java.nio.charset.StandardCharsets.UTF_8));
      result.add(new String[] {d[0], d[1], String.valueOf(image), dir.getName() + "#" + key, favorite});
    }
    cVer = version; cTitle = title; cText = text; cKind = kind; cImgs = images.size(); cReads = readings.size();
    return cCache = Collections.unmodifiableList(result);
  }

  boolean starred(String[] dish) {
    return dish == null ? star : dishStars.contains(dish[4]);
  }

  void toggleStar(String[] dish) throws Exception {
    boolean old = starred(dish);
    if (dish == null) star = !old;
    else if (old) dishStars.remove(dish[4]);
    else dishStars.add(dish[4]);
    try { save(); }
    catch (Exception e) {
      if (dish == null) star = old;
      else if (old) dishStars.add(dish[4]);
      else dishStars.remove(dish[4]);
      throw e;
    }
  }

  // 仅用于看图，限制左右翻页范围，不复制图片文件。
  Recipe singleImage(int index) {
    Recipe one = new Recipe(dir);
    if (index >= 0) one.images.add(images.get(index));
    return one;
  }

  String searchableTitle() {
    if (isBuiltin()) return title + " " + alias;
    if (isTip()) {
      String disp = Import.tipTitle(title, text);
      String base = disp.isEmpty() ? title : title + " " + disp;
      return alias.isEmpty() ? base : base + " " + alias;
    }
    return alias.isEmpty() ? title : title + " " + Import.shortName(title, text);
  }

  String name() {
    if (isTip()) {
      if (!alias.isEmpty()) return alias;
      String s = Import.tipTitle(title, text);
      if (!s.isEmpty()) return s;
      return title.trim().isEmpty() ? "做饭技巧" : title.trim();
    }
    if (isBuiltin()) return alias.isEmpty() ? title : alias;
    if (url.isEmpty()) return title;
    if (!alias.isEmpty()) return alias;
    if (title.isEmpty() && text.isEmpty()) return "";
    String s = Import.shortName(title, text);
    if (!s.isEmpty()) return s;
    if (videoSource) {
      String raw = title.trim();
      return raw.isEmpty() || raw.length() > 20 ? "视频菜谱" : raw;
    }
    return "待补菜名 · " + dir.getName().substring(0, Math.min(4, dir.getName().length()));
  }
  ArrayList<String> images = new ArrayList<>();
  // 用图片文件名关联校对结果，排序、删图后仍与原图对应。
  final Map<String, String> readings = new HashMap<>();
  boolean videoSource;

  String photoText() {
    StringBuilder out = new StringBuilder();
    for (String image : images) {
      String value = readings.get(image);
      if (value != null && !value.isEmpty()) out.append(value).append('\n');
    }
    return out.toString().trim();
  }

  Recipe(File f) {
    dir = f;
  }

  AtomicFile data() {
    return new AtomicFile(new File(dir, "recipe.json"));
  }

  void load() throws Exception {
    JSONObject o = new JSONObject(new String(data().readFully(), "UTF-8"));
    title = o.getString("title");
    alias = o.optString("alias");
    text = o.getString("text");
    url = o.getString("url");
    id = o.getString("id");
    tag = o.optString("tag");
    kind = o.optString("kind", "");
    rawText = o.optString("rawText", "");
    videoCaptions = o.optString("videoCaptions", "");
    category = o.optString("category", (isTip() ? TIP_TYPES : TYPES).contains(tag) ? tag : "");
    star = o.optBoolean("star");
    if (o.has("manualTipPoints") && !o.isNull("manualTipPoints")) {
      JSONArray tp = o.optJSONArray("manualTipPoints");
      if (tp != null) {
        List<String[]> list = new ArrayList<>(tp.length());
        for (int i = 0; i < tp.length(); i++) {
          JSONArray row = tp.optJSONArray(i);
          if (row == null || row.length() < 2) continue;
          String s = row.optString(0), d = row.optString(1);
          String img = row.length() >= 3 ? row.optString(2, "-1") : "-1";
          if (!s.isEmpty() || !d.isEmpty()) list.add(new String[] {s, d, img.isEmpty() ? "-1" : img});
        }
        manualTipPoints = list;
      } else manualTipPoints = null;
    } else manualTipPoints = null;
    loadRows(o.optJSONObject("manualFoods"), foods, 3);
    loadRows(o.optJSONObject("manualSteps"), steps, 2);
    lessons.clear();
    JSONArray history = o.optJSONArray("lessons");
    if (history != null) for (int i = 0; i < history.length(); i++) {
      try { lessons.add(Learning.read(history.getJSONObject(i))); }
      catch (JSONException ignored) { } // 单条样本损坏不影响菜谱读取
    }
    JSONObject samples = o.optJSONObject("lessons");
    if (samples != null) for (Iterator<String> keys = samples.keys(); keys.hasNext();) {
      String key = keys.next();
      try {
        if (!key.startsWith("correct:") && !key.startsWith("food:") && !key.startsWith("step:")) continue;
        JSONObject data = samples.getJSONObject(key);
        Learning sample = key.startsWith("correct:") ? Learning.readConfirmation(data) : Learning.read(key.startsWith("food:"), data);
        sample.dish = key.substring(key.indexOf(':') + 1);
        lessons.add(sample);
      } catch (JSONException ignored) { } // 单条样本损坏不影响菜谱读取
    }
    decisions.clear();
    JSONObject usage = o.optJSONObject("decisions");
    if (usage != null) for (Iterator<String> keys = usage.keys(); keys.hasNext();) {
      String key = keys.next();
      if (usage.opt(key) instanceof Boolean) decisions.put(key, usage.optBoolean(key));
    }
    servings.clear();
    JSONObject portions = o.optJSONObject("servings");
    if (portions != null) for (Iterator<String> keys = portions.keys(); keys.hasNext();) {
      String key = keys.next();
      JSONArray pair = portions.optJSONArray(key);
      if (pair != null && pair.optInt(0) > 0 && pair.optInt(1) > 0)
        servings.put(key, new int[] {pair.optInt(0), pair.optInt(1)});
    }
    notes.clear();
    JSONObject memo = o.optJSONObject("notes");
    if (memo != null) for (Iterator<String> keys = memo.keys(); keys.hasNext();) {
      String key = keys.next(), v = memo.optString(key).trim();
      if (!v.isEmpty()) notes.put(key, v);
    }
    cookLog.clear();
    JSONObject log = o.optJSONObject("cookLog");
    if (log != null) for (Iterator<String> keys = log.keys(); keys.hasNext();) {
      String key = keys.next();
      JSONArray pair = log.optJSONArray(key);
      if (pair != null && pair.optLong(0) > 0)
        cookLog.put(key, new long[] {pair.optLong(0), pair.optLong(1)});
    }
    dishStars.clear();
    JSONArray stars = o.optJSONArray("dishStars");
    if (stars != null) for (int i = 0; i < stars.length(); i++) dishStars.add(stars.optString(i));
    images.clear();
    JSONArray a = o.getJSONArray("images");
    videoSource = o.optBoolean("videoSource");
    readings.clear();
    JSONObject pages = o.optJSONObject("readings");
    for (int i = 0; i < a.length(); i++) {
      String image = a.getString(i);
      images.add(image);
      if (pages != null && pages.has(image)) readings.put(image, pages.getString(image));
    }
    bumpVersion();
  }

  static final class TooLarge extends IOException {
    TooLarge() { super("单篇菜谱数据超过备份上限 4 MB，请精简内容或撤销不需要的学习样本"); }
  }

  void save() throws Exception {
    dir.mkdirs();
    JSONObject o =
        new JSONObject()
            .put("title", title)
            .put("alias", alias)
            .put("text", text)
            .put("tag", tag)
            .put("category", category)
            .put("star", star)
            .put("url", url)
            .put("id", id)
            .put("images", new JSONArray(images));
    if (!kind.isEmpty()) o.put("kind", kind);
    if (!rawText.isEmpty()) o.put("rawText", rawText);
    if (!videoCaptions.isEmpty()) o.put("videoCaptions", videoCaptions);
    if (manualTipPoints != null) {
      JSONArray tp = new JSONArray();
      for (String[] row : manualTipPoints)
        tp.put(new JSONArray().put(row[0]).put(row[1]).put(row[2]));
      o.put("manualTipPoints", tp);
    }
    if (!dishStars.isEmpty()) o.put("dishStars", new JSONArray(dishStars));
    if (!foods.isEmpty()) o.put("manualFoods", saveRows(foods));
    if (!steps.isEmpty()) o.put("manualSteps", saveRows(steps));
    if (!lessons.isEmpty()) {
      JSONArray samples = new JSONArray();
      for (Learning sample : lessons) samples.put(sample.json().put("dish", sample.dish));
      o.put("lessons", samples);
    }
    if (!decisions.isEmpty()) o.put("decisions", new JSONObject(decisions));
    if (!servings.isEmpty()) {
      JSONObject portions = new JSONObject();
      for (Map.Entry<String, int[]> e : servings.entrySet())
        portions.put(e.getKey(), new JSONArray(e.getValue()));
      o.put("servings", portions);
    }
    if (!notes.isEmpty()) {
      JSONObject memo = new JSONObject();
      for (Map.Entry<String, String> e : notes.entrySet()) memo.put(e.getKey(), e.getValue());
      o.put("notes", memo);
    }
    if (!cookLog.isEmpty()) {
      JSONObject log = new JSONObject();
      for (Map.Entry<String, long[]> e : cookLog.entrySet())
        log.put(e.getKey(), new JSONArray().put(e.getValue()[0]).put(e.getValue()[1]));
      o.put("cookLog", log);
    }
    if (videoSource) o.put("videoSource", true);
    if (!readings.isEmpty()) {
      JSONObject pages = new JSONObject();
      for (String image : images) pages.put(image, readings.get(image));
      o.put("readings", pages);
    }
    byte[] bytes = o.toString().getBytes("UTF-8");
    if (bytes.length > Backup.MAX_JSON) throw new TooLarge();
    AtomicFile file = data();
    FileOutputStream out = file.startWrite();
    try {
      out.write(bytes);
      file.finishWrite(out);
    } catch (Exception e) {
      file.failWrite(out);
      throw e;
    }
    virtual = false;
    clean(false);
    bumpVersion();
  }

  void clean(boolean all) {
    File[] files = dir.listFiles();
    if (files != null)
      for (File f : files)
        if (all || (f.getName().endsWith(".pic") && !images.contains(f.getName()))) f.delete();
    if (all) dir.delete();
  }

  // 区分视频截图与后来手动添加的图文，沿用原来的图片关联和清理方式。
  File fresh(boolean screenshot) {
    dir.mkdirs();
    return new File(dir, (screenshot ? "frame-" : "photo-") + UUID.randomUUID() + ".pic");
  }

  void add(byte[] bytes) throws IOException {
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
    if (opts.outWidth < 1 || opts.outHeight < 1) throw new IOException();
    File f = fresh(false);
    try (FileOutputStream out = new FileOutputStream(f)) {
      out.write(bytes);
    }
    images.add(f.getName());
  }

  Bitmap bitmap(int index, int max) {
    String path = new File(dir, images.get(index)).getPath();
    BitmapFactory.Options opts = new BitmapFactory.Options();
    opts.inJustDecodeBounds = true;
    BitmapFactory.decodeFile(path, opts);
    opts.inSampleSize = 1;
    while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > max)
      opts.inSampleSize *= 2;
    opts.inJustDecodeBounds = false;
    Bitmap b = BitmapFactory.decodeFile(path, opts);
    if (b == null) return null;
    try {
      int ori = new ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
      Matrix m = new Matrix();
      if (ori == 6) m.postRotate(90); else if (ori == 3) m.postRotate(180); else if (ori == 8) m.postRotate(270);
      else if (ori == 2) m.postScale(-1, 1); else if (ori == 4) m.postScale(1, -1);
      else if (ori == 5) { m.postRotate(90); m.postScale(-1, 1); } else if (ori == 7) { m.postRotate(270); m.postScale(-1, 1); }
      if (!m.isIdentity()) {
        Bitmap rot = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (rot != b) { b.recycle(); return rot; }
      }
    } catch (Exception ignored) {}
    return b;
  }

  void crop(int pos, Bitmap src, int top, int cols, int rows) throws Exception {
    ArrayList<String> names = new ArrayList<>();
    int w = src.getWidth(), h = src.getHeight() - top;
    for (int y = 0; y < rows; y++)
      for (int x = 0; x < cols; x++) {
        Bitmap part =
            Bitmap.createBitmap(
                src,
                x * w / cols,
                top + y * h / rows,
                (x + 1) * w / cols - x * w / cols,
                (y + 1) * h / rows - y * h / rows);
        File file = fresh(false);
        try (FileOutputStream out = new FileOutputStream(file)) {
          if (!part.compress(Bitmap.CompressFormat.JPEG, 94, out)) throw new IOException();
        }
        if (part != src) part.recycle();
        names.add(file.getName());
      }
    images.remove(pos);
    images.addAll(pos, names);
  }
}
