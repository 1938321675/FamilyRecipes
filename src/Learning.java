package cn.family.cookbook;

import java.util.*;
import java.util.regex.Pattern;
import org.json.*;

// 每次主动提交独立保存；历史顺序以菜谱内的数组为准。
final class Learning {
  final boolean food;
  final String title;
  final boolean manual;
  final List<String[]> before, after;
  final int[] positions;
  final Import.Detail confirmed;
  String dish = "", body;
  List<String> pages = Collections.emptyList();

  Learning input(String key, String text, List<String> readings) {
    dish = key;
    body = text;
    pages = readings;
    return this;
  }

  // 只比较仍有效的提交。确认正确隔开两轮纠错，同一错误有新改法后允许再次改回。
  boolean duplicate(List<Learning> history) {
    List<Learning> recent = new ArrayList<>();
    for (int i = history.size() - 1; i >= 0; i--) {
      Learning old = history.get(i);
      if (!dish.equals(old.dish)) continue;
      boolean sameInput = old.body == null || body.equals(old.body) && pages.equals(old.pages);
      if (confirmed != null) return sameInput && sameConfirmation(old);
      if (old.confirmed != null) break;
      if (food != old.food) continue;
      recent.add(old);
      if (sameInput && title.equals(old.title) && manual == old.manual && Arrays.equals(positions, old.positions)
          && Arrays.deepEquals(before.toArray(), old.before.toArray()) && Arrays.deepEquals(after.toArray(), old.after.toArray())) {
        Map<List<String>, Hint> latest = effective(recent), edits = changes(after);
        for (List<String> key : edits.keySet()) {
          Hint newer = latest.get(key), prior = edits.get(key);
          if (newer != null && (!newer.to.equals(prior.to) || newer.conflict != prior.conflict)) return false;
        }
        return true;
      }
    }
    return false;
  }

  private Learning(String title, Import.Detail snapshot) {
    this.title = title;
    confirmed = snapshot;
    food = manual = false;
    before = after = Collections.emptyList();
    positions = new int[0];
  }

  // 详情的人数换算会改写行数组，确认只保留换算前的自动结果。
  static Learning confirmation(String title, Import.Detail detail) {
    if (detail.manualFoods || detail.manualSteps || detail.foods.isEmpty() && detail.steps.isEmpty()) return null;
    Import.Detail snapshot = new Import.Detail();
    snapshot.foods = apply(detail.foods, Collections.emptyMap());
    snapshot.steps = apply(detail.steps, Collections.emptyMap());
    snapshot.portion = detail.portion;
    return new Learning(title, snapshot);
  }

  boolean sameConfirmation(Learning old) {
    return old != null && old.confirmed != null && title.equals(old.title)
        && confirmed.portion.equals(old.confirmed.portion)
        && Arrays.deepEquals(confirmed.foods.toArray(), old.confirmed.foods.toArray())
        && Arrays.deepEquals(confirmed.steps.toArray(), old.confirmed.steps.toArray());
  }

  Learning(boolean food, String title, boolean manual, List<String[]> before, List<String[]> after, int[] positions) {
    confirmed = null;
    this.food = food;
    this.title = title;
    this.manual = manual;
    this.before = before;
    this.after = after;
    this.positions = positions;
  }

  // 编辑器用新数组替换行。跟踪行的原始位置，避免把调序、增删猜成改名。
  static final class Draft {
    List<String[]> before;
    boolean manual;
    String body;
    List<String> pages;
    final Map<String[], Integer> origin = new IdentityHashMap<>();

    void start(List<String[]> rows, boolean manual) {
      this.manual = manual;
      before = new ArrayList<>(rows);
      origin.clear();
      for (int i = 0; i < rows.size(); i++) origin.put(rows.get(i), i);
    }

    void append(List<Learning> history, String key, boolean food, String title, List<String[]> rows) {
      Learning sample = sample(food, title, rows);
      if (sample != null && !sample.input(key, body, pages).duplicate(history)) history.add(sample);
    }

    Learning sample(boolean food, String title, List<String[]> rows) {
      if (rows == null || before == null || Arrays.deepEquals(before.toArray(), rows.toArray())) return null;
      int[] positions = new int[before.size()];
      Arrays.fill(positions, -1);
      for (int i = 0; i < rows.size(); i++) {
        Integer old = origin.get(rows.get(i));
        if (old != null) positions[old] = i;
      }
      return new Learning(food, title, manual, before, rows, positions);
    }
  }

  private static JSONArray rows(List<String[]> values) {
    JSONArray rows = new JSONArray();
    for (String[] row : values) rows.put(new JSONArray(Arrays.asList(row)));
    return rows;
  }

