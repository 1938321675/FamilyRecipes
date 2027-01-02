package cn.family.cookbook;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.function.BiConsumer;

/** 智能配餐弹窗：后台构建候选，支持人数/时间/优先冰箱/预览用时缺料/锁菜换一桌，确认后才替换目标餐。 */
final class MenuPlanner {
  static final class Cand {
    final String key, dish, type, photoText, servingKey;
    final Recipe recipe;
    final String[] item;
    final boolean recent, hasDetail;
    final int est, baseServ, missingCount;
    final Fridge.Match fridgeMatch;
    Cand(String key, String dish, String type, String photoText, String servingKey, Recipe recipe, String[] item,
        boolean recent, boolean hasDetail, int est, int baseServ, Fridge.Match fridgeMatch) {
      this.key = key; this.dish = dish; this.type = type; this.photoText = photoText; this.servingKey = servingKey;
      this.recipe = recipe; this.item = item; this.recent = recent; this.hasDetail = hasDetail;
      this.est = est; this.baseServ = baseServ; this.fridgeMatch = fridgeMatch;
      this.missingCount = fridgeMatch != null && !fridgeMatch.hits.isEmpty() ? fridgeMatch.missing.size() : -1;
    }
    String[] toRow() { return new String[] {key, type, recent ? "1" : "0", String.valueOf(est), String.valueOf(missingCount)}; }
  }

  private static Set<String> extractFoods(Recipe r, String[] item, boolean child, String servingKey) {
    LinkedHashSet<String> out = new LinkedHashSet<>();
    List<String[]> manual = r.foods.get(servingKey);
    if (manual != null) for (String[] row : manual) {
      String n = Shopping.canonicalName(row[1] == null ? "" : row[1].trim());
      if (!n.isEmpty() && !Shopping.seasoning(n)) out.add(n);
    } else for (String[] it : Shopping.build(Collections.singletonList(child ? item[1] : (r.text + "\n" + r.photoText())))) {
      String n = Shopping.canonicalName(it[0]);
      if (!n.isEmpty() && !Shopping.seasoning(n)) out.add(n);
    }
    return out;
  }

  private static List<Cand> buildCandidates(Map<String, String[]> choices, Map<String, Recipe> recipes,
      Set<String> fridge, long now) {
    List<Cand> out = new ArrayList<>();
    for (Map.Entry<String, String[]> e : choices.entrySet()) {
      String key = e.getKey(); String[] item = e.getValue(); Recipe r = recipes.get(item[2]);
      if (key.endsWith("#all") || r == null) continue;
      boolean child = item.length > 3;
      String dish = child ? item[3] : item[0], photoText = child ? "" : r.photoText(), sk = child ? item[5] : "";
      long last = r.lastCooked(sk);
      int est = CookPlan.estimateDishMinutes(dish, item[1], photoText);
      Fridge.Match fm = fridge.isEmpty() ? null : Fridge.evaluate(fridge, extractFoods(r, item, child, sk));
      int[] def = r.servings.get(sk);
      List<String> pages = r.pages(sk, child ? Integer.parseInt(item[4]) : -1);
      Import.Detail detail = r.detail(sk, child ? dish : r.title, item[1], pages);
      int base = def != null && def[0] > 0 ? def[0] : 0;
      if (base == 0 && !detail.empty()) {
        String hint = detail.original(dish, item[1] + "\n" + TextUtils.join("\n", pages));
        if (hint.matches("[1-9][0-9]?")) base = Integer.parseInt(hint);
      }
      out.add(new Cand(key, dish, child ? Import.type(dish, item[1]) : r.type(dish), photoText, sk,
          r, item, last > 0 && now - last < 259200000L, !detail.empty(), est, base, fm));
    }
    return out;
  }

  private static int totalMinutes(List<Cand> chosen) {
    List<List<CookPlan.Step>> dishes = new ArrayList<>();
    for (Cand c : chosen) {
      boolean child = c.item.length > 3;
      List<String> pages = c.recipe.pages(c.servingKey, child ? Integer.parseInt(c.item[4]) : -1);
      Import.Detail d = c.recipe.detail(c.servingKey, child ? c.dish : c.recipe.title, c.item[1], pages);
      List<CookPlan.Step> steps = CookPlan.parse(c.dish, c.item[1], c.photoText, d);
      if (!steps.isEmpty()) dishes.add(steps);
    }
    return dishes.isEmpty() ? 0 : CookPlan.totalMinutes(CookPlan.schedule(dishes));
  }

