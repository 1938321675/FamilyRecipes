package cn.family.cookbook;

import android.app.Activity;
import android.content.Context;
import android.text.TextUtils;
import android.widget.*;
import java.util.*;

/** 冰箱常备食材库：读写、标准化、匹配与管理弹窗。 */
final class Fridge {
  static final String[] QUICK = {"鸡蛋", "番茄", "土豆", "青椒", "豆腐", "五花肉", "鸡胸肉", "牛肉", "大虾", "葱", "姜", "蒜"};
  private static final String PREF_KEY = "fridge_items";

  static String norm(String s) {
    String c = Shopping.canonicalName(s == null ? "" : s.trim());
    return "西红柿".equals(c) ? "番茄" : "马铃薯".equals(c) ? "土豆" : c;
  }

  static Set<String> load(Activity a) {
    LinkedHashSet<String> out = new LinkedHashSet<>();
    for (String s : a.getPreferences(Context.MODE_PRIVATE).getString(PREF_KEY, "").split("\\n")) {
      String c = norm(s);
      if (!c.isEmpty()) out.add(c);
    }
    return out;
  }

  static void save(Activity a, Collection<String> items) {
    a.getPreferences(Context.MODE_PRIVATE).edit().putString(PREF_KEY, TextUtils.join("\n", items)).apply();
  }

  static boolean contains(Set<String> fridge, String food) {
    if (fridge.isEmpty()) return false;
    String n = norm(food);
    if (n.isEmpty()) return false;
    if (fridge.contains(n)) return true;
    if (n.length() >= 2) for (String f : fridge) if (f.length() >= 2 && (f.contains(n) || n.contains(f))) return true;
    return false;
  }

  static List<String> match(Set<String> fridge, Set<String> foods) {
    List<String> hits = new ArrayList<>();
    for (String f : foods) if (contains(fridge, f)) hits.add(f);
    return hits;
  }

  static String joinHits(List<String> hits) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < Math.min(3, hits.size()); i++) { if (i > 0) sb.append('、'); sb.append(hits.get(i)); }
    return hits.size() > 3 ? sb.append("等").append(hits.size()).append("种").toString() : sb.toString();
  }

  static void showDialog(Activity a, Theme theme, Runnable after) {
    LinkedHashSet<String> cur = new LinkedHashSet<>(load(a));
    ScrollView scroll = new ScrollView(a); LinearLayout box = UiKit.box(a, null, false); UiKit.pad(box, 16, 10); scroll.addView(box);
    LinearLayout addRow = UiKit.box(a, box, true);
    EditText input = UiKit.input(theme, addRow, "输入家里食材，逗号或空格分隔", "", false); UiKit.grow(input);
    LinearLayout curWrap = UiKit.box(a, null, false), quickWrap = UiKit.box(a, null, false);
    Runnable[] redraw = new Runnable[1];
    Runnable addAct = () -> {
      for (String p : input.getText().toString().trim().split("[,，、;；\\s\\n]+")) { String c = norm(p); if (!c.isEmpty()) cur.add(c); }
      input.setText(""); redraw[0].run();
    };
    TextView addBtn = UiKit.action(theme, addRow, "添加", true, addAct); addBtn.setMinHeight(UiKit.dp(a, 38)); UiKit.pad(addBtn, 12, 4);
    UiKit.gap(box, 8); UiKit.label(box, "当前冰箱（点击移出）", 13, theme.muted); UiKit.gap(box, 4); box.addView(curWrap, -1, -2);
    UiKit.gap(box, 10); UiKit.label(box, "常见食材快捷勾选", 13, theme.muted); UiKit.gap(box, 4); box.addView(quickWrap, -1, -2);
    java.util.function.BiConsumer<LinearLayout, Collection<String>> fill = (host, list) -> {
      host.removeAllViews(); LinearLayout row = null; int n = 0;
      for (String it : list) {
        if (row == null || n++ % 4 == 0) { row = UiKit.box(a, host, true); row.setPadding(0, 0, 0, UiKit.dp(a, 6)); }
        boolean on = cur.contains(it);
        TextView chip = UiKit.label(row, host == curWrap ? it + " ×" : it, 13, on ? theme.accent : theme.body);
        chip.setSingleLine(); UiKit.pad(chip, 9, 4);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.rightMargin = UiKit.dp(a, 6); chip.setLayoutParams(lp);
        UiKit.chipStyle(theme, chip, on);
        chip.setOnClickListener(v -> { if (!cur.remove(it)) cur.add(it); redraw[0].run(); });
      }
      if (host == curWrap && cur.isEmpty()) UiKit.label(host, "暂未添加食材", 13, theme.muted);
    };
    redraw[0] = () -> { fill.accept(curWrap, new ArrayList<>(cur)); fill.accept(quickWrap, Arrays.asList(QUICK)); };
    redraw[0].run();
    theme.dialog(a).setTitle("冰箱常备食材").setView(scroll)
        .setNeutralButton("清空", (d, w) -> { save(a, Collections.emptyList()); if (after != null) after.run(); })
        .setNegativeButton("取消", null)
        .setPositiveButton("保存", (d, w) -> { addAct.run(); save(a, cur); if (after != null) after.run(); }).show();
  }
}
