package cn.family.cookbook;

import java.util.*;
import org.json.*;

// 与 trainer.mjs 共用格式：0 为确认食材，1 为误提，-1 表示同源冲突。
final class FoodModel {
  private static final String FORMAT = "recipe-food-v1";
  static final String PKG_FORMAT = "recipe-model-v1";
  static final int MAX_FOOD = 2 * 1024 * 1024, MAX_PKG = 4 * 1024 * 1024, MAX_RULES = 2000, MAX_FIELD = 1024;

  private static void update(Map<String, Integer> labels, Learning sample) {
    if (sample.tip) return;
    if (sample.confirmed != null) {
      labels.clear();
      for (String[] row : sample.confirmed.foods) {
        String name = row[1].trim();
        if (!name.isEmpty()) labels.put(name, 0);
      }
    } else if (sample.food) {
      // 不从手动表、整表清空或全量改写推断误提；保留或改名旧行时，顺手补录漏提仍记录被删旧项为负例。
      Set<String> kept = new HashSet<>();
      for (String[] row : sample.after) {
        String name = row[1].trim();
        kept.add(name);
        if (Integer.valueOf(1).equals(labels.get(name))) labels.remove(name);
      }
      int linked = 0;
      for (int i : sample.positions) if (i >= 0) linked++;
      for (int i = 0; i < sample.positions.length; i++) {
        String name = sample.before.get(i)[1].trim();
        if (name.isEmpty() || kept.contains(name)) continue;
        labels.remove(name);
        if (!sample.manual && sample.positions[i] == -1 && linked > 0)
          labels.put(name, 1);
      }
    }
  }

  private static Set<String> features(String name) {
    Set<String> keys = new HashSet<>();
    keys.add("l" + Math.min(name.codePointCount(0, name.length()), 12));
    keys.add("p" + name.codePointAt(0));
    keys.add("s" + name.codePointBefore(name.length()));
    int prev = -1;
    for (int i = 0; i < name.length();) {
      int c = name.codePointAt(i);
      keys.add("c" + c);
      if (prev >= 0) keys.add("b" + prev + "_" + c);
      prev = c;
      i += Character.charCount(c);
    }
    return keys;
  }

  // 等先验朴素贝叶斯：拉普拉斯平滑类条件对数似然比（万分之一单位），字符与 2-gram 至少出现 2 次才入表。
  private static JSONObject fit(List<Map<String, Integer>> groups) throws Exception {
    Map<String, int[]> counts = new HashMap<>();
    int[] total = new int[2];
    for (Map<String, Integer> g : groups) for (Map.Entry<String, Integer> e : g.entrySet()) {
      int y = e.getValue();
      total[y]++;
      for (String k : features(e.getKey())) counts.computeIfAbsent(k, key -> new int[2])[y]++;
    }
    JSONObject weights = new JSONObject();
    for (Map.Entry<String, int[]> e : counts.entrySet()) {
      String k = e.getKey();
      int[] c = e.getValue();
      if ((k.charAt(0) == 'c' || k.charAt(0) == 'b') && c[0] + c[1] < 2) continue;
      long w = Math.round(10000 * Math.log(((c[1] + 1.0) / (total[1] + 2.0)) / ((c[0] + 1.0) / (total[0] + 2.0))));
      if (w != 0) weights.put(k, w);
    }
    return weights;
  }

  static double score(JSONObject model, String name) {
    JSONObject weights = model == null ? null : model.optJSONObject("weights");
    if (weights == null || name == null || name.trim().isEmpty()) return 0;
    double sum = 0;
    for (String k : features(name.trim())) sum += weights.optInt(k);
    return 1 / (1 + Math.exp(-sum / 10000));
  }

  private static Object validateSplit(List<Map<String, Integer>> groups, int positive, int negative) throws Exception {
    // 优先留出一个混合来源，否则各留一个纯来源；同类候选取最小组。
    int[] smallest = {-1, -1, -1, -1};
    for (int i = 0; i < groups.size(); i++) {
      Map<String, Integer> g = groups.get(i);
      int mask = 0;
      for (int y : g.values()) mask |= 1 << y;
      if (smallest[mask] < 0 || g.size() < groups.get(smallest[mask]).size()) smallest[mask] = i;
    }
    for (List<Integer> test : Arrays.asList(Arrays.asList(smallest[3]), Arrays.asList(smallest[1], smallest[2]))) {
      if (test.contains(-1) || groups.size() - test.size() < 2) continue;
      int[] left = {positive, negative};
      for (int i : test) for (int y : groups.get(i).values()) left[y]--;
      if (Math.min(left[0], left[1]) < 3) continue;
      List<Map<String, Integer>> train = new ArrayList<>();
      for (int i = 0; i < groups.size(); i++) if (!test.contains(i)) train.add(groups.get(i));
      JSONObject model = new JSONObject().put("weights", fit(train));
      JSONObject matrix = new JSONObject().put("tp", 0).put("fp", 0).put("tn", 0).put("fn", 0);
      for (int i : test) for (Map.Entry<String, Integer> e : groups.get(i).entrySet()) {
        boolean bad = e.getValue() == 1;
        String k = score(model, e.getKey()) >= 0.8 ? (bad ? "tp" : "fp") : (bad ? "fn" : "tn");
        matrix.put(k, matrix.getInt(k) + 1);
      }
      return matrix;
    }
    return JSONObject.NULL;
  }

