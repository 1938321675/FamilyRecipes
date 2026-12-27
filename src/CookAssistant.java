package cn.family.cookbook;

import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;
import cn.family.cookbook.CookPlan.Step;
import static cn.family.cookbook.Main.*;

final class CookAssistant {
  private final Main m;
  private final List<List<Step>> original, dishes = new ArrayList<>();
  private final List<String> names;
  private final List<Recipe> recipes;
  private final List<Integer> images;
  private final SharedPreferences prefs;
  private final String key;
  private final Map<Step, Integer> owner = new IdentityHashMap<>();
  private final Set<Step> done = new HashSet<>();
  private final Map<Step, Long> timers = new LinkedHashMap<>();
  private List<Step> plan;
  private Step current;
  private long started, finished;
  private boolean overview;
  private int filter = -1;

  CookAssistant(Main m, List<List<Step>> dishes, List<String> names, List<Recipe> recipes,
      List<Integer> images, String planKey) {
    this.m = m;
    original = dishes;
    this.names = names;
    this.recipes = recipes;
    this.images = images;
    key = planKey;
    prefs = m.getSharedPreferences("cook_assistant", 0);
    String saved = prefs.getString(key, null);
    if (saved != null) try {
      restore(new JSONArray(saved));
      return;
    } catch (JSONException e) { m.say("无法读取上次进度，已重新排程"); }
    reset();
  }

  private void reset() {
    dishes.clear();
    for (List<Step> dish : original) dishes.add(new ArrayList<>(dish));
    done.clear();
    timers.clear();
    started = System.currentTimeMillis();
    finished = 0;
    current = null;
    overview = false;
    filter = -1;
    schedule();
  }

  // 临时步骤与其进度一起保存，不用重排后的时间线下标匹配原谱。
  private void save() {
    JSONArray data = new JSONArray().put(started).put(finished);
    for (List<Step> dish : dishes) {
      JSONArray rows = new JSONArray();
      for (Step s : dish) rows.put(new JSONArray().put(s.text).put(s.minutes).put(s.seconds)
          .put(s.waitOnly).put(s.estimated).put(s.soupPot).put(done.contains(s))
          .put(timers.getOrDefault(s, 0L)).put(s == current));
      data.put(rows);
    }
    prefs.edit().putString(key, data.toString()).apply();
  }

  private void restore(JSONArray data) throws JSONException {
    started = data.getLong(0);
    finished = data.getLong(1);
    if (data.length() != names.size() + 2) throw new JSONException("菜单已变更");
    for (int i = 0; i < names.size(); i++) {
      JSONArray rows = data.getJSONArray(i + 2);
      List<Step> dish = new ArrayList<>();
      dishes.add(dish);
      for (int j = 0; j < rows.length(); j++) {
        JSONArray row = rows.getJSONArray(j);
        Step s = new Step(names.get(i), row.getString(0), row.getInt(1), row.getBoolean(3), row.getBoolean(4));
        s.seconds = row.getInt(2);
        s.soupPot = row.getBoolean(5);
        dish.add(s);
        if (row.getBoolean(6)) done.add(s);
        if (row.getLong(7) != 0) timers.put(s, row.getLong(7));
        if (row.getBoolean(8)) current = s;
      }
    }
    schedule();
  }

  private void schedule() {
    owner.clear();
    for (int i = 0; i < dishes.size(); i++) for (Step s : dishes.get(i)) owner.put(s, i);
    plan = CookPlan.schedule(dishes);
    done.retainAll(plan);
    timers.keySet().retainAll(plan);
    if (!plan.contains(current)) current = next(null);
    if (current == null) overview = true;
    boolean complete = !plan.isEmpty() && done.size() == plan.size();
    for (List<Step> dish : dishes) if (dish.isEmpty()) complete = false;
    if (!complete) finished = 0;
    else if (finished == 0) finished = System.currentTimeMillis();
  }

  // 启动等待后只穿插其他菜，不能直接推荐本菜的收尾或另一道汤锅操作。
  private Step next(Step skip) {
    Step waiting = null;
    Set<Integer> blocked = new HashSet<>();
    boolean pot = false;
    for (Step s : plan) if (timers.containsKey(s) && s.waitOnly) {
      blocked.add(owner.get(s));
      pot |= s.soupPot;
    }
    for (Step s : plan) {
      if (s == skip || done.contains(s)) continue;
      if (timers.containsKey(s)) {
        if (timers.get(s) <= System.currentTimeMillis()) return s;
        if (waiting == null) waiting = s;
      } else if (pot && s.soupPot) blocked.add(owner.get(s));
      else if (!blocked.contains(owner.get(s))) return s;
    }
    return waiting;
  }

