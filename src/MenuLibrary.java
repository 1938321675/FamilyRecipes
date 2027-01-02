package cn.family.cookbook;

import android.app.*;
import android.content.*;
import android.graphics.Typeface;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.BiConsumer;
import org.json.*;

/** 离线菜单库：独立偏好存储历史快照与我的套餐，提供两栏管理、再来一桌与复用预览。 */
final class MenuLibrary {
  private static final String PREF = "menu_library", K_HIST = "history_json", K_SETS = "sets_json";
  private static final int MAX_HIST = 200;

  static final class DishRef {
    final String key, recipeId, title;
    int baseServ, targetServ;
    DishRef(String key, String recipeId, String title, int baseServ, int targetServ) {
      this.key = key == null ? "" : key;
      this.recipeId = recipeId == null || recipeId.isEmpty() ? this.key.split("#", 2)[0] : recipeId;
      this.title = title == null ? "" : title;
      boolean ok = baseServ > 0 && targetServ > 0;
      this.baseServ = ok ? baseServ : 0; this.targetServ = ok ? targetServ : 0;
    }
    DishRef copy() { return new DishRef(key, recipeId, title, baseServ, targetServ); }
    boolean hasServ() { return baseServ > 0 && targetServ > 0; }
    JSONObject toJson() throws JSONException { JSONObject o = new JSONObject().put("k", key).put("r", recipeId).put("t", title); return hasServ() ? o.put("b", baseServ).put("n", targetServ) : o; }
    static DishRef fromJson(JSONObject o) { return o == null ? null : new DishRef(o.optString("k"), o.optString("r"), o.optString("t"), o.optInt("b"), o.optInt("n")); }
  }
  static final class MenuEntry {
    final String id, date; final int meal; long updatedAt; boolean completed; List<DishRef> items;
    MenuEntry(String date, int meal, long updatedAt, boolean completed, List<DishRef> items) {
      this.id = date + "#" + meal; this.date = date; this.meal = meal; this.updatedAt = updatedAt; this.completed = completed; this.items = items;
    }
    JSONObject toJson() throws JSONException { return new JSONObject().put("d", date).put("m", meal).put("u", updatedAt).put("c", completed).put("i", itemsJson(items)); }
    static MenuEntry fromJson(JSONObject o) {
      String date = o == null ? "" : o.optString("d", ""); List<DishRef> list = o == null ? Collections.emptyList() : parseItems(o.optJSONArray("i"));
      return date.isEmpty() || list.isEmpty() ? null : new MenuEntry(date, o.optInt("m", 1) == 0 ? 0 : 1, o.optLong("u"), o.optBoolean("c"), list);
    }
  }
  static final class MenuSet {
    final String id; String name; long updatedAt; List<DishRef> items;
    MenuSet(String id, String name, long updatedAt, List<DishRef> items) { this.id = id; this.name = name; this.updatedAt = updatedAt; this.items = items; }
    JSONObject toJson() throws JSONException { return new JSONObject().put("id", id).put("name", name).put("u", updatedAt).put("i", itemsJson(items)); }
    static MenuSet fromJson(JSONObject o) {
      String id = o == null ? "" : o.optString("id", ""), name = o == null ? "" : o.optString("name", "").trim();
      return id.isEmpty() || name.isEmpty() ? null : new MenuSet(id, name, o.optLong("u"), parseItems(o.optJSONArray("i")));
    }
  }
  private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREF, Context.MODE_PRIVATE); }
  private static String mealLabel(int meal) { return meal == 0 ? "午餐" : "晚餐"; }
  private static void toast(Activity a, String s) { Toast.makeText(a, s, Toast.LENGTH_SHORT).show(); }
  private static boolean validRef(DishRef d, Map<String, String[]> choices, Map<String, Recipe> recipes) { return choices.containsKey(d.key) && recipes.get(d.recipeId) != null; }
  private static JSONArray itemsJson(List<DishRef> items) throws JSONException {
    JSONArray arr = new JSONArray(); for (DishRef d : items) arr.put(d.toJson()); return arr;
  }
  private static List<DishRef> parseItems(JSONArray arr) {
    List<DishRef> out = new ArrayList<>();
    if (arr != null) for (int i = 0; i < arr.length(); i++) {
      DishRef r = DishRef.fromJson(arr.optJSONObject(i));
      if (r != null && !r.key.isEmpty()) out.add(r);
    }
    return out;
  }
  private static List<DishRef> copyItems(List<DishRef> src) {
    List<DishRef> out = new ArrayList<>(src.size()); for (DishRef d : src) out.add(d.copy()); return out;
  }
  private static JSONArray readArr(Context c, String key) {
    String raw = prefs(c).getString(key, "");
    if (!raw.isEmpty()) try { return new JSONArray(raw); } catch (JSONException ignored) {}
    return new JSONArray();
  }
  private static int[] effectiveServ(String key, Map<String, int[]> mealServs, Map<String, String[]> choices, Map<String, Recipe> recipes) {
    int[] sv = mealServs == null ? null : mealServs.get(key);
    if (sv != null && sv.length == 2 && sv[0] > 0 && sv[1] > 0) return sv;
    String[] it = choices.get(key);
    if (it == null || key.endsWith("#all") || recipes == null) return null;
    Recipe r = recipes.get(it[2]); if (r == null) return null;
    int[] def = r.servings.get(it.length > 3 ? it[5] : "");
    return def != null && def.length == 2 && def[0] > 0 && def[1] > 0 ? def : null;
  }

  static List<DishRef> snapshot(Set<String> picked, Map<String, int[]> servings, Map<String, String[]> choices, Map<String, Recipe> recipes) {
    List<DishRef> out = new ArrayList<>();
    for (String key : picked) {
      String[] item = choices.get(key);
      String rid = item != null ? item[2] : key.split("#", 2)[0];
      String title = item != null ? (item.length > 3 ? item[3] : item[0]) : key;
      int[] sv = effectiveServ(key, servings, choices, recipes);
      out.add(new DishRef(key, rid, title, sv != null ? sv[0] : 0, sv != null ? sv[1] : 0));
    }
    return out;
  }

  private static void saveJsonArr(Context c, String key, JSONArray arr) { prefs(c).edit().putString(key, arr.toString()).apply(); }
  private static void sortHist(List<MenuEntry> l) { l.sort((a, b) -> { int dc = b.date.compareTo(a.date); return dc != 0 ? dc : Integer.compare(b.meal, a.meal); }); }
  static List<MenuEntry> loadHistory(Context c) {
    List<MenuEntry> out = new ArrayList<>(); JSONArray arr = readArr(c, K_HIST);
    for (int i = 0; i < arr.length(); i++) { MenuEntry e = MenuEntry.fromJson(arr.optJSONObject(i)); if (e != null) out.add(e); }
    sortHist(out); return out;
  }
  private static void saveHistory(Context c, List<MenuEntry> list) {
    sortHist(list); JSONArray arr = new JSONArray();
    for (int i = 0; i < Math.min(MAX_HIST, list.size()); i++) try { arr.put(list.get(i).toJson()); } catch (JSONException ignored) {}
    saveJsonArr(c, K_HIST, arr);
  }
  static void recordPlan(Context c, String date, int meal, Set<String> picked, Map<String, int[]> servings, Map<String, String[]> choices, Map<String, Recipe> recipes) {
    if (date == null || date.isEmpty() || picked == null || picked.isEmpty()) return;
    List<DishRef> items = snapshot(picked, servings, choices, recipes);
    if (items.isEmpty()) return;
    String id = date + "#" + meal;
    List<MenuEntry> hist = loadHistory(c); MenuEntry found = null;
    for (MenuEntry e : hist) if (id.equals(e.id)) { found = e; break; }
    if (found != null && found.completed) return; // 整餐已完成时保留完成时组合。
    if (found != null) { found.items = items; found.updatedAt = System.currentTimeMillis(); }
    else hist.add(new MenuEntry(date, meal, System.currentTimeMillis(), false, items));
    saveHistory(c, hist);
  }
  static void markCompleted(Context c, String date, int meal, List<DishRef> items) {
    if (date == null || date.isEmpty() || items == null || items.isEmpty()) return;
    String id = date + "#" + meal;
    List<MenuEntry> hist = loadHistory(c); MenuEntry found = null;
    for (MenuEntry e : hist) if (id.equals(e.id)) { found = e; break; }
    long now = System.currentTimeMillis();
    if (found != null) { found.items = copyItems(items); found.completed = true; found.updatedAt = now; }
    else hist.add(new MenuEntry(date, meal, now, true, copyItems(items)));
    saveHistory(c, hist);
  }
  static void deleteHistory(Context c, String id) {
    List<MenuEntry> hist = loadHistory(c);
    if (hist.removeIf(e -> id.equals(e.id))) saveHistory(c, hist);
  }
  static List<MenuSet> loadSets(Context c) {
    List<MenuSet> out = new ArrayList<>(); JSONArray arr = readArr(c, K_SETS);
    for (int i = 0; i < arr.length(); i++) { MenuSet s = MenuSet.fromJson(arr.optJSONObject(i)); if (s != null) out.add(s); }
    out.sort((a, b) -> Long.compare(b.updatedAt, a.updatedAt)); return out;
  }
  private static void saveSets(Context c, List<MenuSet> sets) {
    sets.sort((a, b) -> Long.compare(b.updatedAt, a.updatedAt)); JSONArray arr = new JSONArray();
    for (MenuSet s : sets) try { arr.put(s.toJson()); } catch (JSONException ignored) {}
    saveJsonArr(c, K_SETS, arr);
  }

  private static void promptName(Activity a, Theme theme, String title, String hint, String init, java.util.function.Consumer<String> onSave) {
    LinearLayout form = UiKit.box(a, null, false); UiKit.pad(form, 18, 10);
    EditText input = UiKit.input(theme, form, hint, init == null ? "" : init, false); input.selectAll();
    AlertDialog d = theme.dialog(a).setTitle(title).setView(form).setNegativeButton("取消", null).setPositiveButton("保存", null).show();
    d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      String name = input.getText().toString().trim();
      if (name.isEmpty()) { input.setError("请输入套餐名称"); input.requestFocus(); return; }
      d.dismiss(); onSave.accept(name);
    });
  }

  static void promptSaveSet(Activity a, Theme theme, String suggested, List<DishRef> items, Runnable after) {
    if (items == null || items.isEmpty()) { toast(a, "当前没有可收藏的菜品"); return; }
    promptName(a, theme, "收藏为套餐", "输入套餐名称", suggested, name -> {
      List<MenuSet> sets = loadSets(a);
      sets.add(new MenuSet(UUID.randomUUID().toString().substring(0, 8), name, System.currentTimeMillis(), copyItems(items)));
      saveSets(a, sets); toast(a, "已收藏套餐「" + name + "」");
      if (after != null) after.run();
    });
  }

  private static String dateAgo(int days) {
    Calendar cal = Calendar.getInstance(); if (days > 0) cal.add(Calendar.DAY_OF_YEAR, -days);
    return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(cal.getTime());
  }

  private static String summaryText(List<DishRef> items, Map<String, String[]> choices, Map<String, Recipe> recipes) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < Math.min(4, items.size()); i++) {
      if (i > 0) sb.append("、");
      DishRef d = items.get(i); sb.append(d.title).append(validRef(d, choices, recipes) ? "" : "(删)");
    }
    return items.size() > 4 ? sb.append(" 等").append(items.size()).append("道").toString() : sb.toString();
  }

  private static TextView chip(Activity a, Theme theme, LinearLayout row, String text, boolean on, Runnable click) {
    TextView b = UiKit.label(row, text, 12, theme.body);
    b.setSingleLine(); UiKit.pad(b, 10, 5); b.setMinHeight(UiKit.dp(a, 30)); b.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = UiKit.dp(a, 6); b.setLayoutParams(lp);
    UiKit.chipStyle(theme, b, on); b.setOnClickListener(v -> click.run());
    return b;
  }

  private static LinearLayout scrollRow(Activity a, LinearLayout host) {
    HorizontalScrollView s = new HorizontalScrollView(a); s.setHorizontalScrollBarEnabled(false);
    LinearLayout row = UiKit.box(a, null, true); s.addView(row); host.addView(s, -1, -2); return row;
  }

  static void promptQuickReuse(Activity a, Theme theme, int defaultMeal, LinkedHashMap<String, String[]> choices,
      Map<String, Recipe> recipes, Set<String> fridge, BiConsumer<List<DishRef>, Integer> onApply) {
    List<MenuEntry> hist = loadHistory(a); List<MenuSet> sets = loadSets(a);
    if (hist.isEmpty() && sets.isEmpty()) { toast(a, "暂无历史菜单或套餐"); return; }
    List<String> labels = new ArrayList<>(); List<Runnable> acts = new ArrayList<>();
    for (int i = 0; i < Math.min(8, hist.size()); i++) {
      MenuEntry e = hist.get(i); String t = e.date + " " + mealLabel(e.meal);
      labels.add(t + (e.completed ? "（已完成）" : "") + " · " + e.items.size() + "道");
      acts.add(() -> showReuseDialog(a, theme, t, e.items, e.meal, choices, recipes, fridge, onApply));
    }
    for (MenuSet s : sets) {
      labels.add("套餐：" + s.name + " · " + s.items.size() + "道");
      acts.add(() -> showReuseDialog(a, theme, s.name, s.items, defaultMeal, choices, recipes, fridge, onApply));
    }
    theme.dialog(a).setTitle("再来一桌").setItems(labels.toArray(new String[0]), (d, i) -> acts.get(i).run()).setNegativeButton("取消", null).show();
  }

  static void open(Main a, Runnable back, int defaultMeal, BiConsumer<List<DishRef>, Integer> onApply) {
    openTab(a, back, defaultMeal, 0, onApply);
  }

  private static void openTab(Main a, Runnable back, int defaultMeal, int initialTab, BiConsumer<List<DishRef>, Integer> onApply) {
    int[] tab = {initialTab}, dateFilter = {0}, mealFilter = {-1}; String[] kw = {""};
    a.screen(back); a.bar("菜单库", back);
    LinearLayout tabs = a.box(a.page, true); tabs.setPadding(0, 0, 0, a.dp(6));
    TextView tHist = a.action(tabs, "历史菜单", tab[0] == 0, () -> {}); a.grow(tHist); tHist.setMinHeight(a.dp(38));
    tabs.addView(new Space(a), a.dp(8), 1);
    TextView tSets = a.action(tabs, "我的套餐", tab[0] == 1, () -> {}); a.grow(tSets); tSets.setMinHeight(a.dp(38));
    LinearLayout body = a.box(a.page, false); body.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
    Runnable[] redraw = new Runnable[1];
    Runnable syncTabs = () -> {
      tHist.setBackground(tab[0] == 0 ? a.theme.tactileRipple(a.theme.accent, a.dp(12)) : a.theme.ripple(a.theme.accentSoft, a.dp(12), 0, 0));
      tHist.setTextColor(tab[0] == 0 ? a.theme.onAccent : a.theme.accent);
      tSets.setBackground(tab[0] == 1 ? a.theme.tactileRipple(a.theme.accent, a.dp(12)) : a.theme.ripple(a.theme.accentSoft, a.dp(12), 0, 0));
      tSets.setTextColor(tab[0] == 1 ? a.theme.onAccent : a.theme.accent);
    };
    tHist.setOnClickListener(v -> { if (tab[0] != 0) { tab[0] = 0; syncTabs.run(); redraw[0].run(); } });
    tSets.setOnClickListener(v -> { if (tab[0] != 1) { tab[0] = 1; syncTabs.run(); redraw[0].run(); } });
    syncTabs.run();
    redraw[0] = () -> {
      body.removeAllViews();
      LinkedHashMap<String, String[]> choices = a.menuChoices(); Map<String, Recipe> recipes = a.menuRecipes(); Set<String> fridge = Fridge.load(a);
      if (tab[0] == 0) {
        EditText search = UiKit.input(a.theme, body, "搜菜名或日期…", kw[0], false); search.setTextSize(14); UiKit.pad(search, 12, 8);
        LinearLayout fRow = scrollRow(a, body);
        String[] dLabels = {"全部日期", "今天", "近7天", "近30天"};
        for (int i = 0; i < dLabels.length; i++) { final int idx = i; chip(a, a.theme, fRow, dLabels[i], dateFilter[0] == idx, () -> { dateFilter[0] = idx; redraw[0].run(); }); }
        String[] mLabels = {"全部餐次", "午餐", "晚餐"}; int[] mVals = {-1, 0, 1};
        for (int i = 0; i < mLabels.length; i++) { final int mv = mVals[i]; chip(a, a.theme, fRow, mLabels[i], mealFilter[0] == mv, () -> { mealFilter[0] = mv; redraw[0].run(); }); }
        UiKit.gap(body, 6);
        ScrollView sv = new ScrollView(a); body.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout list = UiKit.box(a, null, false); sv.addView(list);
        Runnable fillHist = () -> {
          list.removeAllViews();
          String q = kw[0].trim().toLowerCase(Locale.ROOT);
          String cut = dateFilter[0] == 1 ? dateAgo(0) : dateFilter[0] == 2 ? dateAgo(6) : dateFilter[0] == 3 ? dateAgo(29) : "";
          List<MenuEntry> entries = loadHistory(a); int shown = 0;
          for (MenuEntry e : entries) {
            if ((!cut.isEmpty() && e.date.compareTo(cut) < 0) || (mealFilter[0] >= 0 && e.meal != mealFilter[0])) continue;
            if (!q.isEmpty()) {
              boolean hit = e.date.toLowerCase(Locale.ROOT).contains(q);
              for (DishRef d : e.items) if (d.title.toLowerCase(Locale.ROOT).contains(q)) { hit = true; break; }
              if (!hit) continue;
            }
            shown++;
            LinearLayout card = a.card(list), top = UiKit.box(a, card, true);
            TextView title = UiKit.label(top, e.date + " · " + mealLabel(e.meal), 15, a.theme.ink);
            title.setTypeface(Typeface.DEFAULT_BOLD); UiKit.grow(title);
            if (e.completed) UiKit.pill(top, "已完成", 11, a.theme.accent, a.theme.accentSoft, 8, 7, 2);
            UiKit.label(card, e.items.size() + " 道 · " + summaryText(e.items, choices, recipes), 13, a.theme.muted);
            card.setOnClickListener(v -> showHistoryDetail(a, back, defaultMeal, e, choices, recipes, fridge, onApply));
          }
          if (shown == 0) UiKit.pad(UiKit.label(list, entries.isEmpty() ? "暂无历史菜单，安排或完成一餐后自动记录" : "没有匹配的历史菜单", 14, a.theme.muted), 4, 24);
        };
        search.addTextChangedListener(new TextWatcher() {
          public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
          public void onTextChanged(CharSequence s, int st, int b, int c) {}
          public void afterTextChanged(Editable s) { kw[0] = s.toString(); fillHist.run(); }
        });
        fillHist.run();
      } else {
        ScrollView sv = new ScrollView(a); body.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout list = UiKit.box(a, null, false); sv.addView(list);
        List<MenuSet> sets = loadSets(a);
        for (MenuSet s : sets) {
          LinearLayout card = a.card(list), top = UiKit.box(a, card, true);
          TextView nm = UiKit.label(top, s.name, 16, a.theme.ink); nm.setTypeface(Typeface.DEFAULT_BOLD); UiKit.grow(nm);
          TextView use = a.action(top, "使用", true, () -> showReuseDialog(a, a.theme, s.name, s.items, defaultMeal, choices, recipes, fridge, onApply));
          use.setTextSize(12); use.setMinHeight(a.dp(30)); UiKit.pad(use, 10, 3);
          UiKit.label(card, s.items.size() + " 道 · " + (s.items.isEmpty() ? "暂无菜品" : summaryText(s.items, choices, recipes)), 13, a.theme.muted);
          card.setOnClickListener(v -> showSetDetail(a, back, defaultMeal, s, choices, recipes, fridge, onApply));
        }
        if (sets.isEmpty()) UiKit.pad(UiKit.label(list, "暂无套餐，可在今日菜单、历史菜单或整餐完成页收藏", 14, a.theme.muted), 4, 24);
      }
    };
    redraw[0].run();
  }

  private static void showHistoryDetail(Main a, Runnable back, int defaultMeal, MenuEntry e,
      LinkedHashMap<String, String[]> choices, Map<String, Recipe> recipes, Set<String> fridge, BiConsumer<List<DishRef>, Integer> onApply) {
    Runnable returnLib = () -> openTab(a, back, defaultMeal, 0, onApply); String title = e.date + " " + mealLabel(e.meal);
    a.screen(returnLib); a.bar(title, returnLib);
    UiKit.label(a.card(a.page), e.items.size() + " 道菜 · " + (e.completed ? "已完成" : "已安排"), 14, e.completed ? a.theme.accent : a.theme.muted)
        .setTypeface(Typeface.DEFAULT_BOLD);
    ScrollView sv = new ScrollView(a); a.page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout list = UiKit.box(a, null, false); sv.addView(list);
    for (DishRef d : e.items) {
      boolean ok = validRef(d, choices, recipes); LinearLayout row = a.card(list);
      UiKit.label(row, d.title + (ok ? "" : "（已删除）"), 15, ok ? a.theme.ink : a.theme.muted).setTypeface(Typeface.DEFAULT_BOLD);
      if (d.hasServ()) UiKit.label(row, "原记录 " + d.baseServ + "→" + d.targetServ + " 人", 12, a.theme.muted);
    }
    UiKit.pair(a.theme, a.page, "存为套餐", () -> promptSaveSet(a, a.theme, title, e.items, null),
        "再来一桌", () -> showReuseDialog(a, a.theme, title, e.items, e.meal, choices, recipes, fridge, onApply));
    UiKit.gap(a.page, 6);
    a.action(a.page, "删除此记录", false, () -> a.theme.dialog(a).setTitle("删除历史记录？")
        .setMessage("删除后不会自动恢复，不影响当前今日菜单与菜谱。").setNegativeButton("取消", null)
        .setPositiveButton("删除", (di, w) -> { deleteHistory(a, e.id); returnLib.run(); }).show());
  }

  private static void showSetDetail(Main a, Runnable back, int defaultMeal, MenuSet s,
      LinkedHashMap<String, String[]> choices, Map<String, Recipe> recipes, Set<String> fridge, BiConsumer<List<DishRef>, Integer> onApply) {
    Runnable returnLib = () -> openTab(a, back, defaultMeal, 1, onApply);
    Runnable refresh = () -> showSetDetail(a, back, defaultMeal, s, choices, recipes, fridge, onApply);
    Runnable persist = () -> {
      s.updatedAt = System.currentTimeMillis(); List<MenuSet> all = loadSets(a);
      for (MenuSet x : all) if (x.id.equals(s.id)) { x.name = s.name; x.updatedAt = s.updatedAt; x.items = copyItems(s.items); break; }
      saveSets(a, all);
    };
    a.screen(returnLib); a.bar(s.name, returnLib);
    LinearLayout ops = a.box(a.page, true);
    a.grow(a.action(ops, "改名", false, () -> promptName(a, a.theme, "重命名套餐", "套餐名称", s.name, n -> { s.name = n; persist.run(); refresh.run(); })));
    ops.addView(new Space(a), a.dp(8), 1);
    a.grow(a.action(ops, "＋ 加菜", false, () -> pickAddDish(a, a.theme, s, choices, recipes, () -> { persist.run(); refresh.run(); })));
    UiKit.gap(a.page, 6);
    ScrollView sv = new ScrollView(a); a.page.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout list = UiKit.box(a, null, false); sv.addView(list);
    for (int i = 0; i < s.items.size(); i++) {
      final int idx = i; DishRef d = s.items.get(i); boolean ok = validRef(d, choices, recipes);
      LinearLayout line = UiKit.box(a, a.card(list), true), info = UiKit.box(a, line, false); UiKit.grow(info);
      UiKit.label(info, d.title + (ok ? "" : "（已删除）"), 15, ok ? a.theme.ink : a.theme.muted).setTypeface(Typeface.DEFAULT_BOLD);
      if (d.hasServ()) UiKit.label(info, d.baseServ + "→" + d.targetServ + " 人", 12, a.theme.muted);
      if (ok) {
        TextView svBtn = a.action(line, d.hasServ() ? d.targetServ + "人" : "人数", false,
            () -> editDishServing(a, a.theme, d, choices.get(d.key), recipes.get(d.recipeId), () -> { persist.run(); refresh.run(); }));
        svBtn.setTextSize(12); svBtn.setMinHeight(a.dp(32)); UiKit.pad(svBtn, 8, 2); line.addView(new Space(a), a.dp(6), 1);
      }
      TextView del = a.action(line, "移出", false, () -> { s.items.remove(idx); persist.run(); refresh.run(); });
      del.setTextSize(12); del.setMinHeight(a.dp(32)); UiKit.pad(del, 8, 2);
    }
    if (s.items.isEmpty()) UiKit.pad(UiKit.label(list, "套餐已空，点上方「＋ 加菜」补充", 14, a.theme.muted), 4, 24);
    UiKit.pair(a.theme, a.page, "删除套餐", () -> a.theme.dialog(a).setTitle("删除套餐「" + s.name + "」？").setNegativeButton("取消", null)
        .setPositiveButton("删除", (di, w) -> { List<MenuSet> all = loadSets(a); all.removeIf(x -> x.id.equals(s.id)); saveSets(a, all); returnLib.run(); }).show(),
        "使用套餐", () -> showReuseDialog(a, a.theme, s.name, s.items, defaultMeal, choices, recipes, fridge, onApply));
  }

  private static void pickAddDish(Activity a, Theme theme, MenuSet s, LinkedHashMap<String, String[]> choices, Map<String, Recipe> recipes, Runnable after) {
    Set<String> has = new HashSet<>(); for (DishRef d : s.items) has.add(d.key);
    List<String> keys = new ArrayList<>(), names = new ArrayList<>();
    for (Map.Entry<String, String[]> e : choices.entrySet())
      if (!e.getKey().endsWith("#all") && !has.contains(e.getKey())) { keys.add(e.getKey()); names.add(e.getValue()[0]); }
    if (keys.isEmpty()) { toast(a, "没有可添加的其他菜品"); return; }
    theme.dialog(a).setTitle("添加菜品到套餐").setItems(names.toArray(new String[0]), (di, i) -> {
      String k = keys.get(i); String[] it = choices.get(k);
      int[] sv = effectiveServ(k, null, choices, recipes);
      s.items.add(new DishRef(k, it[2], it.length > 3 ? it[3] : it[0], sv != null ? sv[0] : 0, sv != null ? sv[1] : 0)); after.run();
    }).setNegativeButton("取消", null).show();
  }

  private static int baseServOf(DishRef d, String[] item, Recipe r) {
    if (d.baseServ > 0) return d.baseServ;
    if (item == null || r == null) return 0;
    boolean child = item.length > 3; String sk = child ? item[5] : "";
    int[] def = r.servings.get(sk); if (def != null && def[0] > 0) return def[0];
    List<String> pages = r.pages(sk, child ? Integer.parseInt(item[4]) : -1);
    Import.Detail det = r.detail(sk, child ? item[3] : r.title, item[1], pages);
    if (!det.empty()) {
      String h = det.original(child ? item[3] : item[0], item[1] + "\n" + TextUtils.join("\n", pages));
      if (h.matches("[1-9][0-9]?")) return Integer.parseInt(h);
    }
    return 0;
  }

  private static void editDishServing(Activity a, Theme theme, DishRef d, String[] item, Recipe r, Runnable after) {
    int hintBase = baseServOf(d, item, r);
    LinearLayout form = UiKit.box(a, null, false); UiKit.pad(form, 18, 10);
    UiKit.label(form, "原人数", 14, theme.accent);
    EditText base = UiKit.input(theme, form, "1-99", hintBase > 0 ? String.valueOf(hintBase) : "", false);
    UiKit.label(form, "目标人数", 14, theme.accent);
    EditText target = UiKit.input(theme, form, "1-99", d.targetServ > 0 ? String.valueOf(d.targetServ) : "", false);
    base.setInputType(InputType.TYPE_CLASS_NUMBER); target.setInputType(InputType.TYPE_CLASS_NUMBER);
    AlertDialog dialog = theme.dialog(a).setTitle("调整人数 · " + d.title).setView(form)
        .setPositiveButton("确定", null).setNegativeButton("取消", null).setNeutralButton(d.hasServ() ? "重置" : null, null).show();
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
      String bv = base.getText().toString().trim(), tv = target.getText().toString().trim();
      if (!bv.matches("[1-9][0-9]?")) { base.setError("请填 1-99"); return; }
      if (!tv.matches("[1-9][0-9]?")) { target.setError("请填 1-99"); return; }
      d.baseServ = Integer.parseInt(bv); d.targetServ = Integer.parseInt(tv); dialog.dismiss(); after.run();
    });
    if (d.hasServ()) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> { d.baseServ = d.targetServ = 0; dialog.dismiss(); after.run(); });
  }

  private static final class PreviewItem {
    final DishRef ref; final int origBase, origTarget, est, defBase;
    final String[] item; final Recipe recipe; final boolean exists, hasDetail, foodUnknown;
    final String type; final Fridge.Match fm; final List<CookPlan.Step> steps; boolean skipped;
    PreviewItem(DishRef ref, String[] item, Recipe r, Set<String> fridge) {
      this.ref = ref.copy(); this.origBase = this.ref.baseServ; this.origTarget = this.ref.targetServ;
      this.item = item; this.recipe = r; this.exists = item != null && r != null; this.skipped = !this.exists;
      if (!this.exists) { est = defBase = 0; hasDetail = foodUnknown = false; type = ""; fm = null; steps = Collections.emptyList(); return; }
      boolean child = item.length > 3; String dish = child ? item[3] : item[0], sk = child ? item[5] : "", pt = child ? "" : r.photoText();
      this.type = child ? Import.type(dish, item[1]) : ref.key.endsWith("#all") ? "合集" : r.type(dish);
      this.est = CookPlan.estimateDishMinutes(dish, item[1], pt);
      List<String> pages = r.pages(sk, child ? Integer.parseInt(item[4]) : -1);
      Import.Detail det = r.detail(sk, child ? dish : r.title, item[1], pages);
      this.hasDetail = !det.empty(); this.defBase = baseServOf(this.ref, item, r);
      this.steps = CookPlan.parse(dish, item[1], pt, det);
      Set<String> foods = ref.key.endsWith("#all") ? Collections.emptySet() : MenuPlanner.extractFoods(r, item, child, sk);
      this.foodUnknown = foods.isEmpty();
      this.fm = fridge.isEmpty() || this.foodUnknown ? null : Fridge.evaluate(fridge, foods);
    }
  }

  static void showReuseDialog(Activity a, Theme theme, String title, List<DishRef> sourceItems, int defaultMeal,
      LinkedHashMap<String, String[]> choices, Map<String, Recipe> recipes, Set<String> fridge, BiConsumer<List<DishRef>, Integer> onApply) {
    List<PreviewItem> items = new ArrayList<>();
    for (DishRef d : sourceItems) items.add(new PreviewItem(d, choices.get(d.key), recipes.get(d.recipeId), fridge));
    int[] targetMeal = {defaultMeal == 0 || defaultMeal == 1 ? defaultMeal : 1}, uniPeople = {0};
    ScrollView scroll = new ScrollView(a); LinearLayout root = UiKit.box(a, null, false); UiKit.pad(root, 14, 10); scroll.addView(root);
    AlertDialog dialog = theme.dialog(a).setTitle("复用 · " + title).setView(scroll).setNegativeButton("取消", null).create();
    dialog.show();
    Runnable[] redraw = new Runnable[1];
    redraw[0] = () -> {
      root.removeAllViews();
      LinearLayout mRow = UiKit.box(a, root, true);
      chip(a, theme, mRow, "午餐", targetMeal[0] == 0, () -> { targetMeal[0] = 0; redraw[0].run(); });
      chip(a, theme, mRow, "晚餐", targetMeal[0] == 1, () -> { targetMeal[0] = 1; redraw[0].run(); });
      UiKit.gap(root, 6);
      LinearLayout pRow = scrollRow(a, root);
      for (int p : new int[] {0, 1, 2, 3, 4, 6}) chip(a, theme, pRow, p == 0 ? "按原记录" : p + "人", uniPeople[0] == p, () -> {
        uniPeople[0] = p;
        for (PreviewItem pi : items) if (pi.exists) {
          if (p == 0) { pi.ref.baseServ = pi.origBase; pi.ref.targetServ = pi.origTarget; }
          else if (pi.hasDetail && pi.defBase > 0) { pi.ref.baseServ = pi.defBase; pi.ref.targetServ = p; }
        }
        redraw[0].run();
      });
      UiKit.gap(root, 8);
      List<List<CookPlan.Step>> activeSteps = new ArrayList<>(); Set<String> seenMiss = new HashSet<>(); List<String> allMiss = new ArrayList<>();
      int activeCount = 0, skipCount = 0, unknownCount = 0;
      for (PreviewItem pi : items) {
        if (pi.skipped || !pi.exists) { skipCount++; continue; }
        activeCount++; if (!pi.steps.isEmpty()) activeSteps.add(pi.steps);
        if (pi.foodUnknown) unknownCount++;
        else if (pi.fm != null) for (String m : pi.fm.missing) if (seenMiss.add(Fridge.norm(m))) allMiss.add(m);
      }
      int totalMin = activeSteps.isEmpty() ? 0 : CookPlan.totalMinutes(CookPlan.schedule(activeSteps));
      UiKit.label(root, "将应用 " + activeCount + " 道" + (skipCount > 0 ? " · 跳过 " + skipCount + " 道" : "")
          + " · " + (totalMin > 0 ? "并行约 " + totalMin + " 分钟" : "用时待补充"), 13, theme.ink).setTypeface(Typeface.DEFAULT_BOLD);
      if (!fridge.isEmpty() && activeCount > 0) {
        String fMsg = unknownCount == activeCount ? "冰箱缺料未知（缺少结构化食材）"
            : allMiss.isEmpty() ? (unknownCount > 0 ? "已知菜食材齐 · " + unknownCount + " 道缺料未知" : "冰箱食材已齐（不含调料）")
            : (unknownCount > 0 ? "整桌至少缺料 " : "整桌缺料 ") + allMiss.size() + " 种：" + Fridge.join(allMiss)
                + (unknownCount > 0 ? "（另 " + unknownCount + " 道未知）" : "");
        UiKit.label(root, fMsg, 12, unknownCount == activeCount ? theme.muted : (allMiss.isEmpty() && unknownCount == 0 ? theme.accent : theme.warmInk));
      }
      UiKit.gap(root, 6);
      for (PreviewItem pi : items) {
        LinearLayout card = UiKit.box(a, root, true);
        theme.applyCard(card, UiKit.dp(a, 10), UiKit.dp(a, 1), theme.framedCard ? UiKit.dp(a, 1) : 0); UiKit.pad(card, 10, 8);
        LinearLayout info = UiKit.box(a, card, false); UiKit.grow(info);
        UiKit.label(info, pi.ref.title + (!pi.exists ? "（已删除）" : ""), 14, !pi.exists || pi.skipped ? theme.muted : theme.ink).setTypeface(Typeface.DEFAULT_BOLD);
        if (!pi.exists) UiKit.label(info, "原菜已删除，自动跳过", 12, theme.warmInk);
        else {
          String svTxt = pi.ref.hasServ() ? pi.ref.targetServ + "人" : (uniPeople[0] > 0 && (!pi.hasDetail || pi.defBase <= 0) ? "未换算人数" : "默认人数");
          UiKit.label(info, pi.type + " · " + (pi.est > 0 ? "约 " + pi.est + " 分钟" : "用时未知") + " · " + svTxt, 12, theme.muted);
          if (!fridge.isEmpty() && pi.foodUnknown) UiKit.label(info, "缺料未知（缺少结构化食材）", 12, theme.muted);
          else if (pi.fm != null) UiKit.label(info, pi.fm.summary(), 12, pi.fm.missing.isEmpty() ? theme.accent : theme.warmInk);
          LinearLayout actCol = UiKit.box(a, card, false); actCol.setLayoutParams(new LinearLayout.LayoutParams(-2, -2)); actCol.setGravity(Gravity.END);
          if (!pi.skipped) {
            TextView svBtn = chip(a, theme, actCol, pi.ref.hasServ() ? pi.ref.targetServ + "人" : "人数",
                pi.ref.hasServ(), () -> editDishServing(a, theme, pi.ref, pi.item, pi.recipe, redraw[0]));
            ((LinearLayout.LayoutParams) svBtn.getLayoutParams()).bottomMargin = UiKit.dp(a, 4);
          }
          chip(a, theme, actCol, pi.skipped ? "恢复" : "跳过", pi.skipped, () -> { pi.skipped = !pi.skipped; redraw[0].run(); });
        }
        UiKit.gap(root, 6);
      }
      final int validCount = activeCount;
      TextView apply = UiKit.action(theme, root, validCount == 0 ? "无有效菜品" : "应用到" + mealLabel(targetMeal[0]), validCount > 0, () -> {
        if (validCount == 0) { toast(a, "没有可应用的有效菜品"); return; }
        List<DishRef> out = new ArrayList<>(); for (PreviewItem pi : items) if (pi.exists && !pi.skipped) out.add(pi.ref.copy());
        dialog.dismiss(); onApply.accept(out, targetMeal[0]);
      });
      if (validCount == 0) apply.setAlpha(0.55f);
    };
    redraw[0].run();
  }
}
