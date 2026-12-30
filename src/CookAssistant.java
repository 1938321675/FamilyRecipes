package cn.family.cookbook;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.*;
import android.text.style.*;
import java.util.regex.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;
import cn.family.cookbook.CookPlan.Step;

final class CookAssistant {
  private final Main m;
  private final List<List<Step>> original, dishes = new ArrayList<>();
  private final List<String> names;
  private final List<Recipe> recipes;
  private final List<Recipe> owners;
  private final List<String> itemKeys;
  private final Set<Integer> recorded = new HashSet<>();
  private final Runnable exit;
  private final List<Integer> images;
  private final SharedPreferences prefs;
  private final String key;
  private final Map<Step, Integer> owner = new IdentityHashMap<>();
  private final Set<Step> done = new HashSet<>();
  private final Map<Step, Long> timers = new LinkedHashMap<>();
  private final Map<Step, Long> pausedTimers = new HashMap<>();
  private final Set<Step> expandedTips = new HashSet<>();
  private final Set<Step> expandedFoods = new HashSet<>();
  private List<Step> plan;
  private Step current;
  private long started, finished;
  private boolean overview;
  private int filter = -1;
  private RingTimerView activeRing;
  private TextView activeTimerState, activeTimerAction;
  private static volatile View activeTimerBar;
  static boolean isTimerVisible() { return activeTimerBar != null; }

  private static final class RingTimerView extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();
    private final float stroke;
    private float progress = 1f;

    RingTimerView(android.content.Context c, float strokePx, int trackColor, int arcColor) {
      super(c);
      stroke = strokePx;
      track.setStyle(Paint.Style.STROKE); track.setStrokeWidth(stroke); track.setColor(trackColor);
      arc.setStyle(Paint.Style.STROKE); arc.setStrokeWidth(stroke);
      arc.setStrokeCap(Paint.Cap.ROUND); arc.setColor(arcColor);
    }

