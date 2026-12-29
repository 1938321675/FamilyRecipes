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
  private final boolean images;
  private final byte[] buffer = new byte[32768];
  private int dishes, samples, missing, unmatched, copied;

  private TrainingExport(ZipOutputStream zip, boolean images) {
    this.zip = zip;
    this.images = images;
  }

  static String write(List<Recipe> book, OutputStream out, boolean images) throws Exception {
    try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(out))) {
      TrainingExport pack = new TrainingExport(zip, images);
      Map<String, Integer> groups = new HashMap<>();
      for (Recipe r : book) {
        if (r.lessons.isEmpty()) continue;
        String source = Learning.source(r);
        if (!groups.containsKey(source)) groups.put(source, groups.size() + 1);
        pack.recipe(r, groups.get(source));
      }
      if (pack.samples == 0) throw new IOException("还没有可导出的学习样本");
      pack.json("manifest.json", new JSONObject().put("format", "recipe-training-v1")
          .put("samples", pack.samples).put("dishes", pack.dishes).put("includeImages", images)
          .put("missingImages", pack.missing).put("unmatchedDishes", pack.unmatched)
          .put("source", "current_at_export").put("foods", "[分组,名称,用量]").put("steps", "[小标题,内容]")
          .put("positions", "按纠错前行序给出纠错后下标，从0开始；-1为删除，未关联的新行为新增"));
      return "共 " + pack.samples + " 份学习样本" + (images ? "，附图 " + pack.copied + " 张" : "")
          + (pack.missing == 0 ? "" : "\n已跳过 " + pack.missing + " 张缺失或无效的图片")
          + (pack.unmatched == 0 ? "" : "\n有 " + pack.unmatched + " 道菜无法匹配当前来源，仅导出样本");
    }
  }

  private void recipe(Recipe r, int group) throws Exception {
    Map<String, JSONArray> byDish = new LinkedHashMap<>();
    for (Map.Entry<String, Learning> entry : r.lessons.entrySet()) {
      String id = entry.getKey(), key = id.substring(id.indexOf(':') + 1);
      Learning sample = entry.getValue();
      String type = sample.confirmed != null ? "correct" : sample.food ? "food_correction" : "step_correction";
      byDish.computeIfAbsent(key, k -> new JSONArray()).put(sample.json().put("type", type));
      samples++;
    }
    List<String[]> children = r.children();
    for (String key : byDish.keySet()) {
      JSONObject dish = new JSONObject().put("group", group).put("dish", ++dishes).put("samples", byDish.get(key));
      String body = key.isEmpty() && children.isEmpty() ? r.text : null;
      int image = -1;
      for (String[] child : children) if (key.equals(child[4])) {
        if (body != null) { body = null; break; }
        body = child[1];
        image = Integer.parseInt(child[2]);
      }
      if (body == null) unmatched++;
      else {
        JSONArray pages = new JSONArray();
        for (int i = 0; i < r.images.size(); i++) {
          if (!key.isEmpty() && i != image) continue;
          String name = r.images.get(i);
          JSONObject page = new JSONObject().put("text", r.readings.getOrDefault(name, ""));
          if (images && !copyImage(r.dir, name, page)) missing++;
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
    zip.putNextEntry(new ZipEntry(path));
    zip.write(data.toString().getBytes(StandardCharsets.UTF_8));
    zip.closeEntry();
  }
}