  static Learning readConfirmation(JSONObject data) throws JSONException {
    Import.Detail result = new Import.Detail();
    result.foods = rows(data.getJSONArray("foods"), 3);
    result.steps = rows(data.getJSONArray("steps"), 2);
    result.portion = data.optString("portion");
    if (result.foods.isEmpty() && result.steps.isEmpty()) throw new JSONException("空确认结果");
    return new Learning(data.getString("title"), result);
  }

  String description() {
    return resultText() + (body == null ? "\n\n旧样本 · 无原文快照" : "\n\n识别时正文\n" + body
        + (pages.isEmpty() ? "" : "\n\n图片文字\n" + String.join("\n\n", pages)));
  }

  private String resultText() {
    if (confirmed != null) return "原人数 · " + confirmed.portion + "\n食材\n" + display(confirmed.foods)
        + "\n\n步骤\n" + display(confirmed.steps);
    return (manual ? "修改前" : "自动识别") + "\n" + display(before) + "\n\n纠错后\n" + display(after);
  }

  JSONObject json() throws JSONException {
    JSONObject data = new JSONObject().put("title", title)
        .put("type", confirmed != null ? "correct" : food ? "food_correction" : "step_correction");
    if (body != null) data.put("input", new JSONObject().put("body", body).put("pages", new JSONArray(pages)));
    else data.put("legacy", true);
    if (confirmed != null) return data.put("portion", confirmed.portion)
        .put("foods", rows(confirmed.foods)).put("steps", rows(confirmed.steps));
    return data.put("manual", manual).put("before", rows(before))
        .put("after", rows(after)).put("positions", new JSONArray(positions));
  }

  private static List<String[]> rows(JSONArray data, int width) throws JSONException {
    List<String[]> rows = new ArrayList<>();
    for (int i = 0; i < data.length(); i++) {
      JSONArray row = data.getJSONArray(i);
      String[] values = new String[width];
      for (int j = 0; j < width; j++) values[j] = row.getString(j);
      rows.add(values);
    }
    return rows;
  }

  static Learning read(boolean food, JSONObject data) throws JSONException {
    int width = food ? 3 : 2;
    List<String[]> before = rows(data.getJSONArray("before"), width), after = rows(data.getJSONArray("after"), width);
    JSONArray links = data.getJSONArray("positions");
    int[] positions = new int[before.size()];
    BitSet linked = new BitSet(after.size());
    for (int i = 0; i < positions.length; i++) {
      int index = positions[i] = links.getInt(i);
      if (index == -1) continue;
      if (index < 0 || index >= after.size() || linked.get(index)) throw new JSONException("无效的纠错行");
      linked.set(index);
    }
    return new Learning(food, data.getString("title"), data.optBoolean("manual"), before, after, positions);
  }

  static Learning read(JSONObject data) throws JSONException {
    String type = data.getString("type");
    Learning sample;
    switch (type) {
      case "correct": sample = readConfirmation(data); break;
      case "food_correction": sample = read(true, data); break;
      case "step_correction": sample = read(false, data); break;
      default: throw new JSONException("无效的学习类型");
    }
    sample.dish = data.getString("dish");
    if (!data.optBoolean("legacy")) {
      JSONObject input = data.getJSONObject("input");
      sample.body = input.getString("body");
      JSONArray pages = input.getJSONArray("pages");
      sample.pages = new ArrayList<>();
      for (int i = 0; i < pages.length(); i++) sample.pages.add(pages.getString(i));
    }
    return sample;
  }

  static String source(Recipe r) {
    if (!r.id.isEmpty()) return "id:" + r.id;
    if (!r.url.isEmpty()) return "url:" + r.url.split("[?#]", 2)[0];
    String text = r.text.trim();
    if (text.isEmpty()) text = r.photoText();
    return text.isEmpty() ? "dir:" + r.dir.getName() : "text:" + text;
  }

  static String display(List<String[]> rows) {
    StringBuilder s = new StringBuilder();
    for (String[] row : rows) s.append(String.join(" ", row).trim()).append('\n');
    return rows.isEmpty() ? "（空）" : s.toString().trim();
  }

  String summary() {
    int deleted = 0, edited = 0;
    for (int i = 0; i < positions.length; i++) {
      if (positions[i] < 0) deleted++;
      else if (!Arrays.equals(before.get(i), after.get(positions[i]))) edited++;
    }
    int added = after.size() - before.size() + deleted;
    if (deleted == 0 && added == 0 && edited == 0) return "调整顺序";
    return "修改 " + edited + " · 删除 " + deleted + " · 新增 " + added;
  }

  // 只建议文字纠错，不迁移数量、时温或火候。步骤要求整行（含小标题）一致。
  private static final Pattern PARAM = Pattern.compile("[0-9０-９零〇一二两三四五六七八九十百千万半几℃℉°度秒分时克斤勺升杯碗火]|适量|少许|过夜|片刻|高温|低温");

  static final class Hint {
    final boolean food;
    final String heading, from, to, title;
    final Set<String> sources = new HashSet<>();
    boolean conflict;
    final Set<Integer> indices = new HashSet<>();

