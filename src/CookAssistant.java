package cn.family.cookbook;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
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
  private String mealLabel = "", mealNote = "", exitLabel = "";
  private List<int[]> dishServings;
  private Runnable onMealComplete, onSaveSet;
  private boolean completionNotified;
  static final String PREFS = "cook_assistant", KEY_ACTIVE = "_active_timers",
      KEY_VOICE = "_voice_on", KEY_VOL_NAV = "_vol_nav";
  private boolean voiceOn, ttsReady, ttsFailed;
  private TextToSpeech tts;
  private String pendingSpeech;
  private Step lastSpoken;
  private static final Map<String, String> LAST_SPOKEN = new HashMap<>();
  private final Map<Step, Integer> owner = new IdentityHashMap<>();
  private final Set<Step> done = new HashSet<>();
  private final Map<Step, Long> timers = new LinkedHashMap<>();
  private final Map<Step, Long> pausedTimers = new HashMap<>(); // 剩余毫秒
  private final Map<Step, Integer> timerTotals = new HashMap<>(); // 本轮计时总秒数，不改 s.seconds
  private final Set<Step> expandedTips = new HashSet<>();
  private final Set<Step> expandedFoods = new HashSet<>();
  private List<Step> plan;
  private Step current;
  private long started, finished;
  private boolean overview;
  private int filter = -1;
  private RingTimerView activeRing;
  private TextView activeTimerState, activeTimerAction, activeTimerCancel;
  private static volatile View activeTimerBar;
  private static boolean exactHintDismissed, notifyHintVisible, exactHintVisible;
  private static Runnable activePermRefresh;
  static boolean isTimerVisible() { return activeTimerBar != null; }
  static void onActivityResume() { if (activePermRefresh != null) activePermRefresh.run(); }
  static void onNotifyPermissionDenied() { notifyHintVisible = true; if (activePermRefresh != null) activePermRefresh.run(); }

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
    prefs = m.getSharedPreferences(PREFS, 0);
    voiceOn = !m.simple && prefs.getBoolean(KEY_VOICE, false);
    String saved = prefs.getString(key, null);
    if (saved != null) try {
      restore(new JSONArray(saved));
      if (staleSingleProgress() || staleMergedSingle()) {
        prefs.edit().remove(key).apply();
        reset();
      } else {
        String tok = stepToken(current);
        if (tok != null && tok.equals(LAST_SPOKEN.get(key))) lastSpoken = current;
      }
      return;
    } catch (JSONException e) { m.say("无法读取上次进度，已重新排程"); }
    reset();
  }

  // 单菜模式没有取消选菜入口：上次已完成，或跨天遗留且无计时器时，再次进入应重新开始。
  private boolean staleSingleProgress() {
    if (!key.startsWith("single:")) return false;
    if (finished != 0) return true;
    return timers.isEmpty() && pausedTimers.isEmpty()
        && started > 0 && !sameLocalDay(started, System.currentTimeMillis());
  }

  private static boolean sameLocalDay(long a, long b) {
    Calendar ca = Calendar.getInstance(), cb = Calendar.getInstance();
    ca.setTimeInMillis(a); cb.setTimeInMillis(b);
    return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR)
        && ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR);
  }

  // 仅在单菜未开始且无计时、旧存档单步确认为旧自动合并文本时，按新多步重排。
  private boolean staleMergedSingle() {
    if (finished != 0 || !done.isEmpty() || !timers.isEmpty() || !pausedTimers.isEmpty()
        || !timerTotals.isEmpty() || !recorded.isEmpty()) return false;
    if (dishes.size() != 1 || original.size() != 1) return false;
    List<Step> oldList = dishes.get(0), fresh = original.get(0);
    if (oldList.size() != 1 || fresh.size() < 2 || oldList.get(0).waitOnly) return false;
    String oldNorm = normalizeStep(extractIngredients(oldList.get(0))[1]);
    if (oldNorm.isEmpty()) return false;
    int hits = 0, matchedLen = 0;
    for (Step step : fresh) {
      String part = normalizeStep(extractIngredients(step)[1]);
      if (part.length() >= 4 && oldNorm.contains(part)) {
        hits++;
        matchedLen += part.length();
      }
    }
    return hits >= 2 && matchedLen * 2 >= oldNorm.length();
  }

  private static String normalizeStep(String s) {
    return s == null ? "" : s.replaceAll("[\\s，,。；;！!：:、]+", "");
  }

  private Recipe ownerRecipe(int i) { return owners != null && i < owners.size() ? owners.get(i) : null; }
  private String itemKey(int i) { return itemKeys != null && i < itemKeys.size() ? itemKeys.get(i) : ""; }
  private Runnable exitAction() { return exit == null ? (m.simple ? m::home : m::planDay) : exit; }

  private void checkDone(int i) {
    Recipe r = recorded.contains(i) || dishes.get(i).isEmpty() || !done.containsAll(dishes.get(i)) ? null : ownerRecipe(i);
    if (r == null) return;
    recorded.add(i);
    try { r.recordCooked(itemKey(i)); m.onRecipeChanged(r); }
    catch (Exception e) { recorded.remove(i); m.say("记录做菜次数失败"); }
  }

  private String stepToken(Step s) {
    return s == null ? null : started + "|" + plan.indexOf(s) + "|" + s.text;
  }

  private void onTtsFailed(String reason) {
    ttsFailed = true;
    String fallback = pendingSpeech;
    releaseSystemTts();
    if (!voiceOn) return;
    if (LocalTts.isInstalled(m)) {
      if (fallback != null && !fallback.isEmpty()) speakLocal(fallback);
      return;
    }
    voiceOn = false;
    lastSpoken = null;
    LAST_SPOKEN.remove(key);
    prefs.edit().putBoolean(KEY_VOICE, false).apply();
    if (m.activeCook == this) {
      show();
      LocalTts.showNeedPackDialog(m, () -> {
        if (m.isFinishing() || m.isDestroyed()) return;
        voiceOn = true;
        lastSpoken = null;
        LAST_SPOKEN.remove(key);
        prefs.edit().putBoolean(KEY_VOICE, true).apply();
        if (m.activeCook == this) show();
      });
    } else {
      m.say(reason);
    }
  }

  private void speakLocal(String text) {
    if (tts != null && ttsReady) try { tts.stop(); } catch (Exception ignored) {}
    pendingSpeech = null;
    LocalTts.speak(m, text, err -> {
      if (m.isFinishing() || m.isDestroyed()) return;
      if (voiceOn) {
        voiceOn = false;
        lastSpoken = null;
        LAST_SPOKEN.remove(key);
        prefs.edit().putBoolean(KEY_VOICE, false).apply();
        m.say(err);
        if (m.activeCook == this) show();
      }
    });
  }

  private void deliverSpeech() {
    if (!ttsReady || !voiceOn || pendingSpeech == null) return;
    String s = pendingSpeech;
    pendingSpeech = null;
    try {
      if (tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "cook") == TextToSpeech.ERROR)
        onTtsFailed("语音播报失败，请检查系统文字转语音设置");
    } catch (Exception ignored) {
      onTtsFailed("语音播报失败，请检查系统文字转语音设置");
    }
  }

  private void speak(String text) {
    if (text == null || text.trim().isEmpty()) return;
    String clean = text.trim();
    if (LocalTts.mode(m) == LocalTts.MODE_LOCAL && LocalTts.isInstalled(m)) {
      speakLocal(clean);
      return;
    }
    if (ttsFailed) {
      if (LocalTts.isInstalled(m)) speakLocal(clean);
      return;
    }
    pendingSpeech = clean;
    if (tts == null) {
      try {
        final TextToSpeech[] created = new TextToSpeech[1];
        created[0] = new TextToSpeech(m.getApplicationContext(), st -> new Handler(Looper.getMainLooper()).post(() -> {
          if (tts == null || tts != created[0]) return;
          if (st != TextToSpeech.SUCCESS) {
            onTtsFailed("未找到系统语音引擎，请在系统设置中启用文字转语音");
            return;
          }
          int r = tts.setLanguage(Locale.SIMPLIFIED_CHINESE);
          if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED)
            r = tts.setLanguage(Locale.CHINESE);
          if ((r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED)
              && "zh".equalsIgnoreCase(Locale.getDefault().getLanguage()))
            r = tts.setLanguage(Locale.getDefault());
          if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            onTtsFailed("设备暂不支持中文语音，请在系统设置中下载中文语音包");
            return;
          }
          ttsReady = true;
          deliverSpeech();
        }));
        tts = created[0];
      } catch (Exception ignored) {
        onTtsFailed("未找到系统语音引擎，请在系统设置中启用文字转语音");
      }
      return;
    }
    deliverSpeech();
  }

  private void stopSpeech() {
    pendingSpeech = null;
    if (tts != null && ttsReady) try { tts.stop(); } catch (Exception ignored) {}
    LocalTts.stop();
  }

  private void releaseSystemTts() {
    pendingSpeech = null;
    if (tts != null) { try { tts.shutdown(); } catch (Exception ignored) {} tts = null; ttsReady = false; }
  }

  void release() {
    stopSpeech();
    releaseSystemTts();
  }

  boolean handleVolumeKey(KeyEvent e) {
    if (finished != 0 || overview || current == null || !prefs.getBoolean(KEY_VOL_NAV, true)) return false;
    int c = e.getKeyCode();
    if (c != KeyEvent.KEYCODE_VOLUME_DOWN && c != KeyEvent.KEYCODE_VOLUME_UP) return false;
    if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
      int pos = plan.indexOf(current) + (c == KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1);
      if (pos >= 0 && pos < plan.size()) jump(plan.get(pos)); else m.say(pos < 0 ? "已是第一步" : "已是最后一步");
    }
    return true;
  }

  private int timerTotal(Step s) { return timerTotals.getOrDefault(s, s.seconds); }

  private int alarmId(Step s) {
    Integer idx = owner.get(s);
    int h = (key + "#" + (idx == null ? 0 : idx) + ":" + s.text).hashCode() & 0x7fffffff;
    return h == 0 ? 1 : h;
  }

  private void scheduleAlarm(Step s, long atMs) {
    int idx = owner.getOrDefault(s, 0), id = alarmId(s);
    String summary = s.text.replace('\n', ' ').trim();
    if (summary.length() > 40) summary = summary.substring(0, 40) + "…";
    boolean exact = CookTimerReceiver.schedule(m, id, atMs, "炖煮计时时间到", s.dish + " · " + summary, key, idx, s.text);
    updateActiveAlarm(id, idx, s.text, atMs);
    if (!exact && !exactHintDismissed) exactHintVisible = true; else if (exact) exactHintVisible = false;
  }

  private void cancelAlarm(Step s) { int id = alarmId(s); CookTimerReceiver.cancel(m, id); updateActiveAlarm(id, 0, null, 0); }

  private void checkTimerPermsOnStart() {
    if (!CookTimerReceiver.requestPermissionOnce(m) && !CookTimerReceiver.hasNotifyPermission(m)) {
      notifyHintVisible = true; m.say("未开启通知权限，切后台可能收不到计时提醒");
    } else if (CookTimerReceiver.hasNotifyPermission(m)) notifyHintVisible = false;
  }

  private static JSONObject activeMap(SharedPreferences sp) {
    try { String s = sp.getString(KEY_ACTIVE, null); if (s != null && !s.isEmpty()) return new JSONObject(s); } catch (JSONException ignored) {}
    return new JSONObject();
  }

  private void updateActiveAlarm(int id, int idx, String stepText, long atMs) {
    try {
      JSONObject map = activeMap(prefs);
      if (atMs > 0) {
        Recipe r = ownerRecipe(idx);
        map.put(String.valueOf(id), new JSONObject().put("k", key).put("d", idx).put("t", stepText)
            .put("e", atMs).put("r", r == null ? "" : r.dir.getName()));
      } else if (map.remove(String.valueOf(id)) == null) return;
      prefs.edit().putString(KEY_ACTIVE, map.toString()).apply();
    } catch (Exception ignored) {}
  }

  // clear=true 清零计时字段；clear=false 检查是否仍有未到期或暂停计时。
  private static boolean scanTimers(JSONArray data, boolean clear, long now) throws JSONException {
    boolean hit = false;
    for (int i = 2; i < data.length(); i++) {
      JSONArray rows = data.optJSONArray(i);
      if (rows != null) for (int j = 0; j < rows.length(); j++) {
        JSONArray r = rows.optJSONArray(j);
        if (r == null) continue;
        if (clear) {
          if (r.optLong(7, 0L) != 0L) { r.put(7, 0L); hit = true; }
          if (r.length() > 9 && r.optLong(9, 0L) != 0L) { r.put(9, 0L); hit = true; }
        } else if (r.optLong(7, 0L) > now || r.optLong(9, 0L) > 0L) return true;
      }
    }
    return hit;
  }

  // 取消指定餐次的闹钟并清除该餐做菜进度，另一餐及单菜进度保持不变。
  static void cancelMealTimers(Context ctx, boolean lunch) {
    SharedPreferences sp = ctx.getSharedPreferences(PREFS, 0);
    JSONObject map = activeMap(sp); SharedPreferences.Editor ed = sp.edit();
    List<String> drop = new ArrayList<>(); Set<String> remove = new HashSet<>();
    for (Iterator<String> it = map.keys(); it.hasNext();) {
      String id = it.next(); JSONObject e = map.optJSONObject(id);
      if (e == null) { drop.add(id); continue; }
      String k = e.optString("k", "");
      boolean match = lunch ? k.startsWith("lunch:") : (!k.startsWith("lunch:") && !k.startsWith("single:") && !k.startsWith("_"));
      if (!match) continue;
      try { CookTimerReceiver.cancel(ctx, Integer.parseInt(id)); } catch (NumberFormatException ignored) {}
      drop.add(id); remove.add(k);
    }
    if (!drop.isEmpty()) { for (String id : drop) map.remove(id); ed.putString(KEY_ACTIVE, map.toString()); }
    for (String k : sp.getAll().keySet()) {
      boolean match = lunch ? k.startsWith("lunch:") : (!k.startsWith("lunch:") && !k.startsWith("single:") && !k.startsWith("_"));
      if (match) remove.add(k);
    }
    for (String k : remove) ed.remove(k);
    ed.apply();
  }

  CookAssistant setMealInfo(String label, String note, String backText, List<int[]> servings) {
    mealLabel = label == null ? "" : label;
    mealNote = note == null ? "" : note;
    exitLabel = backText == null ? "" : backText;
    dishServings = servings;
    return this;
  }

  CookAssistant setMealLibrary(Runnable onComplete, Runnable onSaveSet) {
    this.onMealComplete = onComplete;
    this.onSaveSet = onSaveSet;
    return this;
  }

  private String backLabel() {
    return !exitLabel.isEmpty() ? exitLabel : (!m.simple && exit == null ? "返回今日菜单" : "返回菜谱");
  }

  // recipeId == null 取消全部今日菜单闹钟并清除餐次进度；非 null 取消该菜谱关联闹钟并清理对应失效进度。
  static void cancelTimers(Context ctx, String recipeId) {
    SharedPreferences sp = ctx.getSharedPreferences(PREFS, 0);
    JSONObject map = activeMap(sp); SharedPreferences.Editor ed = sp.edit();
    String single = recipeId == null ? null : "single:" + recipeId, pre = single == null ? null : single + "#";
    List<String> drop = new ArrayList<>(); Set<String> clear = new HashSet<>();
    for (Iterator<String> it = map.keys(); it.hasNext();) {
      String id = it.next(); JSONObject e = map.optJSONObject(id);
      if (e == null) { drop.add(id); continue; }
      String k = e.optString("k", ""), r = e.optString("r", "");
      if (recipeId == null ? k.startsWith("single:") : !(recipeId.equals(r) || k.equals(single) || k.startsWith(pre))) continue;
      try { CookTimerReceiver.cancel(ctx, Integer.parseInt(id)); } catch (NumberFormatException ignored) {}
      drop.add(id); if (!k.startsWith("single:")) clear.add(k);
    }
    if (!drop.isEmpty()) { for (String id : drop) map.remove(id); ed.putString(KEY_ACTIVE, map.toString()); }
    for (String k : sp.getAll().keySet()) {
      if (recipeId == null) { if (!k.startsWith("_") && !k.startsWith("single:")) ed.remove(k); }
      else if (k.equals(single) || k.startsWith(pre)) ed.remove(k);
    }
    if (recipeId != null) for (String k : clear) try {
      String raw = sp.getString(k, null); if (raw == null) continue;
      JSONArray d = new JSONArray(raw); if (scanTimers(d, true, 0)) ed.putString(k, d.toString());
    } catch (Exception ignored) {}
    ed.apply();
  }

  static void pruneExpiredPrefs(Context ctx) {
    SharedPreferences sp = ctx.getSharedPreferences(PREFS, 0);
    long now = System.currentTimeMillis(), cutoff = now - 7L * 86400000L;
    SharedPreferences.Editor ed = sp.edit(); boolean dirty = false;
    JSONObject map = activeMap(sp); List<String> stale = new ArrayList<>();
    for (Iterator<String> it = map.keys(); it.hasNext();) {
      String id = it.next(); JSONObject e = map.optJSONObject(id);
      if (e == null || e.optLong("e", 0L) < now - 86400000L) stale.add(id);
    }
    if (!stale.isEmpty()) { for (String s : stale) map.remove(s); ed.putString(KEY_ACTIVE, map.toString()); dirty = true; }
    for (Map.Entry<String, ?> en : sp.getAll().entrySet()) {
      String k = en.getKey(); if (k.startsWith("_") || !(en.getValue() instanceof String)) continue;
      try {
        JSONArray d = new JSONArray((String) en.getValue());
        long ts = Math.max(d.optLong(0, 0L), d.optLong(1, 0L));
        if (!scanTimers(d, false, now) && ts > 0 && ts < cutoff) { ed.remove(k); dirty = true; }
      } catch (Exception e) { ed.remove(k); dirty = true; }
    }
    if (dirty) ed.apply();
  }

  CookAssistant focusStep(int dishIdx, String stepText) {
    Step hit = null;
    if (stepText != null && dishIdx >= 0 && dishIdx < dishes.size()) for (Step s : dishes.get(dishIdx)) if (stepText.equals(s.text)) { hit = s; break; }
    if (hit == null && stepText != null) for (Step s : plan) if (stepText.equals(s.text)) { hit = s; break; }
    if (hit == null) for (Step s : timers.keySet()) { if (timers.get(s) <= 0) { hit = s; break; } if (hit == null) hit = s; }
    if (hit != null) { current = hit; overview = false; }
    return this;
  }

  private void reset() {
    for (Step s : timers.keySet()) cancelAlarm(s);
    dishes.clear();
    for (List<Step> dish : original) dishes.add(new ArrayList<>(dish));
    done.clear();
    recorded.clear();
    timers.clear();
    pausedTimers.clear();
    timerTotals.clear();
    expandedTips.clear();
    expandedFoods.clear();
    started = System.currentTimeMillis();
    finished = 0;
    completionNotified = false;
    current = null;
    lastSpoken = null;
    LAST_SPOKEN.remove(key);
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
          .put(timers.getOrDefault(s, 0L)).put(s == current)
          .put(pausedTimers.getOrDefault(s, 0L)).put(timerTotals.getOrDefault(s, 0)));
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
        else if (row.optLong(9, 0L) > 0) pausedTimers.put(s, row.optLong(9, 0L));
        if (row.optInt(10, 0) > 0) timerTotals.put(s, row.optInt(10, 0));
        if (row.getBoolean(8)) current = s;
      }
    }
    recorded.clear();
    for (int i = 0; i < dishes.size(); i++)
      if (!dishes.get(i).isEmpty() && done.containsAll(dishes.get(i))) recorded.add(i);
    completionNotified = finished != 0;
    schedule();
  }

  private void schedule() {
    owner.clear();
    for (int i = 0; i < dishes.size(); i++) for (Step s : dishes.get(i)) owner.put(s, i);
    plan = CookPlan.schedule(dishes);
    done.retainAll(plan);
    timers.keySet().retainAll(plan);
    pausedTimers.keySet().retainAll(plan);
    timerTotals.keySet().retainAll(plan);
    expandedTips.retainAll(plan);
    expandedFoods.retainAll(plan);
    if (!plan.contains(current)) current = next(null);
    if (current == null) overview = true;
    boolean complete = !plan.isEmpty() && done.size() == plan.size();
    for (List<Step> dish : dishes) if (dish.isEmpty()) complete = false;
    if (!complete) finished = 0;
    else if (finished == 0) {
      finished = System.currentTimeMillis();
      if (!completionNotified && onMealComplete != null) {
        completionNotified = true;
        onMealComplete.run();
      }
    }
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
    if (timers.isEmpty() && pausedTimers.isEmpty()) return;
    Map<Step, TextView> labels = new LinkedHashMap<>();
    if (!overview && timers.containsKey(current)) labels.put(current, countdown);
    List<Step> barSteps = new ArrayList<>();
    for (Step s : timers.keySet()) if (!labels.containsKey(s)) barSteps.add(s);
    for (Step s : pausedTimers.keySet()) if (overview || s != current) barSteps.add(s);
    int count = barSteps.size();
    LinearLayout bar;
    if (count == 0) bar = page;
    else {
      LinearLayout line = m.box(page, true);
      if (m.theme.ringTimer) { line.setClipChildren(false); line.setClipToPadding(false); m.pad(line, 2, 2); }
      if (count > 1) m.label(line, count + " 项 ›  ", 14, m.theme.accent);
      bar = count == 1 ? line : strip(line);
      if (m.theme.ringTimer && bar != line) { bar.setClipChildren(false); bar.setClipToPadding(false); m.pad(bar, 2, 2); }
      for (Step s : barSteps) {
        boolean paused = !timers.containsKey(s);
        LinearLayout item = m.box(bar, true);
        item.setLayoutParams(new LinearLayout.LayoutParams(count == 1 ? -1 : -2, -2));
        int fill = paused ? m.theme.surfaceAlt : m.theme.accentSoft;
        if (m.theme.ringTimer) { item.setBackground(m.theme.shape(fill, m.dp(12), Theme.withAlpha(m.theme.border, m.theme.dark ? 0x66 : 0x52), m.dp(1))); item.setElevation(0); }
        else m.bg(item, fill, 12);
        m.pad(item, 10, 6); item.setMinimumHeight(m.dp(42));
        TextView name = m.label(item, (paused ? "⏸  " : "♨  ") + s.dish + " · " + (s.waitOnly ? kind(s) : heading(s)), 15, m.theme.ink);
        name.setSingleLine(); name.setEllipsize(TextUtils.TruncateAt.END); name.setTypeface(Typeface.DEFAULT_BOLD);
        if (count == 1) m.grow(name); else name.setMaxWidth(m.dp(162));
        TextView t = m.label(item, paused ? "  " + clock(Math.max(1, (pausedTimers.get(s) + 999) / 1000)) + " ›" : "", 19, paused ? m.theme.muted : m.theme.accent);
        t.setFontFeatureSettings("tnum");
        if (!paused) labels.put(s, t);
        item.setOnClickListener(v -> jump(s));
        if (overview) m.action(item, "取消", false, () -> cancel(s));
        if (count > 1) bar.addView(new Space(m), m.dp(8), 1);
      }
      m.gap(page, 8);
    }
    if (labels.isEmpty()) return;
    Runnable tick = new Runnable() {
      public void run() {
        if (page != m.page || !bar.isAttachedToWindow()) return;
        long now = System.currentTimeMillis();
        boolean running = false;
        for (Step s : labels.keySet()) {
          long end = timers.get(s), left = Math.max(0, (end - now + 999) / 1000);
          TextView label = labels.get(s);
          if (!Long.valueOf(left).equals(label.getTag())) {
            label.setTag(left);
            boolean large = label == countdown;
            label.setText(large ? clock(left) : "  " + (left > 0 ? clock(left) : "待确认") + " ›");
            label.setTextColor(left <= 10 ? m.theme.danger : m.theme.accent);
            if (large && activeRing != null)
              activeRing.setState((float) left / Math.max(1, timerTotal(s)), left <= 10 ? m.theme.danger : m.theme.accent);
          }
          // 负值保留截止时刻，标记已经提醒，但仍须手动确认完成。
          if (end > 0 && left <= 0) {
            timers.put(s, -end); cancelAlarm(s); alertTimer();
            if (voiceOn) speak(s.dish + "时间到");
            m.say(title(s) + " 时间到，请检查火候和熟度");
            if (label == countdown) {
              if (activeTimerState != null) { activeTimerState.setText("时间到"); activeTimerState.setTextColor(m.theme.danger); }
              if (activeTimerAction != null) {
                activeTimerAction.setText("取消"); activeTimerAction.setTextColor(m.theme.danger);
                activeTimerAction.setBackground(m.theme.ripple(m.theme.surfaceAlt, m.dp(12), m.theme.danger, m.dp(1)));
              }
              if (activeTimerCancel != null) activeTimerCancel.setVisibility(View.GONE);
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
      public void onViewDetachedFromWindow(View v) { if (activeTimerBar == v) activeTimerBar = null; v.removeCallbacks(tick); }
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

  private long adjustMs(Step s, long remainMs, int delta) {
    long nextMs = delta < 0 ? Math.max(Math.min(remainMs, 5000L), remainMs + delta * 1000L) : remainMs + delta * 1000L;
    if (nextMs == remainMs) return -1;
    int prevSec = (int) ((remainMs + 999) / 1000), nextSec = (int) ((nextMs + 999) / 1000);
    timerTotals.put(s, Math.max(nextSec, timerTotal(s) + (nextSec - prevSec)));
    return nextMs;
  }

  private void adjustTimer(Step s, int delta) {
    long now = System.currentTimeMillis();
    if (timers.containsKey(s)) {
      long end = timers.get(s);
      if (end <= 0) {
        if (delta <= 0) return;
        long nextEnd = now + delta * 1000L;
        timers.put(s, nextEnd); timerTotals.put(s, Math.max(timerTotal(s), delta));
        scheduleAlarm(s, nextEnd); checkTimerPermsOnStart();
      } else {
        long nextMs = adjustMs(s, Math.max(1000L, end - now), delta);
        if (nextMs < 0) return;
        timers.put(s, now + nextMs); scheduleAlarm(s, now + nextMs);
      }
      show(); return;
    }
    if (pausedTimers.containsKey(s)) {
      long nextMs = adjustMs(s, Math.max(1000L, pausedTimers.get(s)), delta);
      if (nextMs < 0) return;
      pausedTimers.put(s, nextMs); show(); return;
    }
    int cur = timerTotal(s), next = Math.max(0, cur + delta);
    if (next == cur) return;
    if (next == s.seconds) timerTotals.remove(s); else timerTotals.put(s, next);
    show();
  }

  private void toggleTimer(Step s) {
    if (timers.containsKey(s)) {
      long end = timers.get(s); if (end <= 0) { cancel(s); return; }
      cancelAlarm(s); timers.remove(s); pausedTimers.put(s, Math.max(1000L, end - System.currentTimeMillis()));
      show(); return;
    }
    if (pausedTimers.containsKey(s)) {
      long end = System.currentTimeMillis() + pausedTimers.remove(s);
      timers.put(s, end); scheduleAlarm(s, end); checkTimerPermsOnStart(); show(); return;
    }
    int total = timerTotal(s); if (total <= 0) { addTimerDialog(s); return; }
    timerTotals.put(s, total);
    long end = System.currentTimeMillis() + total * 1000L;
    timers.put(s, end); scheduleAlarm(s, end); checkTimerPermsOnStart();
    Step other = next(s); jump(s.waitOnly && other != null ? other : s);
  }

  private void startAddedTimer(Step s, int seconds) {
    timerTotals.put(s, seconds); pausedTimers.remove(s);
    long end = System.currentTimeMillis() + seconds * 1000L;
    timers.put(s, end); scheduleAlarm(s, end); checkTimerPermsOnStart(); show();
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
          timerTotals.remove(s);
          show();
        }).show();
  }

  // 24x24 线性图标：0 食材 / 1 看图 / 2 语音 / 3 全部步骤
  private View iconView(int type, int color) {
    return new View(m) {
      final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
      protected void onDraw(Canvas c) {
        float s = Math.min(getWidth(), getHeight());
        c.translate((getWidth() - s) / 2f, (getHeight() - s) / 2f);
        c.scale(s / 24f, s / 24f);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        pen.setStrokeWidth(1.9f);
        pen.setColor(color);
        if (type == 0) {
          for (float y : new float[] {7f, 12f, 17f}) {
            c.drawCircle(5f, y, 0.9f, pen);
            c.drawLine(9.5f, y, 19.5f, y, pen);
          }
        } else if (type == 1) {
          c.drawRoundRect(3f, 5f, 21f, 19f, 2.5f, 2.5f, pen);
          c.drawCircle(8.5f, 9.5f, 1.4f, pen);
          android.graphics.Path p = new android.graphics.Path();
          p.moveTo(4.2f, 17f); p.lineTo(9.2f, 12.2f); p.lineTo(13.2f, 15.8f);
          p.lineTo(16.2f, 13f); p.lineTo(19.8f, 17f);
          c.drawPath(p, pen);
        } else if (type == 2) {
          android.graphics.Path p = new android.graphics.Path();
          p.moveTo(4f, 9.5f); p.lineTo(7.5f, 9.5f); p.lineTo(12f, 6f);
          p.lineTo(12f, 18f); p.lineTo(7.5f, 14.5f); p.lineTo(4f, 14.5f); p.close();
          c.drawPath(p, pen);
          c.drawArc(12f, 8.5f, 17f, 15.5f, -50f, 100f, false, pen);
          c.drawArc(11.5f, 6f, 20f, 18f, -50f, 100f, false, pen);
        } else {
          c.drawLine(4.5f, 7f, 19.5f, 7f, pen);
          c.drawLine(4.5f, 12f, 19.5f, 12f, pen);
          c.drawLine(4.5f, 17f, 14.5f, 17f, pen);
        }
      }
    };
  }

  private LinearLayout iconLink(LinearLayout row, int type, String label, int color, boolean bold,
      int iconDp, int textSp, int minHeightDp, String desc, Runnable click) {
    LinearLayout btn = m.box(null, true);
    row.addView(btn, new LinearLayout.LayoutParams(-2, -2));
    btn.setGravity(Gravity.CENTER);
    btn.setMinimumHeight(m.dp(minHeightDp));
    btn.setPadding(m.dp(6), 0, m.dp(6), 0);
    btn.setBackground(m.theme.ripple(Color.TRANSPARENT, m.dp(10), 0, 0));
    btn.addView(iconView(type, color), new LinearLayout.LayoutParams(m.dp(iconDp), m.dp(iconDp)));
    btn.addView(new Space(m), m.dp(3), 1);
    TextView tv = m.label(btn, label, textSp, color);
    tv.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
    tv.setSingleLine();
    btn.setContentDescription(desc);
    btn.setOnClickListener(v -> click.run());
    return btn;
  }

  private void toggleVoice() {
    voiceOn = !voiceOn;
    prefs.edit().putBoolean(KEY_VOICE, voiceOn).apply();
    if (voiceOn) { ttsFailed = false; lastSpoken = null; LAST_SPOKEN.remove(key); }
    else stopSpeech();
    show();
  }

  void show() {
    save();
    activeRing = null;
    activeTimerState = null;
    activeTimerAction = null;
    activeTimerCancel = null;
    activePermRefresh = null;
    Runnable backAction = exitAction();
    LinearLayout head = m.enterCook(this, () -> m.kitchen(3, "做菜助手", backAction));
    LinearLayout page = m.page;
    page.setKeepScreenOn(true);
    boolean guiding = finished == 0 && current != null && !overview;
    TextView back = m.icon(head, "←", backLabel());
    back.setTextColor(m.theme.ink);
    back.setMinWidth(m.dp(36));
    back.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
    back.setOnClickListener(v -> backAction.run());
    String baseTitle = guiding ? current.dish : "做菜助手";
    TextView topTitle = m.label(head, mealLabel.isEmpty() ? baseTitle : mealLabel + " · " + baseTitle, guiding ? 17 : 19, m.theme.ink);
    topTitle.setTypeface(guiding ? m.theme.titleTypeface() : Typeface.DEFAULT_BOLD);
    topTitle.setMaxLines(guiding ? 3 : 2);
    topTitle.setEllipsize(TextUtils.TruncateAt.END);
    topTitle.setLineSpacing(m.dp(2), 1f);
    topTitle.setPadding(0, m.dp(4), m.dp(6), m.dp(4));
    m.grow(topTitle);
    if (finished == 0) {
      if (guiding) {
        if (!names.isEmpty())
          iconLink(head, 0, "食材", m.theme.body, false, 16, 13, 44, "查看当前菜谱食材用量", this::showIngredientsDialog);
        int ci = owner.get(current);
        Recipe cr = recipes.get(ci);
        int cimg = images.get(ci);
        if (cr != null && cimg >= 0 && cimg < cr.images.size())
          iconLink(head, 1, "看图", m.theme.body, false, 16, 13, 44, "全屏查看原图 · " + title(current), () -> m.view(cr, cimg, this::show));
      } else {
        LinearLayout toolRow = m.box(page, true);
        toolRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        if (!m.simple && current != null) {
          iconLink(toolRow, 3, "跟着做", m.theme.accent, true, 15, 13, 40, "返回步骤引导", () -> {
            if (filter != owner.get(current)) filter = -1;
            overview = false;
            show();
          });
        }
        if (!names.isEmpty())
          iconLink(toolRow, 0, "食材", m.theme.body, false, 15, 13, 40, "查看当前菜谱食材用量", this::showIngredientsDialog);
        if (!m.simple) {
          iconLink(toolRow, 2, voiceOn ? "语音开" : "语音", voiceOn ? m.theme.accent : m.theme.body, voiceOn, 15, 13, 40,
              voiceOn ? "关闭语音播报" : "开启语音播报", this::toggleVoice);
        }
        if (toolRow.getChildCount() == 0) page.removeView(toolRow);
      }
    }
    m.gap(page, guiding ? (m.simple ? 4 : 6) : 6);
    LinearLayout progress = m.box(page, true);
    int totalSteps = Math.max(1, plan.size());
    int curPos = guiding ? plan.indexOf(current) : -1;
    if (totalSteps <= 16) {
      LinearLayout segRow = m.box(progress, true);
      segRow.setLayoutParams(new LinearLayout.LayoutParams(0, m.dp(4), 1));
      int gapPx = m.dp(totalSteps > 10 ? 3 : 4);
      int doneColor = Theme.withAlpha(m.theme.accent, m.theme.dark ? 0x88 : 0x55);
      for (int si = 0; si < plan.size(); si++) {
        Step ps = plan.get(si);
        boolean isCur = guiding && si == curPos, isDone = done.contains(ps);
        View seg = new View(m);
        int color = isCur ? m.theme.accent : isDone ? doneColor : m.theme.progressTrack;
        seg.setBackground(m.theme.shape(color, m.dp(2), 0, 0));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, m.dp(4), 1f);
        if (si > 0) slp.leftMargin = gapPx;
        segRow.addView(seg, slp);
      }
    } else {
      LinearLayout track = m.box(null, true);
      m.bg(track, m.theme.progressTrack, 2);
      track.setWeightSum(totalSteps);
      View fill = new View(m);
      m.bg(fill, m.theme.accent, 2);
      track.addView(fill, new LinearLayout.LayoutParams(0, -1, guiding ? Math.max(0, curPos + 1) : done.size()));
      progress.addView(track, new LinearLayout.LayoutParams(0, m.dp(4), 1));
    }
    if (!guiding) {
      TextView progLabel = m.label(progress, "  " + done.size() + " / " + plan.size() + " 步", 12, m.theme.muted);
      progLabel.setSingleLine();
    } else {
      m.gap(page, 4);
      LinearLayout meta = m.box(page, true);
      meta.setMinimumHeight(m.dp(m.simple ? 24 : 36));
      int ci = owner.get(current);
      List<Step> curSteps = dishes.get(ci);
      StringBuilder mb = new StringBuilder("第 ").append(curSteps.indexOf(current) + 1)
          .append(" 步 / 共 ").append(curSteps.size()).append(" 步");
      if (current.waitOnly) mb.append(" · ").append(kind(current));
      else if (current.soupPot) mb.append(" · 汤锅");
      if (dishes.size() > 1) mb.append(" · 总 ").append(curPos + 1).append('/').append(plan.size());
      TextView metaLabel = m.label(meta, mb.toString(), Theme.META_SP,
          current.waitOnly ? m.theme.warmInk : m.theme.accent);
      metaLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
      metaLabel.setMaxLines(2);
      m.grow(metaLabel);
      if (!m.simple) {
        iconLink(meta, 2, voiceOn ? "语音开" : "语音", voiceOn ? m.theme.accent : m.theme.muted, voiceOn, 14, 12, 36,
            voiceOn ? "关闭语音播报" : "开启语音播报", this::toggleVoice);
        iconLink(meta, 3, "全部步骤", m.theme.muted, false, 14, 12, 36, "查看全部步骤", () -> {
          if (filter != owner.get(current)) filter = -1;
          overview = true;
          show();
        });
      }
    }
    progress.setContentDescription("进度：已完成 " + done.size() + " 步，共 " + plan.size() + " 步"
        + (curPos >= 0 ? "，当前第 " + (curPos + 1) + " 步" : ""));
    m.gap(page, guiding ? (m.simple ? 6 : 8) : 8);
    TextView countdown = new TextView(m);
    if (finished == 0) {
      timerBar(page, countdown);
      permBanner(page);
      if (!m.simple && overview) filters(page);
    }
    ScrollView scroll = overview || finished != 0 ? new ScrollView(m) : guideScroll();
    if (guiding) scroll.setFillViewport(true);
    page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout body = m.box(null, false);
    scroll.addView(body);
    if (finished != 0) { stopSpeech(); summary(body); }
    else if (overview && m.simple) { m.label(body, "暂无可用步骤，请返回菜谱补充做法。", 15, m.theme.ink); m.gap(body, 12); m.action(body, "返回菜谱", true, backAction); } else if (overview) timeline(body, page);
    else {
      guide(body, page, current, countdown);
      if (voiceOn && current != lastSpoken) {
        lastSpoken = current;
        LAST_SPOKEN.put(key, stepToken(current));
        String headText = heading(current);
        String bodyText = splitStepText(current, headText)[1].replace('\n', ' ');
        speak(headText + "。" + bodyText);
      }
    }
    m.gap(page, 8);
  }

  // 只在正文横划浏览，不触发完成；纵向滚动、双指操作和计时条不参与切步。
  private void permBanner(LinearLayout page) {
    if (notifyHintVisible && CookTimerReceiver.hasNotifyPermission(m)) notifyHintVisible = false;
    if (exactHintVisible && CookTimerReceiver.canScheduleExact(m)) exactHintVisible = false;
    boolean showNotify = notifyHintVisible, showExact = !showNotify && exactHintVisible && !exactHintDismissed;
    if (!showNotify && !showExact) return;
    LinearLayout banner = m.box(page, true); Space sp = new Space(m);
    banner.setBackground(m.theme.shape(m.theme.warmSoft, m.dp(12), m.theme.border, m.dp(1))); m.pad(banner, 10, 6);
    m.grow(m.label(banner, showNotify ? "未开启通知权限，切后台可能收不到提醒" : "未开启精准闹钟，息屏提醒可能延迟", 12, m.theme.warmInk));
    TextView go = m.label(banner, "去开启", 12, m.theme.accent), close = m.label(banner, "×", 15, m.theme.muted);
    go.setTypeface(Typeface.DEFAULT_BOLD); go.setMinHeight(m.dp(30)); go.setGravity(Gravity.CENTER); m.pad(go, 8, 2);
    go.setOnClickListener(v -> CookTimerReceiver.openSettings(m, showNotify));
    close.setMinWidth(m.dp(28)); close.setMinHeight(m.dp(30)); close.setGravity(Gravity.CENTER);
    Runnable hide = () -> { banner.setVisibility(View.GONE); sp.setVisibility(View.GONE); };
    close.setOnClickListener(v -> { if (showNotify) notifyHintVisible = false; else { exactHintDismissed = true; exactHintVisible = false; } hide.run(); });
    page.addView(sp, 1, m.dp(6));
    Runnable refresh = () -> { if (showNotify ? CookTimerReceiver.hasNotifyPermission(m) : CookTimerReceiver.canScheduleExact(m)) { if (showNotify) notifyHintVisible = false; else exactHintVisible = false; hide.run(); } };
    activePermRefresh = refresh;
    banner.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
      public void onViewAttachedToWindow(View v) {}
      public void onViewDetachedFromWindow(View v) { if (activePermRefresh == refresh) activePermRefresh = null; }
    });
  }

  private void showIngredientsDialog() {
    ScrollView scroll = new ScrollView(m); LinearLayout box = m.box(null, false); m.pad(box, 18, 10); scroll.addView(box);
    List<Integer> order = new ArrayList<>();
    int curIdx = current != null && owner.containsKey(current) ? owner.get(current) : -1;
    if (curIdx >= 0) order.add(curIdx);
    for (int i = 0; i < names.size(); i++) if (i != curIdx) order.add(i);
    for (int idx = 0; idx < order.size(); idx++) {
      int i = order.get(idx); Recipe r = ownerRecipe(i); String k = itemKey(i);
      int[] counts = dishServings != null && i < dishServings.size() ? dishServings.get(i) : (r != null ? r.servings.get(k) : null);
      if (names.size() > 1 || counts != null) {
        String ht = (names.size() > 1 ? names.get(i) + (i == curIdx ? " · 当前" : "") : "")
            + (counts != null ? (names.size() > 1 ? "  " : "") + "原 " + counts[0] + " 人 → 按 " + counts[1] + " 人" : "");
        TextView h = m.label(box, ht, 14, m.theme.accent); h.setTypeface(Typeface.DEFAULT_BOLD); m.pad(h, 0, idx > 0 ? 8 : 2);
      }
      List<String[]> rows = extractDishFoods(i, r, k, counts);
      if (rows.isEmpty()) m.label(box, "暂未整理出食材清单", 14, m.theme.muted);
      else {
        String group = "";
        for (String[] row : rows) {
          if (!row[0].isEmpty() && !row[0].equals(group)) {
            group = row[0]; TextView g = m.label(box, group, 12, m.theme.muted); g.setTypeface(Typeface.DEFAULT_BOLD); m.pad(g, 0, 4);
          }
          LinearLayout line = m.box(box, true); m.pad(line, 0, 4);
          m.grow(m.label(line, row[1], 15, m.theme.ink));
          if (!row[2].isEmpty()) m.label(line, row[2], 14, m.theme.warm).setTypeface(Typeface.DEFAULT_BOLD);
        }
      }
      if (idx + 1 < order.size()) { m.gap(box, 6); View sep = new View(m); sep.setBackgroundColor(m.theme.divider); box.addView(sep, -1, m.dp(1)); }
    }
    String title = names.size() == 1 ? "食材清单 · " + names.get(0) : "食材速览（" + names.size() + " 道菜）";
    m.theme.dialog(m).setTitle(title).setView(scroll).setPositiveButton("关闭", null).show();
  }

  private List<String[]> extractDishFoods(int i, Recipe r, String k, int[] counts) {
    List<String[]> out = new ArrayList<>(); String fb = "";
    if (r != null) {
      Import.Detail d = null;
      if (k.isEmpty()) { d = r.detail("", r.title, r.text, r.pages("", -1)); fb = r.text + "\n" + r.photoText(); }
      else for (String[] c : r.children()) if (k.equals(c[4])) {
        int img = -1; try { img = Integer.parseInt(c[2]); } catch (NumberFormatException ignored) {}
        List<String> pages = r.pages(k, img); d = r.detail(k, c[0], c[1], pages);
        fb = c[1] + (pages.isEmpty() ? "" : "\n" + TextUtils.join("\n", pages)); break;
      }
      if (d != null && !d.empty()) { if (counts != null) d.adjust(counts); if (!d.foods.isEmpty()) return d.foods; }
      if (!fb.trim().isEmpty()) {
        for (String[] it : Shopping.build(Collections.singletonList(fb))) out.add(new String[] {"", it[0], it[1]});
        if (!out.isEmpty()) return out;
      }
    }
    if (i < dishes.size() && !dishes.get(i).isEmpty()) {
      String head = extractIngredients(dishes.get(i).get(0))[0];
      if (!head.isEmpty()) for (String p : head.split("\\s{2,}")) if (!p.trim().isEmpty()) out.add(new String[] {"", p.trim(), ""});
    }
    return out;
  }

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
  private static final Pattern SAUCE_HINT = Pattern.compile("(?s)(?:料汁|酱汁|碗汁|调汁|蘸汁)|(?:加[^，,。；;]{0,6}(?:清?水|温水))|淀粉");
  private static final Pattern NOT_SAUCE = Pattern.compile("腌|抓拌|肉|猪|牛|羊|排骨|鸡(?:胸|腿|翅|块|丝|丁|排|肉)|鸭|鹅|鱼|虾|蟹|贝|蛋|豆腐|豆干|豆芽|土豆|番茄|西红柿|瓜|菇|木耳|粉丝|粉条|面条|米饭|白菜|菠菜|油菜|生菜|青菜|包菜|芹菜|韭菜|萝卜|藕|笋|焯|煎|炸|炒|炖|蒸|烤|焖|切");
  private static final Pattern NON_AMOUNT = Pattern.compile("(?:火|分钟|小时|秒钟?|分|度|℃)$");
  private static final String STOP_FOOD = "和与及再后并倒放加下淋撒拌炒翻煸爆煮炖蒸煎炸烤焖切抓腌调盖转关开出盛起备沥去打洗入至即勾";
  private static final Pattern CUT_ACT = Pattern.compile("切[丝片块段丁]");
  private static final String SEASON_NAMES =
      "郫县豆瓣酱|白砂糖|细砂糖|绵白糖|白胡椒粉?|黑胡椒粉?|蒸鱼豉油|玉米淀粉|土豆淀粉|红薯淀粉|"
          + "水淀粉|食用油|菜籽油|花生油|玉米油|植物油|大豆油|橄榄油|芝麻油|花椒油|辣椒油|芝麻酱|"
          + "花生酱|黄豆酱|甜面酱|番茄酱|沙拉酱|豆瓣酱|辣椒粉|辣椒面|胡椒粉|花椒粉|五香粉|十三香|"
          + "孜然粉?|松鲜鲜|蔬之鲜|凉白开|白芝麻|黑芝麻|生抽|老抽|酱油|蚝油|料酒|黄酒|米酒|花雕|"
          + "米醋|香醋|陈醋|白醋|黑醋|食盐|海盐|白糖|冰糖|红糖|鸡精|味精|香油|红油|猪油|黄油|"
          + "生粉|淀粉|面粉|蜂蜜|腐乳汁?|南乳|清水|温水|热水|开水|凉水|高汤|葱花|蒜末|姜末|蒜蓉|"
          + "豉油|芝麻|麻酱|醋|盐|糖|油|水";
  private static final Pattern SEASON_INTRO = Pattern.compile("(加入|倒入|淋入|调入|兑入|放入|撒入|加|放|倒|淋|撒)");
  private static final Pattern SEASON_ITEM = Pattern.compile(
      "([、，, \\t]+(?:和|与|及)?|[ \\t]*(?:和|与|及)[ \\t]*)?"
          + "((?:[0-9]+(?:\\.[0-9]+)?(?:[～~至/-][0-9]+(?:\\.[0-9]+)?)?|[一二三四五六七八九十两半]+))"
          + "[ \\t]*(毫升|千克|公斤|汤匙|茶匙|克|斤|[大小汤茶]?勺|匙|碗|杯|滴|片|瓣|根|个|把|段|棵|朵|ml|kg|g)(半)?"
          + "[ \\t]*(" + SEASON_NAMES + ")", Pattern.CASE_INSENSITIVE);
  private static final Pattern AFTER_UNMEASURED = Pattern.compile(
      "^(?:(?:再)?(?:加|放|倒|淋|撒|调)?(?:点|些|一点|些许|少许|适量|若干)?)(?:" + SEASON_NAMES + ")");

  // 仅当引导动词后完整匹配连续 2 组以上「量+调料」且无紧邻无用量调料时返回结构化结果：[0]={前导,后文}, [1..]={名称,用量}。
  private static List<String[]> parseSeasonings(String text) {
    if (text == null || text.trim().isEmpty()) return null;
    Matcher im = SEASON_INTRO.matcher(text);
    while (im.find()) {
      int st = im.start(), pos = im.end();
      String before = text.substring(0, st).replaceAll("[ \\t]+$", "");
      if (before.matches("(?s).*(?:不要|不用|无需|避免|切勿|不能|[不别勿没未])$")) continue;
      String verb = im.group(1);
      List<String[]> items = new ArrayList<>();
      Matcher pm = SEASON_ITEM.matcher(text);
      while (pos < text.length()) {
        pm.region(pos, text.length());
        if (!pm.lookingAt()) break;
        String sep = pm.group(1);
        if (items.isEmpty() ? (sep != null && !sep.trim().isEmpty()) : (sep == null || sep.isEmpty())) break;
        items.add(new String[] {pm.group(5), formatAmount(pm.group(2), pm.group(3), pm.group(4))});
        pos = pm.end();
      }
      if (items.size() < 2) continue;
      String tail = text.substring(pos);
      if (!tail.isEmpty()) {
        char first = tail.charAt(0);
        if (first != '，' && first != ',' && first != '。' && first != '；' && first != ';') continue;
        String afterSep = tail.substring(1).trim();
        if (AFTER_UNMEASURED.matcher(afterSep).find()) continue;
        tail = afterSep;
      }
      if (!tail.isEmpty() && "。！？!?；;".indexOf(tail.charAt(tail.length() - 1)) < 0) tail = tail + "。";
      String prefix = text.substring(0, st).replaceAll("[ \\t]+$", "");
      String leadVerb = verb.endsWith("入") ? verb : verb + "入";
      String lead = prefix + leadVerb + "以下调料：";
      List<String[]> out = new ArrayList<>(items.size() + 1);
      out.add(new String[] {lead, tail});
      out.addAll(items);
      return out;
    }
    return null;
  }

  private static String formatAmount(String num, String unit, String half) {
    String n = num;
    if (num.matches("(?:[一二三四五六七八九两]|[二三四五六七八九]?十[一二三四五六七八九]?)")) {
      int v = cnToInt(num);
      if (v > 0) n = String.valueOf(v);
    }
    boolean ascii = !n.isEmpty() && Character.isDigit(n.charAt(0));
    return (ascii ? n + " " : n) + unit + (half == null ? "" : half);
  }

  private static int cnToInt(String s) {
    int total = 0, cur = 0;
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      int d = "一二三四五六七八九".indexOf(c) + 1;
      if (c == '两') d = 2;
      if (d > 0) { if (cur != 0) return -1; cur = d; }
      else if (c == '十') { total += (cur == 0 ? 1 : cur) * 10; cur = 0; }
      else return -1;
    }
    return total + cur;
  }

  private static String seasoningTitle(List<String[]> sb) {
    String lead = sb.get(0)[0], suffix = sb.get(0)[1];
    Matcher cm = CUT_ACT.matcher(lead);
    if (!cm.find()) return null;
    if (lead.indexOf('肉') >= 0 && suffix.matches(".*(?:抓拌|抓匀|腌|上浆|拌匀).*"))
      return cm.group() + "，给肉调味";
    if (suffix.contains("腌")) return cm.group() + "，腌制调味";
    return null;
  }

  private View dottedLeader(int color) {
    return new View(m) {
      final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
      protected void onDraw(Canvas c) {
        pen.setColor(color);
        float y = getHeight() / 2f, r = Math.max(1f, m.dp(1) * 0.9f), step = Math.max(r * 4f, m.dp(5));
        for (float x = r; x + r <= getWidth(); x += step) c.drawCircle(x, y, r, pen);
      }
    };
  }

  private void renderSeasoningList(LinearLayout body, List<String[]> sb) {
    List<String[]> items = sb.subList(1, sb.size());
    float fontScale = m.getResources().getConfiguration().fontScale;
    int colPx = (m.getResources().getDisplayMetrics().widthPixels - m.dp(52)) / 2;
    float sizeSp = 15f;
    Paint tp = new Paint();
    tp.setTextSize(android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP, sizeSp, m.getResources().getDisplayMetrics()));
    boolean singleCol = fontScale >= 1.45f;
    if (!singleCol) {
      for (String[] it : items) {
        if (tp.measureText(it[0]) + tp.measureText(it[1]) + m.dp(22) > colPx) { singleCol = true; break; }
      }
    }
    int cols = singleCol ? 1 : 2;
    int dotColor = Theme.withAlpha(m.theme.muted, m.theme.dark ? 0x68 : 0x72);
    View topRule = new View(m); topRule.setBackgroundColor(m.theme.divider);
    body.addView(topRule, -1, m.dp(1));
    m.gap(body, 6);
    for (int idx = 0; idx < items.size(); idx += cols) {
      LinearLayout row = m.box(body, true);
      m.pad(row, 0, 5);
      for (int c = 0; c < cols; c++) {
        if (c > 0) row.addView(new Space(m), m.dp(20), 1);
        if (idx + c >= items.size()) {
          row.addView(new Space(m), new LinearLayout.LayoutParams(0, 1, 1f));
          continue;
        }
        String[] it = items.get(idx + c);
        LinearLayout cell = m.box(null, true);
        row.addView(cell, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView nameTv = m.label(cell, it[0], (int) sizeSp, m.theme.ink);
        nameTv.setMaxLines(2);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, m.dp(4), 1f);
        dlp.leftMargin = m.dp(6); dlp.rightMargin = m.dp(6);
        cell.addView(dottedLeader(dotColor), dlp);
        TextView amtTv = m.label(cell, it[1], (int) sizeSp, m.theme.accent);
        amtTv.setTypeface(Typeface.DEFAULT_BOLD);
        amtTv.setFontFeatureSettings("tnum");
        amtTv.setSingleLine();
        amtTv.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
      }
    }
    m.gap(body, 6);
    View botRule = new View(m); botRule.setBackgroundColor(m.theme.divider);
    body.addView(botRule, -1, m.dp(1));
  }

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
    List<String[]> sb = parseSeasonings(src);
    if (sb != null) {
      String st = seasoningTitle(sb);
      if (st != null) return st;
    }
    String first = src.trim().split("[，,。；;：:\\n]", 2)[0];
    if (!first.isEmpty() && first.length() <= 7 && !Main.HIGHLIGHT.matcher(first).find()) return first;
    Matcher action = ACTION.matcher(src);
    if (src.matches("(?s).*(不要|不用|无需|避免|切勿|不能).*") || !action.find()) return kind(s);
    String act = action.group();
    if (("拌匀".equals(act) || "搅拌".equals(act)) && isSauceMix(src)) return "调制酱汁";
    return act;
  }

  private boolean isSauceMix(String src) {
    if (!SAUCE_HINT.matcher(src).find() || NOT_SAUCE.matcher(src).find()) return false;
    Matcher m = SEASONING.matcher(src);
    int count = 0;
    while (m.find()) if (++count >= 2) return true;
    return src.matches("(?s).*(?:料汁|酱汁|碗汁|调汁|蘸汁).*");
  }

  // 复用 Main.HIGHLIGHT 与 SEASONING 渲染暖橙粗体，并在显示副本中用 Word Joiner 尽量保持短量词+食材不断行。
  private SpannableString formatStepBody(String bodyText) {
    int len = bodyText.length();
    if (len == 0) return new SpannableString("");
    List<int[]> hl = new ArrayList<>(), spans = new ArrayList<>();
    Matcher hm = Main.HIGHLIGHT.matcher(bodyText);
    while (hm.find()) { int[] r = {hm.start(), hm.end()}; hl.add(r); spans.add(r); }
    Matcher sm = SEASONING.matcher(bodyText);
    while (sm.find()) spans.add(new int[] {sm.start(), sm.end()});
    boolean[] joinAfter = new boolean[len];
    for (int i = 0; i < hl.size(); i++) {
      int ks = hl.get(i)[0], ke = hl.get(i)[1], next = i + 1 < hl.size() ? hl.get(i + 1)[0] : len;
      if (!NON_AMOUNT.matcher(bodyText.substring(ks, ke)).find()) {
        int foodEnd = ke;
        while (foodEnd < len && foodEnd < next && foodEnd - ks < 7 && foodEnd - ke < 4) {
          char ch = bodyText.charAt(foodEnd);
          if (ch < '\u4e00' || ch > '\u9fa5' || STOP_FOOD.indexOf(ch) >= 0) break;
          foodEnd++;
        }
        ke = foodEnd;
      }
      if (ke - ks <= 7) for (int j = ks; j < ke - 1; j++) joinAfter[j] = true;
    }
    int[] pos = new int[len];
    StringBuilder out = new StringBuilder(len + 16);
    for (int i = 0; i < len; i++) {
      pos[i] = out.length();
      out.append(bodyText.charAt(i));
      if (joinAfter[i] && i + 1 < len) out.append('\u2060');
    }
    SpannableString styled = new SpannableString(out);
    for (int[] r : spans) if (r[0] < r[1]) {
      int st = pos[r[0]], en = pos[r[1] - 1] + 1;
      styled.setSpan(new ForegroundColorSpan(m.theme.warm), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      styled.setSpan(new StyleSpan(Typeface.BOLD), st, en, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    return styled;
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
    // 顶部菜名、分段进度、步次与工具入口已在顶栏统一呈现，正文直接进入步骤标题与操作。
    String stepKind = kind(s), headText = heading(s);
    boolean emptyHead = headText.isEmpty() || headText.equals(stepKind)
        || headText.equals("动手") || headText.equals("汤锅动手")
        || headText.equals("等待") || headText.equals("离锅等待") || headText.equals("汤锅慢炖");
    m.gap(body, m.simple ? 12 : 10);
    if (emptyHead) {
      if (!m.simple) {
        LinearLayout mRow = m.box(body, true);
        mRow.addView(new Space(m), new LinearLayout.LayoutParams(0, 1, 1f));
        menu(mRow, s);
      }
    } else {
      LinearLayout head = m.box(body, true);
      TextView stepTitle = m.label(head, headText, 18, m.theme.ink);
      stepTitle.setTypeface(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD));
      stepTitle.setLineSpacing(m.dp(3), 1f);
      m.grow(stepTitle);
      if (!m.simple) menu(head, s);
    }
    String[] parts = splitStepText(s, emptyHead ? "" : headText);
    String ingredients = parts[0], bodyText = parts[1];
    m.gap(body, emptyHead ? 4 : (m.simple ? 12 : 10));
    List<String[]> seasoningBlock = parseSeasonings(bodyText);
    if (seasoningBlock != null) {
      TextView leadTv = m.label(body, seasoningBlock.get(0)[0], 16, m.theme.body);
      leadTv.setTypeface(Typeface.DEFAULT);
      leadTv.setLineSpacing(m.dp(4), 1.15f);
      m.gap(body, m.simple ? 12 : 10);
      renderSeasoningList(body, seasoningBlock);
      String suf = seasoningBlock.get(0)[1];
      if (!suf.isEmpty()) {
        m.gap(body, m.simple ? 12 : 10);
        TextView sufTv = m.label(body, suf, 16, m.theme.body);
        sufTv.setTypeface(Typeface.DEFAULT);
        sufTv.setLineSpacing(m.dp(4), 1.15f);
      }
    } else {
      TextView prose = m.label(body, "", 16, m.theme.body);
      prose.setTypeface(Typeface.DEFAULT);
      prose.setText(formatStepBody(bodyText));
      prose.setLineSpacing(m.dp(4), 1.15f);
    }
    // CookPlan.parse 写入首步的是整道菜全部食材，默认折叠置于正文下方以免误导首步全放或挤走正文。
    if (!ingredients.isEmpty()) {
      m.gap(body, m.simple ? 16 : 14);
      boolean foodOpen = expandedFoods.contains(s);
      LinearLayout foodCard = m.box(body, false);
      foodCard.setBackground(m.theme.shape(m.theme.surfaceAlt, m.dp(14), 0, 0));
      m.pad(foodCard, 12, 4);
      LinearLayout foodBar = m.box(foodCard, true);
      foodBar.setMinimumHeight(m.dp(48));
      TextView foodHead = m.label(foodBar, "全菜用料（调味料酌量）", Theme.META_SP, m.theme.warmInk);
      foodHead.setTypeface(Typeface.DEFAULT_BOLD);
      m.grow(foodHead);
      TextView foodToggle = m.label(foodBar, foodOpen ? "收起 ▾" : "展开 ▸", Theme.META_SP, m.theme.warmInk);
      TextView foodBody = m.label(foodCard, ingredients.replaceAll("\\s{2,}", " · "), Theme.BODY_SP, m.theme.body);
      foodBody.setLineSpacing(m.dp(4), 1f);
      m.pad(foodBody, 0, 6);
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
    List<String[]> stepTips = m.simple ? Collections.emptyList() : Import.matchTips(m.book, s.text, 3);
    if (!stepTips.isEmpty()) {
      m.gap(body, m.simple ? 12 : 10);
      boolean tipOpen = expandedTips.contains(s);
      LinearLayout tipCard = m.box(body, false);
      tipCard.setBackground(m.theme.shape(m.theme.warmSoft, m.dp(14), 0, 0));
      m.pad(tipCard, 12, 4);
      LinearLayout tipBar = m.box(tipCard, true);
      tipBar.setMinimumHeight(m.dp(48));
      TextView tipHead = m.label(tipBar, "相关技巧 · " + stepTips.size() + " 条", Theme.META_SP, m.theme.warmInk);
      tipHead.setTypeface(Typeface.DEFAULT_BOLD);
      m.grow(tipHead);
      TextView tipToggle = m.label(tipBar, tipOpen ? "收起 ▾" : "展开 ▸", Theme.META_SP, m.theme.warmInk);
      LinearLayout tipList = m.box(tipCard, false);
      tipList.setVisibility(tipOpen ? View.VISIBLE : View.GONE);
      for (int ti = 0; ti < stepTips.size(); ti++) {
        String[] match = stepTips.get(ti);
        LinearLayout row = m.box(tipList, true);
        row.setMinimumHeight(m.dp(48));
        row.setBackground(m.theme.ripple(Color.TRANSPARENT, m.dp(10), 0, 0));
        m.pad(row, 4, 6);
        String subj = match[2] == null ? "" : match[2].trim();
        String det = match[3] == null ? "" : match[3].trim();
        String line = subj.isEmpty() ? det : subj + " · " + det;
        TextView tv = m.label(row, line, Theme.META_SP, m.theme.body);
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
    m.gap(body, m.simple ? 22 : 18);
    boolean timed = timers.containsKey(s), paused = !timed && pausedTimers.containsKey(s), completed = done.contains(s);
    if (completed) {
      String doneText = s.seconds > 0 ? "✓ 已完成 · " + duration(s) : "✓ 已完成";
      TextView doneLabel = m.label(body, doneText, 16, m.theme.accent);
      doneLabel.setTypeface(Typeface.DEFAULT_BOLD);
    } else if (!timed && !paused && timerTotal(s) <= 0) {
      LinearLayout addRow = m.box(body, true);
      TextView addBtn = m.action(addRow, "＋  添加计时", false, () -> addTimerDialog(s));
      addBtn.setTextSize(Theme.ACTION_SP);
      addBtn.setTypeface(Typeface.DEFAULT_BOLD);
      addBtn.setTextColor(m.theme.accent);
      addBtn.setMinHeight(m.dp(48));
      m.pad(addBtn, 20, 10);
      addBtn.setBackground(m.theme.ripple(m.theme.accentSoft, m.dp(12), 0, 0));
    } else {
      long endVal = timed ? timers.get(s) : 0L;
      boolean running = timed && endVal > 0, overdue = timed && endVal <= 0;
      int totalSec = Math.max(1, timerTotal(s));
      long shownSec = running ? Math.max(0, (endVal - System.currentTimeMillis() + 999) / 1000)
          : overdue ? 0 : paused ? Math.max(1, (pausedTimers.get(s) + 999) / 1000) : timerTotal(s);
      int accentColor = overdue || (running && shownSec <= 10) ? m.theme.danger : paused ? m.theme.muted : m.theme.accent;
      LinearLayout timerCard = m.box(body, false);
      int strokeColor = timed
          ? Theme.withAlpha(accentColor, m.theme.dark ? 0x66 : 0x44)
          : Theme.withAlpha(m.theme.border, m.theme.dark ? 0x66 : 0x52);
      timerCard.setBackground(m.theme.shape(m.theme.surface, m.dp(16), strokeColor, m.dp(1)));
      timerCard.setElevation(0);
      m.pad(timerCard, 16, 14);
      LinearLayout topRow = m.box(timerCard, true);
      if (running || paused || overdue) {
        RingTimerView ring = new RingTimerView(m, m.dp(3), m.theme.progressTrack, accentColor);
        activeRing = ring;
        ring.setState(overdue ? 0f : (float) shownSec / totalSec, accentColor);
        topRow.addView(ring, new LinearLayout.LayoutParams(m.dp(36), m.dp(36)));
        topRow.addView(new Space(m), m.dp(10), 1);
      }
      LinearLayout timeCol = m.box(topRow, false);
      m.grow(timeCol);
      String stText = overdue ? "时间到" : running ? "计时中" : paused ? "已暂停"
          : (s.estimated && !timerTotals.containsKey(s) ? "预估用时" : "建议用时");
      activeTimerState = m.label(timeCol, stText, 12, overdue ? m.theme.danger : running ? m.theme.accent : m.theme.muted);
      int timerSp = 28;
      countdown.setFontFeatureSettings("tnum");
      countdown.setIncludeFontPadding(false);
      countdown.setTypeface(Typeface.DEFAULT_BOLD);
      countdown.setTextSize(timerSp);
      countdown.setSingleLine();
      countdown.setAutoSizeTextTypeUniformWithConfiguration(20, timerSp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
      countdown.setText(clock(shownSec));
      countdown.setTextColor(running || overdue ? accentColor : m.theme.ink);
      timeCol.addView(countdown, -1, -2);
      float fs = m.getResources().getConfiguration().fontScale;
      int innerW = m.getResources().getDisplayMetrics().widthPixels - m.dp(64);
      boolean stackAdj = (running || paused || overdue)
          ? (fs >= 1.15f || innerW < m.dp(320))
          : (fs >= 1.35f || innerW < m.dp(270));
      LinearLayout adjHost = topRow;
      if (stackAdj) {
        m.gap(timerCard, 10);
        adjHost = m.box(timerCard, true);
      } else {
        topRow.addView(new Space(m), m.dp(8), 1);
      }
      int adjBg = Theme.withAlpha(m.theme.ink, m.theme.dark ? 0x18 : 0x0A);
      boolean canMinus = !overdue && (running || (paused && shownSec > 5) || (!timed && !paused && timerTotal(s) > 30));
      TextView minus30 = m.action(adjHost, "-30秒", false, () -> adjustTimer(s, -30));
      minus30.setContentDescription("减少 30 秒");
      minus30.setTextColor(m.theme.body);
      minus30.setTextSize(13); minus30.setTypeface(Typeface.DEFAULT_BOLD);
      minus30.setSingleLine();
      minus30.setMinHeight(m.dp(42)); minus30.setMinWidth(0); m.pad(minus30, 10, 4);
      minus30.setBackground(m.theme.ripple(adjBg, m.dp(10), 0, 0));
      minus30.setEnabled(canMinus);
      if (!canMinus) minus30.setAlpha(.35f);
      if (stackAdj) m.grow(minus30);
      adjHost.addView(new Space(m), m.dp(stackAdj ? 8 : 6), 1);
      TextView plus30 = m.action(adjHost, "+30秒", false, () -> adjustTimer(s, 30));
      plus30.setContentDescription("增加 30 秒");
      plus30.setTextColor(m.theme.body);
      plus30.setTextSize(13); plus30.setTypeface(Typeface.DEFAULT_BOLD);
      plus30.setSingleLine();
      plus30.setMinHeight(m.dp(42)); plus30.setMinWidth(0); m.pad(plus30, 10, 4);
      plus30.setBackground(m.theme.ripple(adjBg, m.dp(10), 0, 0));
      if (stackAdj) m.grow(plus30);
      m.gap(timerCard, 12);
      LinearLayout btnRow = m.box(timerCard, true);
      String btnText = overdue ? "取消" : running ? "暂停" : paused ? "继续" : "▷  开始计时";
      TextView mainBtn = m.action(btnRow, btnText, false, () -> toggleTimer(s));
      mainBtn.setTextSize(Theme.ACTION_SP); mainBtn.setTypeface(Typeface.DEFAULT_BOLD);
      mainBtn.setMinHeight(m.dp(48)); m.pad(mainBtn, 16, 8);
      if (overdue) {
        mainBtn.setTextColor(m.theme.danger);
        mainBtn.setBackground(m.theme.ripple(m.theme.surfaceAlt, m.dp(12), m.theme.danger, m.dp(1)));
      } else if (running) {
        mainBtn.setTextColor(m.theme.accent);
        mainBtn.setBackground(m.theme.ripple(m.theme.accentSoft, m.dp(12), m.theme.accent, m.dp(1)));
      } else if (paused) {
        mainBtn.setTextColor(m.theme.onAccent);
        mainBtn.setBackground(m.theme.ripple(m.theme.accent, m.dp(12), 0, 0));
      } else {
        mainBtn.setTextColor(m.theme.accent);
        mainBtn.setBackground(m.theme.ripple(m.theme.accentSoft, m.dp(12), 0, 0));
      }
      m.grow(mainBtn);
      activeTimerAction = mainBtn;
      if (running || paused) {
        TextView cancelBtn = m.action(btnRow, "取消", false, () -> cancel(s));
        cancelBtn.setTextSize(14); cancelBtn.setTypeface(Typeface.DEFAULT_BOLD);
        cancelBtn.setTextColor(m.theme.muted);
        cancelBtn.setMinWidth(m.dp(64)); cancelBtn.setMinHeight(m.dp(48)); m.pad(cancelBtn, 10, 8);
        cancelBtn.setBackground(m.theme.ripple(adjBg, m.dp(12), 0, 0));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.leftMargin = m.dp(8);
        cancelBtn.setLayoutParams(clp);
        activeTimerCancel = cancelBtn;
      }
      if (s.waitOnly || s.estimated) {
        m.gap(body, 6);
        String hint = s.waitOnly ? "可穿插做其他菜，留意火候和水量" : "时间仅供参考，请核对火候和熟度";
        TextView hintTv = m.label(body, hint, 12, m.theme.muted);
        m.pad(hintTv, 2, 0);
      }
    }
    m.gap(body, m.simple ? 16 : 14);
    body.addView(new View(m), new LinearLayout.LayoutParams(1, 0, 1f));
    Step following = completed ? (at >= 0 && at + 1 < plan.size() ? plan.get(at + 1) : null) : next(s);
    if (following != null) {
      boolean sameDish = owner.get(following).equals(i);
      LinearLayout nextRow = m.box(body, true);
      nextRow.setMinimumHeight(m.dp(48));
      nextRow.setBackground(m.theme.ripple(Color.TRANSPARENT, m.dp(10), 0, 0));
      nextRow.setPadding(0, m.dp(6), m.dp(8), m.dp(6));
      View bar = new View(m);
      m.bg(bar, sameDish ? m.theme.accent : m.theme.warm, 2);
      LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(m.dp(3), -1);
      blp.topMargin = m.dp(2); blp.bottomMargin = m.dp(2);
      nextRow.addView(bar, blp);
      nextRow.addView(new Space(m), m.dp(10), 1);
      LinearLayout nextCol = m.box(nextRow, false);
      m.grow(nextCol);
      TextView nextHead = m.label(nextCol, sameDish ? "下一步" : "下一步 · " + following.dish,
          Theme.META_SP, sameDish ? m.theme.accent : m.theme.warmInk);
      nextHead.setTypeface(Typeface.DEFAULT_BOLD);
      nextHead.setSingleLine();
      TextView preview = m.label(nextCol, following.text.replace('\n', ' '), Theme.BODY_SP, m.theme.muted);
      preview.setSingleLine();
      preview.setEllipsize(TextUtils.TruncateAt.END);
      m.label(nextRow, "  ›", 16, m.theme.muted);
      nextRow.setOnClickListener(v -> jump(following));
    }
    m.gap(page, m.simple ? 6 : 8);
    LinearLayout nav = m.box(page, true);
    TextView prev = m.action(nav, "‹  上一步", false, () -> jump(plan.get(at - 1)));
    prev.setBackground(m.theme.ripple(Color.TRANSPARENT, m.dp(12), 0, 0));
    prev.setTextColor(m.theme.muted);
    prev.setTypeface(Typeface.DEFAULT);
    prev.setMinWidth(m.dp(m.simple ? 96 : 84));
    prev.setMinHeight(m.dp(48));
    m.pad(prev, 10, 8);
    prev.setTextSize(15);
    prev.setSingleLine();
    prev.setEnabled(at > 0);
    if (at == 0) prev.setAlpha(.4f);
    nav.addView(new Space(m), m.dp(8), 1);
    boolean reviewEnd = completed && following == null;
    String button = completed ? (following != null ? "下一步  →" : m.simple ? "已是最后一步" : "返回总览")
        : (m.simple ? (done.size() + 1 == plan.size() ? "完成做菜" : "下一步")
            : s.waitOnly ? "确认等待完成" : "完成，下一步") + "  →";
    TextView forward = m.action(nav, button, true, () -> {
      if (completed) {
        if (following != null) jump(following);
        else if (!m.simple) { overview = true; filter = -1; show(); }
      }
      else if (timers.getOrDefault(s, 0L) > System.currentTimeMillis())
        m.theme.dialog(m).setTitle("计时未结束，确认提前完成？")
            .setNegativeButton("继续计时", null).setPositiveButton("确认完成", (d, n) -> complete(s)).show();
      else complete(s);
    });
    if (reviewEnd && m.simple) { forward.setEnabled(false); forward.setAlpha(.4f); }
    m.grow(forward);
    forward.setBackground(m.theme.ripple(m.theme.accent, m.dp(14), 0, 0));
    forward.setTextColor(m.theme.onAccent);
    int fwdSp = 15;
    forward.setMinHeight(m.dp(48));
    forward.setSingleLine();
    forward.setTextSize(fwdSp);
    forward.setAutoSizeTextTypeUniformWithConfiguration(13, fwdSp, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
    forward.setTypeface(Typeface.DEFAULT_BOLD);
  }

  private void complete(Step s) {
    cancelAlarm(s);
    timers.remove(s);
    pausedTimers.remove(s);
    timerTotals.remove(s);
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
            timerTotals.remove(s);
            if (current == s) current = dish.get(index);
          }
          edited();
        });
      }).show();
    });
    more.setMinWidth(m.dp(48));
    more.setMinHeight(m.dp(48));
    m.pad(more, 0, 0);
    more.setBackground(m.theme.ripple(Color.TRANSPARENT, m.dp(24), 0, 0));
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
    TextView cheer = m.label(card, mealLabel.isEmpty() ? "✦  全部完成，开饭啦！" : "✦  " + mealLabel + "完成，开饭啦！", 24, m.theme.accent);
    cheer.setGravity(Gravity.CENTER);
    cheer.setScaleX(.86f);
    cheer.setScaleY(.86f);
    cheer.animate().scaleX(1).scaleY(1).setDuration(420)
        .setInterpolator(new android.view.animation.OvershootInterpolator()).start();
    if (!mealNote.isEmpty()) {
      TextView note = m.label(card, mealNote, Theme.BODY_SP, m.theme.muted);
      note.setGravity(Gravity.CENTER);
      m.pad(note, 0, 4);
    }
    if (!m.simple) m.label(card, "实际用时 " + clock(Math.max(0, finished - started) / 1000) + "（分:秒）", 17, m.theme.ink);
    for (int i = 0; i < names.size(); i++) {
      LinearLayout row = m.box(card, true);
      m.pad(row, 0, 3);
      TextView dishLabel = m.label(row, "✓  " + names.get(i), 18, m.theme.ink);
      m.grow(dishLabel);
      dishLabel.setSingleLine();
      dishLabel.setEllipsize(TextUtils.TruncateAt.END);
      Recipe r = ownerRecipe(i);
      if (!m.simple && r != null) {
        String k = itemKey(i), dishName = names.get(i);
        TextView btn = m.action(row, r.note(k).isEmpty() ? "记复盘" : "编辑复盘", false, () -> m.noteDialog(r, k, dishName, this::show));
        btn.setTextSize(13); btn.setMinHeight(m.dp(34)); m.pad(btn, 12, 4);
      }
    }
    m.gap(body, 14);
    if (!m.simple && current != null) {
      m.action(body, "撤销完成 · " + title(current), false, () -> {
        done.remove(current);
        finished = 0;
        completionNotified = false;
        jump(current);
      });
      m.gap(body, 10);
    }
    if (!m.simple && onSaveSet != null) {
      m.action(body, "收藏为套餐", false, onSaveSet);
      m.gap(body, 10);
    }
    m.action(body, "重新开始", true, () -> { reset(); show(); });
    m.gap(body, 10);
    m.action(body, backLabel(), false, exitAction());
    m.gap(body, 12);
  }
}
