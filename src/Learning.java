package cn.family.cookbook;

import java.util.*;
import java.util.regex.Pattern;
import org.json.*;

// 每道菜的食材、步骤各保留最近一次主动提交的纠错。只从本次编辑的差异生成建议。
final class Learning {
  final boolean food;
  final String title;
  final boolean manual;
  final List<String[]> before, after;
  final int[] positions;
  final Import.Detail confirmed;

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
    final Map<String[], Integer> origin = new IdentityHashMap<>();

    void start(List<String[]> rows, boolean manual) {
      this.manual = manual;
      before = new ArrayList<>(rows);
      origin.clear();
      for (int i = 0; i < rows.size(); i++) origin.put(rows.get(i), i);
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
    if (confirmed != null) return "原人数 · " + confirmed.portion + "\n食材\n" + display(confirmed.foods)
        + "\n\n步骤\n" + display(confirmed.steps);
    return (manual ? "修改前" : "自动识别") + "\n" + display(before) + "\n\n纠错后\n" + display(after);
  }

  JSONObject json() throws JSONException {
    if (confirmed != null) return new JSONObject().put("title", title).put("portion", confirmed.portion)
        .put("foods", rows(confirmed.foods)).put("steps", rows(confirmed.steps));
    return new JSONObject().put("title", title).put("manual", manual).put("before", rows(before))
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

  private void contribute(Map<List<String>, Hint> matches, String source) {
    for (int i = 0; i < positions.length; i++) {
      String[] old = before.get(i), next = positions[i] < 0 ? null : after.get(positions[i]);
      String from = old[1], to = next == null ? "" : next[1];
      if (from.isEmpty() || from.equals(to)) continue;
      if (next == null) {
        if (!food || !old[0].isEmpty()) continue;
      } else if (to.isEmpty() || !old[0].equals(next[0]) || PARAM.matcher(from).find() || PARAM.matcher(to).find()) continue;
      List<String> key = matchKey(food, old);
      Hint hint = matches.get(key);
      if (hint == null) matches.put(key, hint = new Hint(food, old, to, title));
      if (!hint.to.equals(to)) hint.conflict = true;
      hint.sources.add(source);
    }
  }

  static List<Hint> suggest(List<Recipe> book, Recipe target, String key, Import.Detail detail) {
    Map<List<String>, Hint> matches = new HashMap<>();
    String own = source(target);
    for (Recipe r : book) {
      if (r.lessons.isEmpty() || r.dir.equals(target.dir)) continue;
      String source = source(r);
      if (own.equals(source)) continue;
      for (Learning sample : r.lessons.values()) if (sample.confirmed == null) sample.contribute(matches, source);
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