    Hint(boolean food, String[] row, String to, String title) {
      this.food = food;
      heading = food ? "" : row[0];
      from = row[1];
      this.to = to;
      this.title = title;
    }

    String label() {
      return (food ? "食材：" : "步骤：" + (heading.isEmpty() ? "" : heading + " · "))
          + from + " → " + (to.isEmpty() ? "删除" : to);
    }
    String id(String key) {
      return (food ? "food:" : "step:") + key.length() + ":" + key + heading.length() + ":" + heading
          + from.length() + ":" + from + to;
    }
  }

  private static List<String> matchKey(boolean food, String[] row) {
    return Arrays.asList(food ? "食材" : "步骤", food ? "" : row[0], row[1]);
  }

  // 同菜同类从新往旧回推。仅当下一次从手动结果继续、整表完全衔接时，才沿行号追到最终值。
  private static Map<List<String>, Hint> effective(List<Learning> recent) {
    Map<List<String>, Hint> latest = new HashMap<>();
    Learning newer = null;
    List<String[]> resolved = null;
    for (Learning sample : recent) {
      List<String[]> end = newer != null && newer.manual
          && Arrays.deepEquals(sample.after.toArray(), newer.before.toArray()) ? resolved : sample.after;
      sample.changes(end).forEach(latest::putIfAbsent);
      resolved = new ArrayList<>(sample.positions.length);
      for (int index : sample.positions) resolved.add(index < 0 ? null : end.get(index));
      newer = sample;
    }
    return latest;
  }

  private Map<List<String>, Hint> changes(List<String[]> end) {
    Map<List<String>, Hint> matches = new HashMap<>();
    for (int i = 0; i < positions.length; i++) {
      String[] old = before.get(i);
      int index = positions[i];
      String from = old[1];
      if (from.isEmpty() || index >= 0 && from.equals(after.get(index)[1])) continue;
      String[] next = index < 0 ? null : end.get(index);
      String to = next == null ? "" : next[1];
      // 新改法即使不能安全套用，也不能让同一错误的旧建议继续生效。
      boolean safe = next == null ? food && old[0].isEmpty()
          : !to.isEmpty() && old[0].equals(next[0]) && !PARAM.matcher(from).find() && !PARAM.matcher(to).find();
      List<String> key = matchKey(food, old);
      Hint hint = matches.get(key);
      if (hint == null) matches.put(key, hint = new Hint(food, old, to, title));
      if (!safe || from.equals(to) || !hint.to.equals(to)) hint.conflict = true;
    }
    return matches;
  }

  private static void contribute(List<Learning> history, Map<List<String>, Hint> matches, String source) {
    for (boolean food : new boolean[] {true, false}) {
      Map<String, List<Learning>> byDish = new HashMap<>();
      for (Learning sample : history) {
        if (sample.confirmed != null) byDish.remove(sample.dish);
        else if (sample.food == food) byDish.computeIfAbsent(sample.dish, k -> new ArrayList<>()).add(sample);
      }
      for (List<Learning> dish : byDish.values()) {
        Collections.reverse(dish);
        effective(dish).forEach((key, h) -> {
          Hint vote = matches.computeIfAbsent(key, k -> h);
          if (h.conflict || !vote.to.equals(h.to)) vote.conflict = true;
          vote.sources.add(source);
        });
      }
    }
  }

  static List<Hint> suggest(List<Recipe> book, Recipe target, String key, Import.Detail detail) {
    Map<List<String>, Hint> matches = new HashMap<>();
    String own = source(target);
    for (Recipe r : book) {
      if (r.lessons.isEmpty() || r.dir.equals(target.dir)) continue;
      String source = source(r);
      if (own.equals(source)) continue;
      contribute(r.lessons, matches, source);
    }
    List<Hint> result = new ArrayList<>();
    if (matches.isEmpty()) return result;
    for (boolean food : new boolean[] {true, false}) {
      if (food ? detail.manualFoods : detail.manualSteps) continue;
      List<String[]> rows = food ? detail.foods : detail.steps;
      for (int i = 0; i < rows.size(); i++) {
        String[] row = rows.get(i);
        Hint h = matches.get(matchKey(food, row));
        if (h == null || h.conflict || h.to.isEmpty() && !row[0].isEmpty() || target.decisions.containsKey(h.id(key))) continue;
        if (h.indices.isEmpty()) result.add(h);
        h.indices.add(i);
      }
    }
    return result;
  }

  static List<String[]> apply(List<String[]> rows, Map<Integer, String> changes) {
    List<String[]> result = new ArrayList<>();
    for (int i = 0; i < rows.size(); i++) {
      String[] row = rows.get(i);
      String to = changes.get(i);
      if (to != null && to.isEmpty()) continue;
      String[] copy = row.clone();
      if (to != null) copy[1] = to;
      result.add(copy);
    }
    return result;
  }
}