  private String title(Step s) {
    List<Step> dish = dishes.get(owner.get(s));
    return s.dish + " · 第 " + (dish.indexOf(s) + 1) + "/" + dish.size() + " 步";
  }

  private String duration(Step s) {
    int sec = s.seconds;
    return (s.estimated ? "约 " : "") + (sec >= 60 ? sec / 60 + " 分钟" : "")
        + (sec % 60 == 0 ? "" : sec % 60 + " 秒");
  }

  private String clock(long sec) {
    return String.format(Locale.ROOT, "%02d:%02d", sec / 60, sec % 60);
  }

  private void jump(Step s) {
    current = s;
    overview = false;
    show();
  }

  private LinearLayout strip(LinearLayout parent) {
    HorizontalScrollView scroll = new HorizontalScrollView(m);
    parent.addView(scroll, -1, -2);
    LinearLayout row = m.box(null, true);
    scroll.addView(row);
    return row;
  }

  private void timerBar(LinearLayout page) {
    if (timers.isEmpty()) return;
    LinearLayout line = m.box(page, true);
    if (timers.size() > 1) m.label(line, timers.size() + " 项 ›  ", 14, GREEN);
    LinearLayout bar = strip(line);
    Map<Step, TextView> labels = new LinkedHashMap<>();
    for (Step s : timers.keySet()) {
      TextView label = m.action(bar, "", true, () -> jump(s));
      label.setSingleLine();
      label.setMaxWidth(m.dp(220));
      label.setEllipsize(TextUtils.TruncateAt.START);
      labels.put(s, label);
      m.action(bar, "取消", false, () -> cancel(s));
      bar.addView(new Space(m), m.dp(8), 1);
    }
    Runnable tick = new Runnable() {
      public void run() {
        if (page != m.page || !bar.isAttachedToWindow()) return;
        long now = System.currentTimeMillis();
        boolean running = false;
        for (Step s : labels.keySet()) {
          long end = timers.get(s);
          long left = Math.max(0, (end - now + 999) / 1000);
          TextView label = labels.get(s);
          if (!Long.valueOf(left).equals(label.getTag())) {
            label.setTag(left);
            label.setText(title(s) + "  " + (left > 0 ? clock(left) : "到时 · 去确认"));
            if (left <= 0) m.bg(label, ORANGE, 15);
          }
          // 负值保留截止时刻，标记已经提醒，但仍须手动确认完成。
          if (end > 0 && left <= 0 && page.hasWindowFocus()) {
            timers.put(s, -end);
            m.say(title(s) + " 时间到，请检查火候和熟度");
            save();
          }
          running |= timers.get(s) > 0;
        }
        if (running) bar.postDelayed(this, 250);
      }
    };
    bar.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
      public void onViewAttachedToWindow(View v) { v.post(tick); }
      public void onViewDetachedFromWindow(View v) { v.removeCallbacks(tick); }
    });
    if (bar.isAttachedToWindow()) bar.post(tick);
  }

  private void cancel(Step s) {
    new AlertDialog.Builder(m).setTitle("取消计时？").setMessage(title(s))
        .setNegativeButton("继续计时", null).setPositiveButton("取消计时", (d, i) -> {
          timers.remove(s);
          show();
        }).show();
  }

  void show() {
    save();
    LinearLayout head = m.kitchen(3, "做菜助手", m::planDay);
    LinearLayout page = m.page;
    page.setKeepScreenOn(true);
    m.label(head, done.size() + " / " + plan.size() + " 步", 16, GREEN);
    ProgressBar progress = new ProgressBar(m, null, android.R.attr.progressBarStyleHorizontal);
    progress.setMax(Math.max(1, plan.size()));
    progress.setProgress(done.size());
    page.addView(progress, -1, m.dp(8));
    if (finished == 0) {
      LinearLayout tabs = m.box(page, true);
      m.grow(m.action(tabs, "跟着做", !overview, () -> { if (current != null) jump(current); }));
      m.grow(m.action(tabs, "全部步骤", overview, () -> {
        if (current != null && filter != owner.get(current)) filter = -1;
        overview = true;
        show();
      }));
      timerBar(page);
      if (overview) filters(page);
    }
    m.gap(page, 6);
    ScrollView scroll = new ScrollView(m);
    page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout body = m.box(null, false);
    scroll.addView(body);
    if (finished != 0) summary(body);
    else if (overview) timeline(body, page);
    else guide(body, page, current);
    m.gap(page, 6);
  }

  private void guide(LinearLayout body, LinearLayout page, Step s) {
    int i = owner.get(s), at = plan.indexOf(s);
    LinearLayout head = m.box(body, true);
    m.grow(m.label(head, title(s), 20, GREEN));
    menu(head, s);
    Recipe r = recipes.get(i);
    int image = images.get(i);
    if (r != null && image >= 0 && image < r.images.size()) {
      m.cover(body, r, image, true);
      View photo = body.getChildAt(body.getChildCount() - 1);
      photo.setContentDescription("查看原图");
      photo.setOnClickListener(v -> m.view(r, image, this::show));
    }
    LinearLayout card = m.card(body);
    m.label(card, s.text, 25, INK);
    m.gap(card, 8);
    boolean timed = timers.containsKey(s), completed = done.contains(s);
    m.label(card, kind(s) + " · " + duration(s) + (completed ? " · 已完成" : ""), 15, GREEN);
    if (!completed && !timed) m.action(card, "开始计时  " + clock(s.seconds), false, () -> {
      timers.put(s, System.currentTimeMillis() + s.seconds * 1000L);
      Step other = next(s);
      jump(s.waitOnly && other != null ? other : s);
    });
    if (timed) m.action(card, "取消计时", false, () -> cancel(s));
    m.label(card, s.waitOnly ? "可穿插做其他菜，留意火候和水量。到时请确认完成。" : "时间仅供参考，请核对火候和熟度。", 13, ORANGE);
    Step following = next(s);
    if (following != null) {
      TextView preview = m.label(body, "下一步  ·  " + following.dish + "  " + following.text, 16, MUTED);
      preview.setMaxLines(2);
      preview.setEllipsize(TextUtils.TruncateAt.END);
      preview.setOnClickListener(v -> jump(following));
    }
    LinearLayout nav = m.box(page, true);
    TextView prev = m.action(nav, "上一步", false, () -> jump(plan.get(at - 1)));
    prev.setEnabled(at > 0);
    if (at == 0) prev.setAlpha(.45f);
    nav.addView(new Space(m), m.dp(8), 1);
    String button = completed ? "下一步" : s.waitOnly ? "确认等待完成" : "完成，下一步";
    m.grow(m.action(nav, button, true, () -> {
      if (completed) advance(s);
      else if (timers.getOrDefault(s, 0L) > System.currentTimeMillis())
        new AlertDialog.Builder(m).setTitle("计时未结束，确认提前完成？")
            .setNegativeButton("继续计时", null).setPositiveButton("确认完成", (d, n) -> complete(s)).show();
      else complete(s);
    }));
  }

  private void complete(Step s) {
    timers.remove(s);
    done.add(s);
    if (done.containsAll(dishes.get(owner.get(s)))) m.say("「" + s.dish + "」完成啦！");
    schedule();
    advance(s);
  }

  private void advance(Step s) {
    Step following = next(s);
    if (following == null) { overview = true; filter = -1; show(); }
    else jump(following);
  }

  private String kind(Step s) {
    if (s.waitOnly) return s.soupPot ? "汤锅慢炖" : "离锅等待";
    return s.soupPot ? "汤锅动手" : "动手";
  }

  private void filters(LinearLayout page) {
    LinearLayout chips = strip(page);
    HorizontalScrollView strip = (HorizontalScrollView) chips.getParent();
    for (int i = -1; i < dishes.size(); i++) {
      int id = i;
      TextView chip = m.action(chips, i == -1 ? "全部" : names.get(i), filter == i, () -> { filter = id; show(); });
      chip.setSingleLine();
      chip.setMaxWidth(m.dp(200));
      chip.setEllipsize(TextUtils.TruncateAt.END);
      if (filter == i) chip.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
          strip.post(() -> strip.scrollTo((l + r - strip.getWidth()) / 2, 0)));
    }
  }

  private void timeline(LinearLayout body, LinearLayout page) {
    int total = 0, serial = 0;
    for (Step s : plan) {
      total = Math.max(total, s.start + s.minutes);
      serial += s.minutes;
    }
    m.label(body, "一人双锅 · 预计 " + total + " 分钟 · 节约 " + (serial - total) + " 分钟", 15, GREEN);
    m.label(body, "点步骤跳转，不会标记完成。调整仅用于本次做菜，不改原谱。", 13, MUTED);
    for (int i = 0; i < dishes.size(); i++) if (dishes.get(i).isEmpty() && (filter < 0 || filter == i)) {
      int id = i;
      m.action(body, "＋ 为「" + names.get(i) + "」添加步骤", false,
          () -> m.editStep(dishes.get(id), names.get(id), 0, null, this::edited));
    }
    for (Step s : plan) {
      if (filter >= 0 && filter != owner.get(s)) continue;
      m.gap(body, 3);
      LinearLayout row = m.box(body, true);
      m.bg(row, s == current ? PALE : WHITE, 12);
      m.pad(row, 9, 2);
      LinearLayout text = m.box(row, false);
      m.grow(text);
      LinearLayout line = m.box(text, true);
      TextView dish = m.label(line, s.dish, 14, GREEN);
      m.grow(dish);
      dish.setSingleLine();
      dish.setEllipsize(TextUtils.TruncateAt.END);
      String status = done.contains(s) ? "✓" : timers.containsKey(s) ? "待确认" : s == current ? "当前" : kind(s);
      int number = dishes.get(owner.get(s)).indexOf(s) + 1;
      m.label(line, " 第" + number + "步 · " + status + " · " + s.start + "–" + (s.start + s.minutes) + "分", 13, GREEN).setSingleLine();
      TextView summary = m.label(text, s.text, 16, INK);
      summary.setSingleLine();
      summary.setEllipsize(TextUtils.TruncateAt.END);
      if (s == current) {
        ScrollView scroll = (ScrollView) body.getParent();
        row.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) ->
            scroll.post(() -> scroll.scrollTo(0, (t + b - scroll.getHeight()) / 2)));
      }
      row.setOnClickListener(v -> jump(s));
      menu(row, s);
    }
    if (current != null) m.action(page, "回到当前步骤", true, () -> jump(current));
  }

  private void menu(LinearLayout row, Step s) {
    TextView more = m.action(row, "···", false, () -> {
      List<Step> dish = dishes.get(owner.get(s));
      int index = dish.indexOf(s);
      List<String> options = new ArrayList<>(Arrays.asList("修改步骤", "添加步骤", "删除步骤"));
      if (done.contains(s)) options.add("撤销完成");
      new AlertDialog.Builder(m).setTitle(title(s)).setItems(options.toArray(new String[0]), (d, i) -> {
        if (i == 3) { done.remove(s); show(); return; }
        if (i != 1 && timers.containsKey(s)) { m.say("请先取消该步计时"); return; }
        if (i == 2) {
          new AlertDialog.Builder(m).setTitle("删除这一步？").setMessage(s.text)
              .setNegativeButton("取消", null).setPositiveButton("删除", (dialog, n) -> {
                dish.remove(s);
                edited();
              }).show();
          return;
        }
        int size = dish.size();
        m.editStep(dish, s.dish, index, i == 0 ? s : null, () -> {
          if (i == 0 && dish.size() == size) {
            if (done.remove(s)) done.add(dish.get(index));
            if (current == s) current = dish.get(index);
          }
          edited();
        });
      }).show();
    });
    more.setContentDescription("步骤菜单");
  }

  private void edited() {
    schedule();
    if (done.size() == plan.size()) { overview = true; filter = -1; }
    show();
  }

  private void summary(LinearLayout body) {
    LinearLayout card = m.card(body);
    m.bg(card, PALE, 18);
    m.label(card, "全部完成，开饭啦！", 25, GREEN);
    m.label(card, "实际用时 " + clock(Math.max(0, finished - started) / 1000) + "（分:秒）", 17, INK);
    for (String name : names) m.label(card, "✓  " + name, 19, INK);
    m.gap(body, 12);
    if (current != null) m.action(body, "撤销完成 · " + title(current), false, () -> {
      done.remove(current);
      finished = 0;
      jump(current);
    });
    m.action(body, "重新开始", true, () -> { reset(); show(); });
    m.action(body, "返回今日菜单", false, m::planDay);
  }
}