  static JSONObject train(List<Recipe> book) throws Exception {
    Map<String, Map<String, Integer>> sources = new LinkedHashMap<>();
    for (Recipe r : book) {
      if (r.lessons.isEmpty() || r.isTip()) continue;
      Map<String, Integer> source = sources.computeIfAbsent(Learning.source(r), k -> new HashMap<>());
      Map<String, Map<String, Integer>> dishes = new HashMap<>();
      for (Learning s : r.lessons) update(dishes.computeIfAbsent(s.dish, k -> new HashMap<>()), s);
      for (Map<String, Integer> dish : dishes.values()) dish.forEach((name, y) ->
          source.merge(name, y, (a, b) -> a.equals(b) ? a : -1));
    }
    List<Map<String, Integer>> groups = new ArrayList<>();
    int[] total = new int[2];
    for (Map<String, Integer> g : sources.values()) {
      g.values().removeIf(y -> y < 0);
      for (int y : g.values()) total[y]++;
      if (!g.isEmpty()) groups.add(g);
    }
    JSONObject model = new JSONObject().put("format", FORMAT).put("positive", total[0]).put("negative", total[1])
        .put("groups", groups.size()).put("validation", JSONObject.NULL);
    if (total[0] < 3 || total[1] < 3 || groups.size() < 2)
      return model.put("error", "至少需要 3 条确认食材、3 条误提和 2 个有效来源");
    JSONObject weights = fit(groups);
    if (weights.length() == 0) return model.put("error", "两类样本没有可区分的特征");
    return model.put("weights", weights).put("validation", validateSplit(groups, total[0], total[1]));
  }

  private static void check(boolean valid) {
    if (!valid) throw new IllegalArgumentException("食材模型格式或数值无效");
  }

  private static int integer(JSONObject o, String key, int min, int max) {
    Object value = o.opt(key);
    check(value instanceof Number);
    double n = ((Number) value).doubleValue();
    check(n >= min && n <= max && n == (int) n);
    return (int) n;
  }

  private static boolean validCode(String s, int min, int max) {
    try {
      int code = Integer.parseInt(s);
      return s.equals(Integer.toString(code)) && code >= min && code <= max;
    } catch (NumberFormatException e) { return false; }
  }

  private static boolean validFeatureKey(String k) {
    if (k == null || k.length() < 2 || k.length() > 16) return false;
    char head = k.charAt(0);
    if (head == 'b') {
      int sep = k.indexOf('_', 1);
      return sep > 1 && sep < k.length() - 1
          && validCode(k.substring(1, sep), 0, Character.MAX_CODE_POINT)
          && validCode(k.substring(sep + 1), 0, Character.MAX_CODE_POINT);
    }
    return k.length() <= 8 && "lcps".indexOf(head) >= 0
        && validCode(k.substring(1), head == 'l' ? 1 : 0, head == 'l' ? 12 : Character.MAX_CODE_POINT);
  }

  static void validate(JSONObject model) throws Exception {
    check(model != null && model.length() == 6 && FORMAT.equals(model.opt("format")) && model.has("validation"));
    int p = integer(model, "positive", 3, 10000000), n = integer(model, "negative", 3, 10000000);
    int groups = integer(model, "groups", 2, p + n);
    if (!model.isNull("validation")) {
      JSONObject v = model.getJSONObject("validation");
      int bad = integer(v, "tp", 0, n) + integer(v, "fn", 0, n);
      int good = integer(v, "fp", 0, p) + integer(v, "tn", 0, p);
      check(v.length() == 4 && groups >= 3 && bad > 0 && bad <= n - 3 && good > 0 && good <= p - 3);
    }
    JSONObject weights = model.getJSONObject("weights");
    check(weights.length() > 0 && weights.length() <= 30000);
    int limit = (int) Math.round(10000 * Math.log(2.0 + Math.max(p, n)));
    for (Iterator<String> keys = weights.keys(); keys.hasNext();) {
      String k = keys.next();
      check(validFeatureKey(k));
      check(integer(weights, k, -limit, limit) != 0);
    }
  }