    void setState(float p, int color) {
      float clamped = Math.max(0f, Math.min(1f, p));
      if (progress == clamped && arc.getColor() == color) return;
      progress = clamped;
      arc.setColor(color);
      invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
      float half = stroke / 2f + 1f;
      oval.set(half, half, getWidth() - half, getHeight() - half);
      canvas.drawOval(oval, track);
      if (progress > 0f) canvas.drawArc(oval, -90f, 360f * progress, false, arc);
    }
  }

  CookAssistant(Main m, List<List<Step>> dishes, List<String> names, List<Recipe> recipes,
      List<Integer> images, String planKey) {
    this(m, dishes, names, recipes, images, planKey, null, null, null);
  }

  CookAssistant(Main m, List<List<Step>> dishes, List<String> names, List<Recipe> recipes,
      List<Integer> images, String planKey, List<Recipe> owners, List<String> itemKeys, Runnable exit) {
    this.m = m;
    original = dishes;
    this.names = names;
    this.recipes = recipes;
    this.owners = owners;
    this.itemKeys = itemKeys;
    this.exit = exit;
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

  private Recipe ownerRecipe(int i) { return owners != null && i < owners.size() ? owners.get(i) : null; }
  private String itemKey(int i) { return itemKeys != null && i < itemKeys.size() ? itemKeys.get(i) : ""; }
  private Runnable exitAction() { return exit == null ? m::planDay : exit; }

  private void checkDone(int i) {
    Recipe r = recorded.contains(i) || dishes.get(i).isEmpty() || !done.containsAll(dishes.get(i)) ? null : ownerRecipe(i);
    if (r == null) return;
    recorded.add(i);
    try { r.recordCooked(itemKey(i)); m.markBookDirty(); }
    catch (Exception e) { recorded.remove(i); m.say("记录做菜次数失败"); }
  }

  private int alarmId(Step s) {
    Integer idx = owner.get(s);
    int h = (key + "#" + (idx == null ? 0 : idx) + ":" + s.text).hashCode() & 0x7fffffff;
    return h == 0 ? 1 : h;
  }

  private void scheduleAlarm(Step s, long atMs) {
    String summary = s.text.replace('\n', ' ').trim();
    if (summary.length() > 40) summary = summary.substring(0, 40) + "…";
    CookTimerReceiver.schedule(m, alarmId(s), atMs, "炖煮计时时间到", s.dish + " · " + summary);
  }

  private void cancelAlarm(Step s) { CookTimerReceiver.cancel(m, alarmId(s)); }

  private void reset() {
    for (Step s : timers.keySet()) cancelAlarm(s);
    dishes.clear();
    for (List<Step> dish : original) dishes.add(new ArrayList<>(dish));
    done.clear();
    recorded.clear();
    timers.clear();
    pausedTimers.clear();
    expandedTips.clear();
    expandedFoods.clear();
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
    recorded.clear();
    for (int i = 0; i < dishes.size(); i++)
      if (!dishes.get(i).isEmpty() && done.containsAll(dishes.get(i))) recorded.add(i);
    schedule();
  }

  private void schedule() {
    owner.clear();
    for (int i = 0; i < dishes.size(); i++) for (Step s : dishes.get(i)) owner.put(s, i);
    plan = CookPlan.schedule(dishes);
    done.retainAll(plan);
    timers.keySet().retainAll(plan);
    pausedTimers.keySet().retainAll(plan);
    expandedTips.retainAll(plan);
    expandedFoods.retainAll(plan);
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

  private void timerBar(LinearLayout page, TextView countdown) {
    if (timers.isEmpty()) return;
    Map<Step, TextView> labels = new LinkedHashMap<>();
    if (!overview && timers.containsKey(current)) labels.put(current, countdown);
    int count = timers.size() - labels.size();
    LinearLayout bar;
    if (count == 0) bar = page;
    else {
      LinearLayout line = m.box(page, true);
      if (m.theme.ringTimer) { line.setClipChildren(false); line.setClipToPadding(false); m.pad(line, 2, 2); }
      if (count > 1) m.label(line, count + " 项 ›  ", 14, m.theme.accent);
      bar = count == 1 ? line : strip(line);
      if (m.theme.ringTimer && bar != line) { bar.setClipChildren(false); bar.setClipToPadding(false); m.pad(bar, 2, 2); }
      for (Step s : timers.keySet()) {
        if (labels.containsKey(s)) continue;
        LinearLayout item = m.box(bar, true);
        item.setLayoutParams(new LinearLayout.LayoutParams(count == 1 ? -1 : -2, -2));
        if (m.theme.ringTimer) {
          item.setBackground(m.theme.shape(m.theme.accentSoft, m.dp(12), m.theme.border, m.dp(1)));
          item.setElevation(m.dp(2));
        } else {
          m.bg(item, m.theme.accentSoft, 12);
        }
        m.pad(item, 10, 6);
        item.setMinimumHeight(m.dp(42));
        TextView name = m.label(item, "♨  " + s.dish + " · " + (s.waitOnly ? kind(s) : heading(s)), 15, m.theme.ink);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        if (count == 1) m.grow(name);
        else name.setMaxWidth(m.dp(162));
        TextView t = m.label(item, "", 19, m.theme.accent);
        t.setFontFeatureSettings("tnum");
        labels.put(s, t);
        item.setOnClickListener(v -> jump(s));
        if (overview) m.action(item, "取消", false, () -> cancel(s));
        if (count > 1) bar.addView(new Space(m), m.dp(8), 1);
      }
      m.gap(page, 8);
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
            boolean large = label == countdown;
            label.setText(large ? clock(left) : "  " + (left > 0 ? clock(left) : "待确认") + " ›");
            label.setTextColor(left <= 10 ? m.theme.danger : large ? m.theme.warm : m.theme.accent);
            if (large && activeRing != null) {
              float p = s.seconds > 0 ? (float) left / s.seconds : 0f;
              activeRing.setState(p, left <= 10 ? m.theme.danger : m.theme.warm);
            }
          }
          // 负值保留截止时刻，标记已经提醒，但仍须手动确认完成。
          if (end > 0 && left <= 0) {
            timers.put(s, -end);
            cancelAlarm(s);
            alertTimer();
            m.say(title(s) + " 时间到，请检查火候和熟度");
            if (label == countdown) {
              if (activeTimerState != null) activeTimerState.setText("时间到");
              if (activeTimerAction != null) {
                activeTimerAction.setText("取消");
                activeTimerAction.setTextColor(m.theme.danger);
                activeTimerAction.setBackground(m.theme.ripple(m.theme.surfaceAlt, m.dp(20), m.theme.danger, m.dp(1)));
              }
            }
            save();
          }
          running |= timers.get(s) > 0;
        }
        if (running) bar.postDelayed(this, 250);
      }
    };
    bar.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
      public void onViewAttachedToWindow(View v) { activeTimerBar = v; v.post(tick); }
      public void onViewDetachedFromWindow(View v) {
        if (activeTimerBar == v) activeTimerBar = null;
        v.removeCallbacks(tick);
      }
    });
    if (bar.isAttachedToWindow()) { activeTimerBar = bar; bar.post(tick); }
  }

  private void alertTimer() {
    try {
      Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
      if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
      if (uri != null) {
        Ringtone ringtone = RingtoneManager.getRingtone(m, uri);
        if (ringtone != null) ringtone.play();
      }
    } catch (Exception ignored) {}
    try {
      Vibrator vib = (Vibrator) m.getSystemService(Context.VIBRATOR_SERVICE);
      if (vib != null && vib.hasVibrator())
        vib.vibrate(VibrationEffect.createWaveform(new long[] {0, 300, 150, 300, 150, 400}, -1));
    } catch (Exception ignored) {}
  }

  private void adjustTimer(Step s, int delta) {
    long now = System.currentTimeMillis();
    if (timers.containsKey(s)) {
      long end = timers.get(s);
      if (end <= 0) {
        if (delta <= 0) return;
        long nextEnd = now + delta * 1000L;
        timers.put(s, nextEnd);
        s.seconds = Math.max(s.seconds, delta);
        scheduleAlarm(s, nextEnd);
      } else {
        int left = (int) Math.max(1, (end - now + 999) / 1000);
        int next = delta < 0 ? Math.max(Math.min(left, 5), left + delta) : left + delta;
        if (next == left) return;
        long nextEnd = now + next * 1000L;
        timers.put(s, nextEnd);
        s.seconds = Math.max(next, s.seconds + (next - left));
        scheduleAlarm(s, nextEnd);
      }
      show();
      return;
    }
    if (pausedTimers.containsKey(s)) {
      int left = (int) Math.max(1, pausedTimers.get(s));
      int next = delta < 0 ? Math.max(Math.min(left, 5), left + delta) : left + delta;
      if (next == left) return;
      pausedTimers.put(s, (long) next);
      s.seconds = Math.max(next, s.seconds + (next - left));
      show();
      return;
    }
    int next = Math.max(0, s.seconds + delta);
    if (next == s.seconds) return;
    s.seconds = next;
    show();
  }

  private void toggleTimer(Step s) {
    if (timers.containsKey(s)) {
      long end = timers.get(s);
      if (end <= 0) { cancel(s); return; }
      long left = Math.max(1, (end - System.currentTimeMillis() + 999) / 1000);
      cancelAlarm(s);
      timers.remove(s);
      pausedTimers.put(s, left);
      show();
      return;
    }
    if (pausedTimers.containsKey(s)) {
      long left = pausedTimers.remove(s);
      long end = System.currentTimeMillis() + left * 1000L;
      timers.put(s, end);
      scheduleAlarm(s, end);
      CookTimerReceiver.requestPermissionOnce(m);
      show();
      return;
    }
    if (s.seconds <= 0) { addTimerDialog(s); return; }
    long end = System.currentTimeMillis() + s.seconds * 1000L;
    timers.put(s, end);
    scheduleAlarm(s, end);
    CookTimerReceiver.requestPermissionOnce(m);
    Step other = next(s);
    jump(s.waitOnly && other != null ? other : s);
  }

  private void startAddedTimer(Step s, int seconds) {
    s.seconds = seconds;
    s.minutes = (seconds + 59) / 60;
    s.estimated = false;
    long end = System.currentTimeMillis() + seconds * 1000L;
    pausedTimers.remove(s);
    timers.put(s, end);
    scheduleAlarm(s, end);
    CookTimerReceiver.requestPermissionOnce(m);
    show();
  }

  private void addTimerDialog(Step s) {
    int[] presets = {60, 180, 300, 600, 900};
    String[] labels = {"1 分钟", "3 分钟", "5 分钟", "10 分钟", "15 分钟", "自定义…"};
    m.theme.dialog(m).setTitle("添加计时").setItems(labels, (d, i) -> {
      if (i < presets.length) { startAddedTimer(s, presets[i]); return; }
      LinearLayout form = m.box(null, true);
      m.pad(form, 20, 12);
      EditText min = new EditText(m), sec = new EditText(m);
      min.setHint("分"); sec.setHint("秒");
      min.setInputType(InputType.TYPE_CLASS_NUMBER); sec.setInputType(InputType.TYPE_CLASS_NUMBER);
      min.setTextColor(m.theme.ink); sec.setTextColor(m.theme.ink);
      min.setHintTextColor(m.theme.muted); sec.setHintTextColor(m.theme.muted);
      form.addView(min, new LinearLayout.LayoutParams(0, -2, 1));
      m.pad(m.label(form, "分", 15, m.theme.muted), 6, 0);
      form.addView(sec, new LinearLayout.LayoutParams(0, -2, 1));
      m.pad(m.label(form, "秒", 15, m.theme.muted), 6, 0);
      m.theme.dialog(m).setTitle("自定义计时").setView(form)
          .setNegativeButton("取消", null)
          .setPositiveButton("开始计时", (dialog, which) -> {
            int mv = 0, sv = 0;
            try {
              if (min.length() > 0) mv = Integer.parseInt(min.getText().toString().trim());
              if (sec.length() > 0) sv = Integer.parseInt(sec.getText().toString().trim());
            } catch (NumberFormatException ignored) {}
            int total = mv * 60 + sv;
            if (total <= 0) { m.say("请输入大于 0 的时长"); return; }
            startAddedTimer(s, total);
          }).show();
    }).show();
  }

  private void cancel(Step s) {
    m.theme.dialog(m).setTitle("取消计时？").setMessage(title(s))
        .setNegativeButton("继续计时", null).setPositiveButton("取消计时", (d, i) -> {
          cancelAlarm(s);
          timers.remove(s);
          pausedTimers.remove(s);
          show();
        }).show();
  }

  void show() {
    save();
    activeRing = null;
    activeTimerState = null;
    activeTimerAction = null;
    Runnable backAction = exitAction();
    LinearLayout head = m.kitchen(3, "做菜助手", backAction);
    LinearLayout page = m.page;
    page.setKeepScreenOn(true);
    boolean guiding = finished == 0 && current != null && !overview;
    TextView back = m.icon(head, "←", exit == null ? "返回今日菜单" : "返回菜谱");
    back.setTextColor(m.theme.ink);
    back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    back.setOnClickListener(v -> backAction.run());
    TextView topTitle = m.label(head, guiding ? current.dish : "做菜助手", guiding ? 19 : 21, m.theme.ink);
    topTitle.setTypeface(guiding ? m.theme.titleTypeface() : Typeface.DEFAULT_BOLD);
    topTitle.setSingleLine();
    topTitle.setEllipsize(TextUtils.TruncateAt.END);
    m.grow(topTitle);
    if (guiding) {
      int ci = owner.get(current);
      Recipe cr = recipes.get(ci);
      int cimg = images.get(ci);
      if (cr != null && cimg >= 0 && cimg < cr.images.size()) {
        TextView viewImg = m.label(head, "看图", 13, m.theme.ink);
        viewImg.setTypeface(Typeface.DEFAULT_BOLD);
        viewImg.setSingleLine();
        viewImg.setGravity(Gravity.CENTER);
        viewImg.setMinHeight(m.dp(36));
        m.pad(viewImg, 10, 4);
        viewImg.setBackground(m.theme.ripple(m.theme.surfaceAlt, m.dp(18), m.theme.border, m.dp(1)));
        viewImg.setContentDescription("全屏查看原图 · " + title(current));
        viewImg.setOnClickListener(v -> m.view(cr, cimg, this::show));
        head.addView(new Space(m), m.dp(6), 1);
      }
    }
    if (finished == 0 && current != null) {
      TextView toggle = m.label(head, overview ? "跟着做" : "全部步骤", 14, m.theme.accent);
      toggle.setTypeface(Typeface.DEFAULT_BOLD);
      toggle.setSingleLine();
      toggle.setMinHeight(m.dp(40));
      m.pad(toggle, 8, 4);
      toggle.setGravity(Gravity.CENTER);
      toggle.setOnClickListener(v -> {
        if (filter != owner.get(current)) filter = -1;
        overview = !overview;
        show();
      });
    }
    LinearLayout progress = m.box(page, true);
    LinearLayout track = m.box(progress, true);
    track.setLayoutParams(new LinearLayout.LayoutParams(0, m.dp(6), 1));
    m.bg(track, m.theme.progressTrack, 3);
    track.setWeightSum(Math.max(1, plan.size()));
    View fill = new View(m);
    m.bg(fill, m.theme.accent, 3);
    track.addView(fill, new LinearLayout.LayoutParams(0, -1, done.size()));
    String progText = (guiding ? "已完成 " : "   ") + done.size() + " / " + plan.size() + (guiding ? "" : " 步");
    m.label(progress, guiding ? "   " + progText : progText, 13, m.theme.muted);
    m.gap(page, 8);
    TextView countdown = new TextView(m);
    if (finished == 0) {
      timerBar(page, countdown);
      if (overview) filters(page);
    }
    ScrollView scroll = overview || finished != 0 ? new ScrollView(m) : guideScroll();
    page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout body = m.box(null, false);
    scroll.addView(body);
    if (finished != 0) summary(body);
    else if (overview) timeline(body, page);
    else guide(body, page, current, countdown);
    m.gap(page, 8);
  }

  // 只在正文横划浏览，不触发完成；纵向滚动、双指操作和计时条不参与切步。
  private ScrollView guideScroll() {
    return new ScrollView(m) {
      float x, y;
      boolean vertical;
      public boolean dispatchTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
          x = e.getX(); y = e.getY(); vertical = false;
        }
        float dx = e.getX() - x, dy = Math.abs(e.getY() - y);
        if (e.getPointerCount() > 1 || (dy > m.dp(10) && dy >= Math.abs(dx))) vertical = true;
        if (action == MotionEvent.ACTION_UP && !vertical && Math.abs(dx) > Math.max(m.dp(60), dy * 2)) {
          e.setAction(MotionEvent.ACTION_CANCEL);
          super.dispatchTouchEvent(e);
          e.setAction(action);
          int pos = plan.indexOf(current) + (dx < 0 ? 1 : -1);
          if (pos >= 0 && pos < plan.size()) jump(plan.get(pos));
          return true;
        }
        return super.dispatchTouchEvent(e);
      }
    };
  }

  private static final Pattern ACTION = Pattern.compile("快炒|翻炒|煸炒|爆炒|慢炖|焯水|煮沸|烧开|热锅|下锅|收汁|调味|出锅|装盘|腌制|静置|浸泡|搅拌|拌匀|切[片丝块段丁]|洗净|备料|打散|去皮|沥干|盛出");
  private static final Pattern SEASONING = Pattern.compile("生抽|老抽|酱油|蚝油|料酒|香醋|陈醋|白醋|食?盐|白糖|冰糖|白砂糖|鸡精|味精|胡椒粉|花椒粉|辣椒粉|豆瓣酱|香油");

  // 拆分 CookPlan.parse 写入首步的全菜用料首行（若存在），供标题提取与正文渲染复用。
  private String[] extractIngredients(Step s) {
    String raw = s.text == null ? "" : s.text;
    int nl = raw.indexOf('\n');
    if (nl > 0) {
      String firstLine = raw.substring(0, nl).trim();
      String rest = raw.substring(nl + 1).trim();
      if (firstLine.endsWith("（调味料酌量）") && !rest.isEmpty())
        return new String[] {firstLine.substring(0, firstLine.length() - "（调味料酌量）".length()).trim(), rest};
    }
    return new String[] {"", raw};
  }

  private String heading(Step s) {
    String src = extractIngredients(s)[1];
    String first = src.trim().split("[，,。；;：:\\n]", 2)[0];
    if (!first.isEmpty() && first.length() <= 7 && !Main.HIGHLIGHT.matcher(first).find()) return first;
    Matcher action = ACTION.matcher(src);
    return !src.matches("(?s).*(不要|不用|无需|避免|切勿|不能).*") && action.find() ? action.group() : kind(s);
  }

  // 排除首行用料头后，去掉正文开头与主标题完全重复的短词（保留全部信息）。
  private String[] splitStepText(Step s, String headText) {
    String[] base = extractIngredients(s);
    String bodyText = base[1];
    if (!headText.isEmpty() && bodyText.startsWith(headText) && bodyText.length() > headText.length()) {
      char sep = bodyText.charAt(headText.length());
      if ("，,。；;：:".indexOf(sep) >= 0) {
        String tail = bodyText.substring(headText.length() + 1).trim();
        if (!tail.isEmpty()) bodyText = tail;
      }
    }
    return new String[] {base[0], bodyText};
  }

  private void guide(LinearLayout body, LinearLayout page, Step s, TextView countdown) {
    int i = owner.get(s), at = plan.indexOf(s);
    List<Step> steps = dishes.get(i);
    // 顶部菜名、全屏看图入口与总进度已在顶栏统一呈现，此处仅标当前步次与类型，避免重复。
    LinearLayout meta = m.box(body, true);
    String stepMeta = "第 " + (steps.indexOf(s) + 1) + " / " + steps.size() + " 步  ·  " + kind(s);
    TextView metaLabel = m.label(meta, stepMeta, 13, s.waitOnly ? m.theme.warmInk : m.theme.accent);
    metaLabel.setTypeface(Typeface.DEFAULT_BOLD);
    m.grow(metaLabel);
    m.gap(body, 2);
    String headText = heading(s);
    LinearLayout head = m.box(body, true);
    TextView stepTitle = m.label(head, headText, 28, m.theme.ink);
    stepTitle.setTypeface(m.theme.titleTypeface());
    stepTitle.setLineSpacing(m.dp(3), 1f);
    m.grow(stepTitle);
    menu(head, s);
    String[] parts = splitStepText(s, headText);
    String ingredients = parts[0], bodyText = parts[1];
    m.gap(body, 10);
    SpannableString text = m.highlight(bodyText);
    Matcher seasoning = SEASONING.matcher(bodyText);
    while (seasoning.find()) text.setSpan(new ForegroundColorSpan(m.theme.warm), seasoning.start(), seasoning.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    for (ForegroundColorSpan span : text.getSpans(0, text.length(), ForegroundColorSpan.class))
      text.setSpan(new StyleSpan(Typeface.BOLD), text.getSpanStart(span), text.getSpanEnd(span), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    TextView prose = m.label(body, "", 21, m.theme.ink);
    prose.setText(text);
    prose.setLineSpacing(m.dp(8), 1.12f);
    // CookPlan.parse 写入首步的是整道菜全部食材，默认折叠置于正文下方以免误导首步全放或挤走正文。
    if (!ingredients.isEmpty()) {
      m.gap(body, 12);
      boolean foodOpen = expandedFoods.contains(s);
      LinearLayout foodCard = m.box(body, false);
      foodCard.setBackground(m.theme.shape(m.theme.surfaceAlt, m.dp(12), m.theme.border, m.dp(1)));
      m.pad(foodCard, 12, 6);
      LinearLayout foodBar = m.box(foodCard, true);
      foodBar.setMinimumHeight(m.dp(36));
      TextView foodHead = m.label(foodBar, "全菜用料（调味料酌量）", 13, m.theme.warmInk);
      foodHead.setTypeface(Typeface.DEFAULT_BOLD);
      m.grow(foodHead);
      TextView foodToggle = m.label(foodBar, foodOpen ? "收起 ▾" : "展开 ▸", 13, m.theme.warmInk);
      TextView foodBody = m.label(foodCard, ingredients.replaceAll("\\s{2,}", " · "), 14, m.theme.body);
      foodBody.setLineSpacing(m.dp(3), 1f);
      foodBody.setVisibility(foodOpen ? View.VISIBLE : View.GONE);
      foodBar.setOnClickListener(v -> {
        boolean open = !expandedFoods.contains(s);
        if (open) expandedFoods.add(s);
        else expandedFoods.remove(s);
        foodBody.setVisibility(open ? View.VISIBLE : View.GONE);
        foodToggle.setText(open ? "收起 ▾" : "展开 ▸");
      });
    }
    // 当前 Step/Recipe.steps 无步骤专图字段，images 为整菜成品图，仅通过顶栏“看图”按需全屏查看。
    List<String[]> stepTips = Import.matchTips(m.book, s.text, 3);
    if (!stepTips.isEmpty()) {
      m.gap(body, 12);
      boolean tipOpen = expandedTips.contains(s);
      LinearLayout tipCard = m.box(body, false);
      tipCard.setBackground(m.theme.shape(m.theme.warmSoft, m.dp(12), m.theme.border, m.dp(1)));
      m.pad(tipCard, 12, 6);
      LinearLayout tipBar = m.box(tipCard, true);
      tipBar.setMinimumHeight(m.dp(36));
      TextView tipHead = m.label(tipBar, "相关技巧 · " + stepTips.size() + " 条", 13, m.theme.warmInk);
      tipHead.setTypeface(Typeface.DEFAULT_BOLD);
      m.grow(tipHead);
      TextView tipToggle = m.label(tipBar, tipOpen ? "收起 ▾" : "展开 ▸", 13, m.theme.warmInk);
      LinearLayout tipList = m.box(tipCard, false);
      tipList.setVisibility(tipOpen ? View.VISIBLE : View.GONE);
      for (int ti = 0; ti < stepTips.size(); ti++) {
        String[] match = stepTips.get(ti);
        LinearLayout row = m.box(tipList, true);
        m.pad(row, 0, 4);
        String subj = match[2] == null ? "" : match[2].trim();
        String det = match[3] == null ? "" : match[3].trim();
        String line = subj.isEmpty() ? det : subj + " · " + det;
        TextView tv = m.label(row, line, 13, m.theme.body);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        m.grow(tv);
        if (!subj.isEmpty()) {
          SpannableString sp = new SpannableString(line);
          sp.setSpan(new ForegroundColorSpan(m.theme.warmInk), 0, subj.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
          sp.setSpan(new StyleSpan(Typeface.BOLD), 0, subj.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
          tv.setText(sp);
        }
        m.label(row, "  ›", 14, m.theme.muted);
        row.setOnClickListener(v -> m.showTipPopup(match, this::show));
      }
      // 原地展开/收起，不重绘整页，保留计时与滚动位置。
      tipBar.setOnClickListener(v -> {
        boolean open = !expandedTips.contains(s);
        if (open) expandedTips.add(s);
        else expandedTips.remove(s);
        tipList.setVisibility(open ? View.VISIBLE : View.GONE);
        tipToggle.setText(open ? "收起 ▾" : "展开 ▸");
      });
    }
    m.gap(body, 14);
    boolean timed = timers.containsKey(s), paused = !timed && pausedTimers.containsKey(s), completed = done.contains(s);
    if (completed) {
      String doneText = s.seconds > 0 ? "✓ 已完成 · " + duration(s) : "✓ 已完成";
      TextView doneLabel = m.label(body, doneText, 16, m.theme.accent);
      doneLabel.setTypeface(Typeface.DEFAULT_BOLD);
    } else if (!timed && !paused && s.seconds <= 0) {
      LinearLayout addRow = m.box(body, true);
      TextView addBtn = m.action(addRow, "＋  添加计时", false, () -> addTimerDialog(s));
      addBtn.setTextSize(15);
      addBtn.setTypeface(Typeface.DEFAULT_BOLD);
      addBtn.setTextColor(m.theme.warmInk);
      addBtn.setMinHeight(m.dp(44));
      m.pad(addBtn, 18, 8);
      addBtn.setBackground(m.theme.ripple(m.theme.warmSoft, m.dp(22), m.theme.border, m.dp(1)));
    } else {
      long endVal = timed ? timers.get(s) : 0L;
      boolean running = timed && endVal > 0, overdue = timed && endVal <= 0;
      long shownSec = running ? Math.max(0, (endVal - System.currentTimeMillis() + 999) / 1000)
          : overdue ? 0 : paused ? pausedTimers.get(s) : s.seconds;
      LinearLayout timerCard = m.box(body, true);
      timerCard.setBackground(m.theme.shape(timed || paused ? m.theme.warmSoft : m.theme.surface,
          m.dp(14), m.theme.border, m.dp(1)));
      timerCard.setElevation(m.dp(1));
      m.pad(timerCard, 10, 8);
      if (m.theme.ringTimer) {
        RingTimerView ring = new RingTimerView(m, m.dp(4), m.theme.warmSoft,
            overdue || (running && shownSec <= 10) ? m.theme.danger : m.theme.warm);
        activeRing = ring;
        float ratio = overdue ? 0f : s.seconds > 0 ? (float) shownSec / s.seconds : 1f;
        ring.setState(ratio, overdue || (running && shownSec <= 10) ? m.theme.danger : m.theme.warm);
        timerCard.addView(ring, new LinearLayout.LayoutParams(m.dp(34), m.dp(34)));
        timerCard.addView(new Space(m), m.dp(8), 1);
      }
      LinearLayout timeCol = m.box(timerCard, false);
      m.grow(timeCol);
      countdown.setFontFeatureSettings("tnum");
      countdown.setIncludeFontPadding(false);
      countdown.setTypeface(Typeface.DEFAULT_BOLD);
      countdown.setTextSize(24);
      countdown.setSingleLine();
      countdown.setAutoSizeTextTypeUniformWithConfiguration(16, 24, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
      countdown.setText(clock(shownSec));
      countdown.setTextColor(overdue || (running && shownSec <= 10) ? m.theme.danger : m.theme.warm);
      timeCol.addView(countdown, -1, -2);
      String stText = overdue ? "时间到" : running ? "计时中" : paused ? "已暂停" : (s.estimated ? "预估 · 待开始" : "待开始");
      TextView stateLabel = m.label(timeCol, stText, 11, overdue ? m.theme.danger : m.theme.muted);
      activeTimerState = stateLabel;
      TextView minus30 = m.action(timerCard, "-30s", false, () -> adjustTimer(s, -30));
      minus30.setContentDescription("减少 30 秒");
      minus30.setTextColor(m.theme.warmInk);
      minus30.setTextSize(13); minus30.setTypeface(Typeface.DEFAULT_BOLD);
      minus30.setMinWidth(m.dp(48)); minus30.setMinHeight(m.dp(40)); m.pad(minus30, 8, 4);
      minus30.setBackground(m.theme.ripple(m.theme.surfaceAlt, m.dp(18), m.theme.border, m.dp(1)));
      boolean canMinus = !overdue && (running || (paused && shownSec > 5) || (!timed && !paused && s.seconds > 30));
      minus30.setEnabled(canMinus);
      if (!canMinus) minus30.setAlpha(.4f);
      timerCard.addView(new Space(m), m.dp(6), 1);
      TextView plus30 = m.action(timerCard, "+30s", false, () -> adjustTimer(s, 30));
      plus30.setContentDescription("增加 30 秒");
      plus30.setTextColor(m.theme.warmInk);
      plus30.setTextSize(13); plus30.setTypeface(Typeface.DEFAULT_BOLD);
      plus30.setMinWidth(m.dp(48)); plus30.setMinHeight(m.dp(40)); m.pad(plus30, 8, 4);
      plus30.setBackground(m.theme.ripple(m.theme.surfaceAlt, m.dp(18), m.theme.border, m.dp(1)));
      timerCard.addView(new Space(m), m.dp(8), 1);
      String btnText = overdue ? "取消" : running ? "暂停" : paused ? "继续" : "开始";
      TextView mainBtn = m.action(timerCard, btnText, false, () -> toggleTimer(s));
      mainBtn.setTextSize(14); mainBtn.setTypeface(Typeface.DEFAULT_BOLD);
      mainBtn.setMinWidth(m.dp(60)); mainBtn.setMinHeight(m.dp(40)); m.pad(mainBtn, 12, 4);
      if (overdue) {
        mainBtn.setTextColor(m.theme.danger);
        mainBtn.setBackground(m.theme.ripple(m.theme.surfaceAlt, m.dp(20), m.theme.danger, m.dp(1)));
      } else if (running) {
        mainBtn.setTextColor(m.theme.warmInk);
        mainBtn.setBackground(m.theme.ripple(m.theme.surface, m.dp(20), m.theme.warm, m.dp(1)));
      } else {
        mainBtn.setTextColor(m.theme.onAccent);
        mainBtn.setBackground(m.theme.ripple(m.theme.warm, m.dp(20), 0, 0));
      }
      activeTimerAction = mainBtn;
      if (s.waitOnly || s.estimated || timed || paused) {
        LinearLayout hintRow = m.box(body, true);
        m.pad(hintRow, 2, 2);
        String hint = s.waitOnly ? "可穿插做其他菜，留意火候和水量" : "时间仅供参考，请核对火候和熟度";
        TextView hintTv = m.label(hintRow, hint, 12, m.theme.muted);
        m.grow(hintTv);
        if (timed || paused) {
          TextView cancelTv = m.label(hintRow, "取消计时", 12, m.theme.accent);
          cancelTv.setMinHeight(m.dp(32));
          cancelTv.setGravity(Gravity.CENTER_VERTICAL);
          m.pad(cancelTv, 6, 2);
          cancelTv.setOnClickListener(v -> cancel(s));
        }
      }
    }
    m.gap(body, 12);
    Step following = next(s);
    if (following != null) {
      String name = owner.get(following).equals(i) ? "" : following.dish + "  ";
      TextView preview = m.label(body, "下一步 · " + name + following.text.replace('\n', ' '), 13, m.theme.muted);
      preview.setSingleLine();
      preview.setEllipsize(TextUtils.TruncateAt.END);
      preview.setOnClickListener(v -> jump(following));
    }
    m.gap(page, 8);
    LinearLayout nav = m.box(page, true);
    TextView prev = m.action(nav, "‹  上一步", false, () -> jump(plan.get(at - 1)));
    prev.setMinWidth(m.dp(100));
    prev.setTextSize(16);
    prev.setEnabled(at > 0);
    if (at == 0) prev.setAlpha(.45f);
    nav.addView(new Space(m), m.dp(8), 1);
    String button = completed ? "下一步" : s.waitOnly ? "确认等待完成" : "完成，下一步";
    TextView forward = m.action(nav, button + "  →", true, () -> {
      if (completed) advance(s);
      else if (timers.getOrDefault(s, 0L) > System.currentTimeMillis())
        m.theme.dialog(m).setTitle("计时未结束，确认提前完成？")
            .setNegativeButton("继续计时", null).setPositiveButton("确认完成", (d, n) -> complete(s)).show();
      else complete(s);
    });
    m.grow(forward);
    forward.setTextSize(18);
    forward.setTypeface(Typeface.DEFAULT_BOLD);
  }

  private void complete(Step s) {
    cancelAlarm(s);
    timers.remove(s);
    pausedTimers.remove(s);
    done.add(s);
    int idx = owner.get(s);
    if (done.containsAll(dishes.get(idx))) { checkDone(idx); m.say("「" + s.dish + "」完成啦！"); }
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

  private String stepSpan(Step s) {
    if (s.seconds < 60) return (s.estimated ? "约" : "") + s.seconds + "秒";
    int from = (s.startSeconds + 30) / 60, to = (s.startSeconds + s.seconds + 30) / 60;
    return from + "–" + Math.max(from + 1, to) + "分";
  }

  private void timeline(LinearLayout body, LinearLayout page) {
    int total = CookPlan.totalMinutes(plan), saved = CookPlan.savedMinutes(plan);
    m.label(body, "一人双锅 · 预计 " + total + " 分钟 · 节约 " + saved + " 分钟", 15, m.theme.accent);
    m.label(body, "点步骤跳转，不会标记完成。调整仅用于本次做菜，不改原谱。", 13, m.theme.muted);
    for (int i = 0; i < dishes.size(); i++) if (dishes.get(i).isEmpty() && (filter < 0 || filter == i)) {
      int id = i;
      m.action(body, "＋ 为「" + names.get(i) + "」添加步骤", false,
          () -> m.editStep(dishes.get(id), names.get(id), 0, null, this::edited));
    }
    for (Step s : plan) {
      if (filter >= 0 && filter != owner.get(s)) continue;
      m.gap(body, 3);
      LinearLayout row = m.box(body, true);
      if (s == current) m.bg(row, m.theme.accentSoft, 12);
      else row.setBackground(m.theme.shape(m.theme.surface, m.dp(12),
          m.theme.framedCard ? m.theme.border : 0, m.theme.framedCard ? m.dp(1) : 0));
      m.pad(row, 9, 2);
      LinearLayout text = m.box(row, false);
      m.grow(text);
      LinearLayout line = m.box(text, true);
      TextView dish = m.label(line, s.dish, 14, m.theme.accent);
      m.grow(dish);
      dish.setSingleLine();
      dish.setEllipsize(TextUtils.TruncateAt.END);
      String status = done.contains(s) ? "✓" : timers.containsKey(s) ? "待确认" : pausedTimers.containsKey(s) ? "已暂停" : s == current ? "当前" : kind(s);
      int number = dishes.get(owner.get(s)).indexOf(s) + 1;
      m.label(line, " 第" + number + "步 · " + status + " · " + stepSpan(s), 13, m.theme.accent).setSingleLine();
      TextView summary = m.label(text, s.text, 16, m.theme.ink);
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
      m.theme.dialog(m).setTitle(title(s)).setItems(options.toArray(new String[0]), (d, i) -> {
        if (i == 3) { done.remove(s); show(); return; }
        if (i != 1 && (timers.containsKey(s) || pausedTimers.containsKey(s))) { m.say("请先取消该步计时"); return; }
        if (i == 2) {
          m.theme.dialog(m).setTitle("删除这一步？").setMessage(s.text)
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
            if (expandedTips.remove(s)) expandedTips.add(dish.get(index));
            if (expandedFoods.remove(s)) expandedFoods.add(dish.get(index));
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
    m.bg(card, m.theme.accentSoft, 18);
    TextView cheer = m.label(card, "✦  全部完成，开饭啦！", 24, m.theme.accent);
    cheer.setGravity(Gravity.CENTER);
    cheer.setScaleX(.86f);
    cheer.setScaleY(.86f);
    cheer.animate().scaleX(1).scaleY(1).setDuration(420)
        .setInterpolator(new android.view.animation.OvershootInterpolator()).start();
    m.label(card, "实际用时 " + clock(Math.max(0, finished - started) / 1000) + "（分:秒）", 17, m.theme.ink);
    for (int i = 0; i < names.size(); i++) {
      LinearLayout row = m.box(card, true);
      m.pad(row, 0, 3);
      TextView dishLabel = m.label(row, "✓  " + names.get(i), 18, m.theme.ink);
      m.grow(dishLabel);
      dishLabel.setSingleLine();
      dishLabel.setEllipsize(TextUtils.TruncateAt.END);
      Recipe r = ownerRecipe(i);
      if (r != null) {
        String k = itemKey(i), dishName = names.get(i);
        TextView btn = m.action(row, r.note(k).isEmpty() ? "记复盘" : "编辑复盘", false, () -> m.noteDialog(r, k, dishName, this::show));
        btn.setTextSize(13); btn.setMinHeight(m.dp(34)); m.pad(btn, 12, 4);
      }
    }
    m.gap(body, 12);
    if (current != null) m.action(body, "撤销完成 · " + title(current), false, () -> {
      done.remove(current);
      finished = 0;
      jump(current);
    });
    m.action(body, "重新开始", true, () -> { reset(); show(); });
    m.action(body, exit == null ? "返回今日菜单" : "返回菜谱", false, exitAction());
  }
}
