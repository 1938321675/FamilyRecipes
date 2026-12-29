package cn.family.cookbook;

import android.graphics.BitmapFactory;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;
import org.json.*;

// 每道菜一份 JSON；来源和菜品编号仅在包内有效，不写目录名、链接或原始键。
final class TrainingExport {
  private final ZipOutputStream zip;
  private final boolean images, cloud;
  private final byte[] buffer = new byte[32768];
  private int dishes, samples, tips, tipSamples, missing, unmatched, copied;
  private long jsonTotal;

  static final class Snapshot {
    final List<Item> items;
    final List<String> hashes;
    Snapshot(List<Item> items, List<String> hashes) { this.items = items; this.hashes = hashes; }
  }

  static final class Item {
    final File dir;
    final String sourceId, text;
    final List<String> images;
    final Map<String, String> readings;
    final List<String[]> children;
    final Map<String, JSONArray> recipeByDish;
    final JSONArray tipSamples;
    final int recipeCount, tipCount;
    Item(File dir, String sourceId, String text, List<String> images, Map<String, String> readings,
        List<String[]> children, Map<String, JSONArray> recipeByDish, JSONArray tipSamples, int recipeCount, int tipCount) {
      this.dir = dir; this.sourceId = sourceId; this.text = text; this.images = images; this.readings = readings;
      this.children = children; this.recipeByDish = recipeByDish; this.tipSamples = tipSamples;
      this.recipeCount = recipeCount; this.tipCount = tipCount;
    }
  }

  private TrainingExport(ZipOutputStream zip, boolean images, boolean cloud) {
    this.zip = zip; this.images = images; this.cloud = cloud;
  }

  // 主线程冻结只读快照，避免上传线程读取期间集合或菜谱字段被修改。
  static List<String> sampleHashes(List<Recipe> book) throws Exception {
    List<String> hashes = new ArrayList<>();
    for (Recipe r : book) for (Learning s : r.lessons) hashes.add(sampleHash(r, s, s.json()));
    return hashes;
  }

  private static String sampleHash(Recipe r, Learning s, JSONObject j) {
    return LearningCloud.sha256(r.dir.getName() + "\n" + s.dish + "\n" + j.toString());
  }

  static Snapshot snapshot(List<Recipe> book) throws Exception {
    List<Item> items = new ArrayList<>();
    List<String> hashes = new ArrayList<>();
    for (Recipe r : book) {
      if (r.lessons.isEmpty()) continue;
      Map<String, JSONArray> byDish = new LinkedHashMap<>();
      JSONArray tips = new JSONArray();
      int recipeCount = 0, tipCount = 0;
      for (Learning s : r.lessons) {
        JSONObject j = s.json();
        hashes.add(sampleHash(r, s, j));
        if (s.tip) { tips.put(j); tipCount++; }
        else { byDish.computeIfAbsent(s.dish, k -> new JSONArray()).put(j); recipeCount++; }
      }
      List<String[]> children = new ArrayList<>();
      for (String[] c : r.children()) children.add(c.clone());
      items.add(new Item(r.dir, LearningCloud.sha256(Learning.source(r)), r.text,
          new ArrayList<>(r.images), new HashMap<>(r.readings), children, byDish, tips, recipeCount, tipCount));
    }
    return new Snapshot(items, hashes);
  }

  static String write(List<Recipe> book, OutputStream out, boolean images) throws Exception {
    return writeSnapshot(snapshot(book), out, images, false);
  }

  static String writeCloud(Snapshot snap, OutputStream out, boolean images) throws Exception {
    OutputStream limited = new FilterOutputStream(out) {
      private long written;
      @Override public void write(int b) throws IOException { count(1); out.write(b); }
      @Override public void write(byte[] b, int off, int len) throws IOException { count(len); out.write(b, off, len); }
      private void count(int len) throws IOException {
        if ((written += len) > LearningCloud.MAX_ZIP) throw new IOException("训练包超过 12 MB 上限，请取消附带原图后重试");
      }
    };
    return writeSnapshot(snap, limited, images, true);
  }