  private static String field(JSONObject o, String key) {
    Object v = o.opt(key);
    if (!(v instanceof String)) throw new IllegalArgumentException("规则字段格式无效");
    String s = (String) v;
    if (s.length() > MAX_FIELD) throw new IllegalArgumentException("规则字段超过 1024 字符");
    return s;
  }

  private static void checkKeys(JSONObject o, String msg, String... allowed) {
    Set<String> set = new HashSet<>(Arrays.asList(allowed));
    for (Iterator<String> it = o.keys(); it.hasNext();)
      if (!set.contains(it.next())) throw new IllegalArgumentException(msg);
  }

  static List<Learning.Rule> parseRules(JSONArray arr) {
    if (arr == null || arr.length() > MAX_RULES) throw new IllegalArgumentException("规则数量超过 2000 条或格式无效");
    List<Learning.Rule> out = new ArrayList<>(arr.length());
    for (int i = 0; i < arr.length(); i++) {
      JSONObject o = arr.optJSONObject(i);
      if (o == null) throw new IllegalArgumentException("规则项格式无效");
      checkKeys(o, "规则包含无效字段", "kind", "heading", "from", "toHeading", "to", "sources");
      String kind = field(o, "kind");
      boolean tip = "tip".equals(kind), food = "food".equals(kind);
      if (!tip && !food && !"step".equals(kind)) throw new IllegalArgumentException("不支持的规则类型");
      String heading = field(o, "heading"), from = field(o, "from");
      String toHeading = field(o, "toHeading"), to = field(o, "to");
      if (tip) {
        String h = heading.trim(), f = from.trim(), th = toHeading.trim(), t = to.trim();
        if ((h.isEmpty() && f.isEmpty()) || (th.isEmpty() && t.isEmpty()) || (h.equals(th) && f.equals(t)))
          throw new IllegalArgumentException("技巧规则须为有效的非空替换");
      } else if (food) {
        if (from.isEmpty() || to.isEmpty() || from.equals(to) || !heading.isEmpty() || !toHeading.isEmpty()
            || Learning.hasParam(from) || Learning.hasParam(to))
          throw new IllegalArgumentException("食材规则不合法（标题须为空、禁含数值火候且非空）");
      } else if (from.isEmpty() || to.isEmpty() || from.equals(to) || !heading.equals(toHeading)
          || Learning.hasParam(from) || Learning.hasParam(to)) {
        throw new IllegalArgumentException("步骤规则不合法（标题不可改、禁含数值火候且非空）");
      }
      List<String> sources = new ArrayList<>();
      if (o.has("sources") && !o.isNull("sources")) {
        JSONArray srcArr = o.optJSONArray("sources");
        if (srcArr == null) throw new IllegalArgumentException("规则来源格式无效");
        Set<String> seen = new HashSet<>();
        for (int j = 0; j < srcArr.length(); j++) {
          Object sv = srcArr.opt(j);
          if (!(sv instanceof String) || !((String) sv).matches("[0-9a-f]{64}") || !seen.add((String) sv))
            throw new IllegalArgumentException("规则来源须为去重的 64 位小写 hex");
          sources.add((String) sv);
        }
      }
      out.add(new Learning.Rule(food, tip, heading, from, toHeading, to, sources));
    }
    return out;
  }

  static JSONObject validatePackage(JSONObject pkg) throws Exception {
    if (pkg == null || !PKG_FORMAT.equals(pkg.opt("format"))) throw new IllegalArgumentException("统一模型包格式标识无效");
    checkKeys(pkg, "统一模型包包含无效字段", "format", "version", "food", "rules");
    Object ver = pkg.opt("version");
    if (!(ver instanceof Integer || ver instanceof Long) || ((Number) ver).longValue() <= 0)
      throw new IllegalArgumentException("统一模型包版本号须为正整数时间戳");
    JSONObject saved = new JSONObject().put("format", PKG_FORMAT).put("version", ((Number) ver).longValue());
    if (pkg.has("food") && !pkg.isNull("food")) {
      JSONObject food = pkg.optJSONObject("food");
      if (food == null || food.toString().getBytes("UTF-8").length > MAX_FOOD)
        throw new IllegalArgumentException("包内食材模型无效或超过 2 MB");
      validate(food);
      saved.put("model", food);
    }
    JSONArray rules = pkg.optJSONArray("rules");
    parseRules(rules);
    if (!saved.has("model") && rules.length() == 0)
      throw new IllegalArgumentException("模型包不包含食材模型或纠错规则");
    saved.put("rules", rules);
    return saved;
  }
}
