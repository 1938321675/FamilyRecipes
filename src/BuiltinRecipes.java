package cn.family.cookbook;

import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.*;
import java.util.*;
import org.json.*;

/** 只读随包菜谱。目录名同时用作今日菜单、收藏、备份与删除标记的稳定键。 */
final class BuiltinRecipes {
  private static volatile Set<String> covers;

  private static void initCovers(AssetManager assets) {
    Set<String> found = new HashSet<>();
    try {
      String[] names = assets.list("");
      if (names != null) for (String name : names) {
        if (name.startsWith("cover-") && name.endsWith(".webp")) {
          String id = name.substring(6, name.length() - 5);
          if (id.matches("[a-z0-9]{24}")) found.add("builtin-" + id);
        }
      }
    } catch (IOException ignored) {}
    covers = Collections.unmodifiableSet(found);
  }

  /** 用户已有本地照片时返回 null，确保用户实拍优先，且不混入 Recipe.images。 */
  static String coverAsset(Recipe r) {
    if (r == null || !r.isBuiltin() || !r.images.isEmpty()) return null;
    Set<String> c = covers;
    return c != null && c.contains(r.id) ? "cover-" + r.id.substring(8) + ".webp" : null;
  }

  static Bitmap decodeCover(AssetManager assets, String assetName, int max) {
    if (assets == null || assetName == null) return null;
    try (InputStream in = assets.open(assetName)) {
      byte[] data = Import.read(in, 2 * 1024 * 1024);
      BitmapFactory.Options opts = new BitmapFactory.Options();
      opts.inJustDecodeBounds = true;
      BitmapFactory.decodeByteArray(data, 0, data.length, opts);
      if (opts.outWidth < 1 || opts.outHeight < 1) return null;
      opts.inSampleSize = 1;
      while (Math.max(opts.outWidth, opts.outHeight) / opts.inSampleSize > max)
        opts.inSampleSize *= 2;
      opts.inJustDecodeBounds = false;
      return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    } catch (IOException | RuntimeException e) {
      return null;
    }
  }

  static String read(AssetManager assets, String name) throws IOException {
    return new String(Import.read(assets.open("builtin-" + name), 16 * 1024 * 1024), "UTF-8");
  }

  static void parseBuiltinSteps(JSONArray steps, List<String[]> actions, StringBuilder text) {
    int n = 0;
    for (int j = 0; j < steps.length(); j++) {
      Object entry = steps.opt(j);
      if (entry instanceof JSONObject) {
        String sec = ((JSONObject) entry).optString("section", "").trim();
        if (sec.isEmpty()) continue;
        actions.add(new String[] {sec, ""});
        text.append("\n\n【").append(sec).append('】');
      } else if (entry instanceof String) {
        String step = ((String) entry).trim();
        if (step.isEmpty()) continue;
        actions.add(new String[] {"", step});
        text.append('\n').append(++n).append(". ").append(step);
      }
    }
  }

  static void append(AssetManager assets, File root, List<Recipe> book, Set<String> occupied) {
    initCovers(assets);
    try {
      JSONArray entries = new JSONArray(read(assets, "recipes.json"));
      for (int i = 0; i < entries.length(); i++) {
        JSONObject item = entries.getJSONObject(i);
        String id = item.getString("id");
        if (!id.matches("[a-z0-9]{16,32}")) continue;
        String key = "builtin-" + id;
        if (!occupied.add(key) || occupied.contains(key + ".hidden")) continue;
        Recipe r = new Recipe(new File(root, key));
        r.virtual = true;
        r.id = key;
        r.title = item.getString("title");
        r.url = item.getString("url");
        r.category = item.getString("category");
        JSONArray foods = item.getJSONArray("foods"), steps = item.getJSONArray("steps");
        List<String[]> ingredients = new ArrayList<>(), actions = new ArrayList<>();
        StringBuilder text = new StringBuilder("食材：");
        for (int j = 0; j < foods.length(); j++) {
          JSONArray row = foods.getJSONArray(j);
          String name = row.getString(0), amount = row.getString(1);
          ingredients.add(new String[] {"", name, amount});
          text.append('\n').append(name).append(' ').append(amount);
        }
        text.append("\n\n做法：");
        parseBuiltinSteps(steps, actions, text);
        String tips = item.optString("tips");
        if (!tips.isEmpty()) text.append(Recipe.TIPS_HEADER).append(tips);
        r.text = text.toString();
        r.foods.put("", ingredients);
        r.steps.put("", actions);
        book.add(r);
      }
    } catch (IOException | JSONException e) {
      android.util.Log.w("BuiltinRecipes", "读取内置菜谱失败", e);
    }
  }
}