  private static String writeSnapshot(Snapshot snap, OutputStream out, boolean images, boolean cloud) throws Exception {
    try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(out))) {
      TrainingExport pack = new TrainingExport(zip, images, cloud);
      Map<String, Integer> groups = new HashMap<>(), tipGroups = new HashMap<>();
      for (Item item : snap.items) {
        if (item.recipeCount > 0) {
          if (!groups.containsKey(item.sourceId)) groups.put(item.sourceId, groups.size() + 1);
          pack.recipe(item, groups.get(item.sourceId));
        }
        if (item.tipCount > 0) {
          if (!tipGroups.containsKey(item.sourceId)) tipGroups.put(item.sourceId, tipGroups.size() + 1);
          pack.tipRecipe(item, tipGroups.get(item.sourceId));
        }
      }
      if (!cloud && pack.samples == 0 && pack.tipSamples == 0) throw new IOException("还没有可导出的学习样本");
      JSONObject manifest = new JSONObject().put("format", "recipe-training-v2")
          .put("samples", pack.samples).put("dishes", pack.dishes).put("includeImages", images)
          .put("missingImages", pack.missing).put("unmatchedDishes", pack.unmatched)
          .put("source", "samples 按提交顺序排列；input 为识别时正文和图片文字，legacy 表示旧样本无快照；currentSource 和可选原图为导出时内容")
          .put("foods", "[分组,名称,用量]").put("steps", "[小标题,内容]")
          .put("positions", "按纠错前行序给出纠错后下标，从0开始；-1为删除，未关联的新行为新增");
      if (pack.tipSamples > 0) manifest.put("tips", pack.tips).put("tipSamples", pack.tipSamples)
          .put("tipFormat", "[主题词,要点说明,图片下标]").put("tipDir", "tips/");
      pack.json("manifest.json", manifest);
      if (pack.samples == 0 && pack.tipSamples == 0) return "空快照（0 份样本）";
      String countText = pack.tipSamples == 0 ? "共 " + pack.samples + " 份学习样本"
          : pack.samples == 0 ? "共 " + pack.tipSamples + " 份技巧样本"
          : "共 " + pack.samples + " 份菜谱样本、" + pack.tipSamples + " 份技巧样本";
      return countText + (images ? "，附图 " + pack.copied + " 张" : "")
          + (pack.missing == 0 ? "" : "\n已跳过 " + pack.missing + " 张缺失或无效的图片")
          + (pack.unmatched == 0 ? "" : "\n有 " + pack.unmatched + " 道菜无法匹配当前来源，仅导出样本");
    }
  }

  private void tipRecipe(Item item, int group) throws Exception {
    tipSamples += item.tipCount;
    JSONArray pages = new JSONArray();
    for (String name : item.images) {
      JSONObject page = new JSONObject().put("name", name).put("text", item.readings.getOrDefault(name, ""));
      if (images && !copyImage(item.dir, name, page)) missing++;
      pages.put(page);
    }
    JSONObject tip = new JSONObject().put("group", group).put("tip", ++tips).put("samples", item.tipSamples)
        .put("currentSource", new JSONObject().put("body", item.text).put("pages", pages));
    if (cloud) tip.put("sourceId", item.sourceId);
    json("tips/" + tips + ".json", tip);
  }

  private void recipe(Item item, int group) throws Exception {
    samples += item.recipeCount;
    for (String key : item.recipeByDish.keySet()) {
      JSONObject dish = new JSONObject().put("group", group).put("dish", ++dishes)
          .put("samples", item.recipeByDish.get(key));
      if (cloud) dish.put("sourceId", item.sourceId);
      String body = key.isEmpty() && item.children.isEmpty() ? item.text : null;
      int image = -1;
      for (String[] child : item.children) if (key.equals(child[4])) {
        if (body != null) { body = null; break; }
        body = child[1];
        image = Integer.parseInt(child[2]);
      }
      if (body == null) unmatched++;
      else {
        JSONArray pages = new JSONArray();
        for (int i = 0; i < item.images.size(); i++) {
          if (!key.isEmpty() && i != image) continue;
          String name = item.images.get(i);
          JSONObject page = new JSONObject().put("text", item.readings.getOrDefault(name, ""));
          if (images && !copyImage(item.dir, name, page)) missing++;
          pages.put(page);
        }
        dish.put("currentSource", new JSONObject().put("body", body).put("pages", pages));
      }
      json("dishes/" + dishes + ".json", dish);
    }
  }

  private boolean copyImage(File dir, String name, JSONObject page) throws Exception {
    if (!Backup.safeRecipeFile(name) || !name.endsWith(".pic")) return false;
    File file = new File(dir, name);
    if (!file.isFile() || !file.getCanonicalFile().equals(new File(dir.getCanonicalFile(), name))) return false;
    BitmapFactory.Options bounds = new BitmapFactory.Options();
    bounds.inJustDecodeBounds = true;
    BitmapFactory.decodeFile(file.getPath(), bounds);
    if (bounds.outWidth < 1 || bounds.outHeight < 1) return false;
    String path = "images/" + (++copied) + ".pic";
    page.put("file", path).put("mime", bounds.outMimeType);
    try (InputStream in = new FileInputStream(file)) {
      zip.putNextEntry(new ZipEntry(path));
      int n;
      while ((n = in.read(buffer)) != -1) zip.write(buffer, 0, n);
      zip.closeEntry();
    }
    return true;
  }

  private void json(String path, JSONObject data) throws IOException {
    byte[] bytes = data.toString().getBytes(StandardCharsets.UTF_8);
    if (cloud && bytes.length > LearningCloud.MAX_JSON)
      throw new IOException("单个数据文件超过 4 MB 上限");
    jsonTotal += bytes.length;
    if (cloud && jsonTotal > LearningCloud.MAX_JSON_TOTAL)
      throw new IOException("数据总量超过 32 MB 上限");
    zip.putNextEntry(new ZipEntry(path));
    zip.write(bytes);
    zip.closeEntry();
  }
}