  private static TextView chip(Activity a, Theme theme, LinearLayout row, String text, boolean on, Runnable click) {
    TextView b = UiKit.label(row, text, 12, theme.body);
    b.setSingleLine(); UiKit.pad(b, 10, 5); b.setMinHeight(UiKit.dp(a, 30)); b.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = UiKit.dp(a, 6); b.setLayoutParams(lp);
    UiKit.chipStyle(theme, b, on); b.setOnClickListener(v -> click.run());
    return b;
  }

  private static LinearLayout scrollRow(Activity a, LinearLayout root) {
    HorizontalScrollView s = new HorizontalScrollView(a); s.setHorizontalScrollBarEnabled(false);
    LinearLayout row = UiKit.box(a, null, true); s.addView(row); root.addView(s, -1, -2);
    return row;
  }

  private static void toast(Activity a, String s) { Toast.makeText(a, s, Toast.LENGTH_SHORT).show(); }

  static void show(Activity a, Theme theme, ExecutorService worker, String mealName,
      LinkedHashMap<String, String[]> snapChoices, Map<String, Recipe> snapRecipes,
      Set<String> fridge, BiConsumer<List<Cand>, Integer> onApply) {
    ScrollView scroll = new ScrollView(a);
    LinearLayout root = UiKit.box(a, null, false); UiKit.pad(root, 14, 10); scroll.addView(root);
    UiKit.pad(UiKit.label(root, "正在整理可配菜谱…", 14, theme.muted), 2, 16);
    boolean[] cancelled = {false};
    AlertDialog dialog = theme.dialog(a).setTitle("帮我配一桌 · " + mealName).setView(scroll)
        .setNegativeButton("取消", null).create();
    dialog.setOnDismissListener(d -> cancelled[0] = true);
    dialog.show();
    long now = System.currentTimeMillis();
    try {
      worker.execute(() -> {
        List<Cand> cands;
        try { cands = buildCandidates(snapChoices, snapRecipes, fridge, now); }
        catch (Exception e) {
          a.runOnUiThread(() -> { if (!cancelled[0] && !a.isFinishing() && !a.isDestroyed()) { toast(a, "整理菜谱失败，请重试"); dialog.dismiss(); } });
          return;
        }
        a.runOnUiThread(() -> {
          if (cancelled[0] || a.isFinishing() || a.isDestroyed()) return;
          if (cands.isEmpty()) { toast(a, "先添加几道菜谱再来配一桌吧"); dialog.dismiss(); return; }
          render(a, theme, dialog, root, cands, fridge, mealName, onApply);
        });
      });
    } catch (Exception e) { toast(a, "整理菜谱失败，请重试"); dialog.dismiss(); }
  }

