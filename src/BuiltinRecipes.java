package cn.family.cookbook;

import android.content.res.AssetManager;
import java.io.*;
import java.util.*;
import org.json.*;

/** 只读随包菜谱。目录名同时用作今日菜单、收藏、备份与删除标记的稳定键。 */
final class BuiltinRecipes {
  static String read(AssetManager assets, String name) throws IOException {
    return new String(Import.read(assets.open("builtin-" + name), 16 * 1024 * 1024), "UTF-8");
  }

  static void append(AssetManager assets, File root, List<Recipe> book, Set<String> occupied) {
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
        for (int j = 0; j < steps.length(); j++) {
          String step = steps.getString(j);
          actions.add(new String[] {"", step});
          text.append('\n').append(j + 1).append(". ").append(step);
        }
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