  private static void render(Activity a, Theme theme, AlertDialog dialog, LinearLayout root,
      List<Cand> cands, Set<String> fridge, String mealName, BiConsumer<List<Cand>, Integer> onApply) {
    Map<String, Cand> byKey = new LinkedHashMap<>();
    List<String[]> rows = new ArrayList<>(cands.size());
    for (Cand c : cands) { byKey.put(c.key, c); rows.add(c.toRow()); }
    int[] mode = {0}, maxMin = {0}, people = {0};
    boolean[] preferFridge = {!fridge.isEmpty()};
    Set<String> locked = new LinkedHashSet<>();
    List<Cand> chosen = new ArrayList<>();
    Random rng = new Random();
    Runnable[] redraw = new Runnable[1];
    java.util.function.Consumer<Boolean> reroll = avoidOld -> {
      Set<String> prevKeys = new HashSet<>();
      if (avoidOld) for (Cand c : chosen) if (!locked.contains(c.key)) prevKeys.add(c.key);
      if (avoidOld && !chosen.isEmpty() && prevKeys.isEmpty()) { toast(a, "已全部锁定，取消锁定后再换"); return; }
      List<String> keys = CookPlan.autoMenu(rows, mode[0], maxMin[0], preferFridge[0] && !fridge.isEmpty(), locked, prevKeys, rng);
      Set<String> oldAll = new HashSet<>(prevKeys); oldAll.addAll(locked);
      if (avoidOld && keys.size() == chosen.size() && new HashSet<>(keys).equals(oldAll)) toast(a, "当前条件下暂无更多可替换菜谱");
      chosen.clear();
      for (String k : keys) { Cand c = byKey.get(k); if (c != null) chosen.add(c); }
      redraw[0].run();
    };
    redraw[0] = () -> {
      root.removeAllViews();
      String[] mNames = {"两菜一汤", "三菜一汤", "快手一人食"}; LinearLayout mRow = UiKit.box(a, root, true);
      for (int i = 0; i < mNames.length; i++) { final int idx = i; chip(a, theme, mRow, mNames[i], mode[0] == idx, () -> { mode[0] = idx; reroll.accept(false); }); }
      UiKit.gap(root, 6);
      LinearLayout pRow = scrollRow(a, root);
      for (int p : new int[] {0, 1, 2, 3, 4, 6}) chip(a, theme, pRow, p == 0 ? "按菜谱人数" : p + "人", people[0] == p, () -> { people[0] = p; redraw[0].run(); });
      UiKit.gap(root, 6);
      LinearLayout tRow = scrollRow(a, root);
      for (int t : new int[] {0, 15, 30, 45}) chip(a, theme, tRow, t == 0 ? "时间不限" : "≤" + t + "分", maxMin[0] == t, () -> { maxMin[0] = t; reroll.accept(false); });
      if (!fridge.isEmpty()) chip(a, theme, tRow, "优先冰箱", preferFridge[0], () -> { preferFridge[0] = !preferFridge[0]; reroll.accept(false); });
      else UiKit.label(root, "未添加冰箱食材，可在筛选中补充以启用缺料预览", 11, theme.muted);
      UiKit.gap(root, 8);
      int totalMin = totalMinutes(chosen), slotCount = CookPlan.menuSlots(mode[0]).length;
      UiKit.label(root, "预览 " + chosen.size() + " 道 · " + (totalMin > 0 ? "并行约 " + totalMin + " 分钟" : "用时待补充"), 13, theme.ink)
          .setTypeface(Typeface.DEFAULT_BOLD);
      if (chosen.size() < slotCount) UiKit.label(root, "候选不足：目标 " + slotCount + " 道，实际配出 " + chosen.size() + " 道", 12, theme.warmInk);
      if (maxMin[0] > 0 && totalMin > maxMin[0]) UiKit.label(root, "超出 " + maxMin[0] + " 分钟偏好（约 " + totalMin + " 分钟），可换一桌或放宽时间", 12, theme.warmInk);
      if (!fridge.isEmpty()) {
        Set<String> seen = new HashSet<>(); List<String> allMiss = new ArrayList<>(); boolean anyHit = false;
        for (Cand c : chosen) if (c.fridgeMatch != null) {
          if (!c.fridgeMatch.hits.isEmpty()) anyHit = true;
          for (String m : c.fridgeMatch.missing) if (seen.add(Fridge.norm(m))) allMiss.add(m);
        }
        if (preferFridge[0] && !anyHit && !chosen.isEmpty()) UiKit.label(root, "冰箱食材暂未匹配到足够菜谱，已按其他菜补齐", 12, theme.warmInk);
        UiKit.label(root, allMiss.isEmpty() ? "冰箱食材已齐（不含调料）" : "整桌缺料 " + allMiss.size() + " 种：" + Fridge.join(allMiss),
            12, allMiss.isEmpty() ? theme.accent : theme.muted);
      }
      UiKit.gap(root, 6);
      for (Cand c : chosen) {
        LinearLayout card = UiKit.box(a, root, true);
        theme.applyCard(card, UiKit.dp(a, 10), UiKit.dp(a, 1), theme.framedCard ? UiKit.dp(a, 1) : 0);
        UiKit.pad(card, 10, 8);
        LinearLayout info = UiKit.box(a, card, false); UiKit.grow(info);
        TextView nm = UiKit.label(info, c.dish, 14, theme.ink);
        nm.setTypeface(Typeface.DEFAULT_BOLD); nm.setMaxLines(1); nm.setEllipsize(TextUtils.TruncateAt.END);
        String meta = c.type + " · " + (c.est > 0 ? "约 " + c.est + " 分钟" : "用时未知")
            + (people[0] > 0 && (!c.hasDetail || c.baseServ <= 0) ? " · 未换算人数" : "");
        UiKit.label(info, meta, 12, theme.muted);
        if (c.fridgeMatch != null) UiKit.label(info, c.fridgeMatch.summary(), 12, c.fridgeMatch.missing.isEmpty() ? theme.accent : theme.warmInk);
        boolean on = locked.contains(c.key);
        chip(a, theme, card, on ? "已锁" : "锁定", on, () -> { if (!locked.remove(c.key)) locked.add(c.key); redraw[0].run(); });
        UiKit.gap(root, 6);
      }
      UiKit.gap(root, 4);
      LinearLayout ops = UiKit.box(a, root, true);
      UiKit.grow(UiKit.action(theme, ops, "换一桌", false, () -> reroll.accept(true)));
      ops.addView(new Space(a), UiKit.dp(a, 8), 1);
      UiKit.grow(UiKit.action(theme, ops, "确认替换" + mealName, true, () -> { dialog.dismiss(); onApply.accept(new ArrayList<>(chosen), people[0]); }));
    };
    reroll.accept(false);
  }
}
