package cn.family.cookbook;

import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

// 独立于 Android 的正式模型评估、包校验与安全推理；不改动手动行、用量火候、原图文及技巧。
final class OfficialModel {
  static final String FORMAT = "recipe-official-v1";
  static final String MANUAL_FORMAT = "recipe-official-manual-v1";
  static final String EVAL_FORMAT = "recipe-eval-v1";
  static final double FOOD_THRESHOLD = 0.95;
  static final double MANUAL_FOOD_THRESHOLD = 0.99;
  static final int MIN_FOOD_HITS = 5;
  static final int MIN_GOOD_FOODS = 5;
  static final double MIN_FOOD_PRECISION = 0.95;
  static final int MIN_RULE_SOURCES = 2;
  static final int MIN_RULE_HITS = 2;
  static final double MIN_RULE_PRECISION = 1.0;
  private static final int MAX_EVAL_ITEMS = 5000;

  final long version;
  final JSONObject json;

  private final boolean manual;
  private final double foodThreshold;
  private final JSONObject foodModel;
  private final Map<String, String> foodRules;
  private final Map<String, String> stepRules;
  private final Set<String> protectedFoods;
  private final int tipRules;

  private OfficialModel(long version, JSONObject json, boolean manual, double foodThreshold, JSONObject foodModel,
      Map<String, String> foodRules, Map<String, String> stepRules, int tipRules) {
    this.version = version;
    this.json = json;
    this.manual = manual;
    this.foodThreshold = foodThreshold;
    this.foodModel = foodModel;
    this.foodRules = foodRules;
    this.stepRules = stepRules;
    this.protectedFoods = new HashSet<>(foodRules.values());
    this.tipRules = tipRules;
  }

  boolean usable() {
    return foodModel != null || !foodRules.isEmpty() || !stepRules.isEmpty();
  }

  private static void check(boolean ok, String msg) {
    if (!ok) throw new IllegalArgumentException(msg);
  }

  private static void checkKeys(JSONObject o, String msg, String... allowed) {
    check(o != null, msg);
    Set<String> set = new HashSet<>(Arrays.asList(allowed));
    for (Iterator<String> it = o.keys(); it.hasNext();)
      check(set.contains(it.next()), msg);
  }

  private static String str(JSONObject o, String key, boolean allowEmpty) {
    Object v = o.opt(key);
    check(v instanceof String, "字段须为字符串：" + key);
    String s = (String) v;
    check(s.length() <= FoodModel.MAX_FIELD, "字段超过 1024 字符：" + key);
    check(allowEmpty || !s.trim().isEmpty(), "字段不能为空：" + key);
    return s;
  }

  private static long posLong(Object v, String msg) {
    check((v instanceof Integer || v instanceof Long) && ((Number) v).longValue() > 0, msg);
    return ((Number) v).longValue();
  }

  private static int intIn(JSONObject o, String key, int min, int max) {
    Object v = o.opt(key);
    check(v instanceof Integer || v instanceof Long, "字段须为整数：" + key);
    long n = ((Number) v).longValue();
    check(n >= min && n <= max, "整数超出范围：" + key);
    return (int) n;
  }

  private static double numIn(JSONObject o, String key, double min, double max) {
    Object v = o.opt(key);
    check(v instanceof Number && !(v instanceof Boolean), "字段须为数值：" + key);
    double n = ((Number) v).doubleValue();
    check(Double.isFinite(n) && n >= min && n <= max, "数值超出范围：" + key);
    return n;
  }

  private static boolean bool(JSONObject o, String key) {
    Object v = o.opt(key);
    check(v instanceof Boolean, "字段须为布尔值：" + key);
    return (Boolean) v;
  }

  private static String stepKey(String heading, String from) {
    return heading.length() + ":" + heading + from;
  }

  private static String ruleId(String kind, String heading, String from) {
    return kind + "\0" + heading + "\0" + from;
  }

  private static String fmtPct(int correct, int total) {
    return total == 0 ? "无数据" : String.format(Locale.CHINA, "%.1f%%", 100.0 * correct / total);
  }

  private static final class EvalItem {
    final String kind, heading, from, to;
    final boolean bad;
    EvalItem(String kind, String heading, String from, String to, boolean bad) {
      this.kind = kind; this.heading = heading; this.from = from; this.to = to; this.bad = bad;
    }
  }

  private static final class Candidate {
    final String kind, heading, from, toHeading, to;
    final Set<String> sources = new HashSet<>();
    boolean conflict;
    Candidate(String kind, String heading, String from, String toHeading, String to) {
      this.kind = kind; this.heading = heading; this.from = from; this.toHeading = toHeading; this.to = to;
    }
  }

  private static final class Stat {
    int correct, wrong, total, goodTotal;
    final Set<String> verifiedKeys = new HashSet<>();
    int coverage() { return correct + wrong; }
    boolean passed(int minHits, double minPrecision) {
      int cov = coverage();
      return cov >= minHits && (double) correct / cov >= minPrecision;
    }
    JSONObject toJson(boolean enabled, boolean withGood) throws JSONException {
      int cov = coverage();
      JSONObject o = new JSONObject().put("enabled", enabled).put("correct", correct).put("wrong", wrong)
          .put("precision", cov == 0 ? JSONObject.NULL : (double) correct / cov)
          .put("coverage", cov).put("total", total);
      if (withGood) o.put("goodTotal", goodTotal);
      return o;
    }
    String line(String label) {
      return label + "：正确 " + correct + " · 错误 " + wrong + " · 精度 "
          + fmtPct(correct, coverage()) + " · 覆盖 " + coverage() + "/" + total;
    }
  }

  static String validationHelp() {
    return "独立验证集格式（" + EVAL_FORMAT + "，须由人工从独立于训练的菜谱留出，不得复用训练样本或虚构）：\n"
        + "{\n"
        + "  \"format\": \"" + EVAL_FORMAT + "\",\n"
        + "  \"independent\": true,\n"
        + "  \"items\": [\n"
        + "    {\"kind\": \"food_label\", \"name\": \"点击关注\", \"bad\": true},\n"
        + "    {\"kind\": \"food_label\", \"name\": \"五花肉\", \"bad\": false},\n"
        + "    {\"kind\": \"food_replace\", \"from\": \"生抽酱\", \"to\": \"生抽\"},\n"
        + "    {\"kind\": \"step_replace\", \"heading\": \"腌制\", \"from\": \"翻少均匀\", \"to\": \"翻拌均匀\"}\n"
        + "  ]\n"
        + "}\n"
        + "说明：food_label 中 bad=true 为确系误提、false 为真食材（须至少含 " + MIN_GOOD_FOODS
        + " 个真食材保护样本）；replace 中 to==from 表示不应替换的保护项。";
  }

  private static List<EvalItem> parseValidation(JSONObject validation) {
    check(validation != null && EVAL_FORMAT.equals(validation.opt("format")), "验证集格式标识须为 " + EVAL_FORMAT);
    checkKeys(validation, "验证集包含无效字段", "format", "independent", "items");
    check(bool(validation, "independent"), "验证集须显式声明 independent=true（人为独立留出）");
    JSONArray arr = validation.optJSONArray("items");
    check(arr != null && arr.length() > 0 && arr.length() <= MAX_EVAL_ITEMS, "验证集 items 须为 1..5000 条");
    List<EvalItem> out = new ArrayList<>(arr.length());
    Set<String> seenFoodLabel = new HashSet<>(), seenReplace = new HashSet<>();
    for (int i = 0; i < arr.length(); i++) {
      JSONObject o = arr.optJSONObject(i);
      check(o != null, "验证项须为对象");
      String kind = str(o, "kind", false);
      if ("food_label".equals(kind)) {
        checkKeys(o, "food_label 验证项包含无效字段", "kind", "name", "bad");
        String name = str(o, "name", false).trim();
        check(!name.isEmpty() && seenFoodLabel.add(name), "food_label 名称为空或重复");
        out.add(new EvalItem(kind, "", name, "", bool(o, "bad")));
      } else if ("food_replace".equals(kind) || "step_replace".equals(kind)) {
        boolean isStep = "step_replace".equals(kind);
        if (isStep) checkKeys(o, "step_replace 验证项包含无效字段", "kind", "heading", "from", "to");
        else checkKeys(o, "food_replace 验证项包含无效字段", "kind", "from", "to");
        String heading = isStep ? str(o, "heading", true) : "";
        String from = str(o, "from", false), to = str(o, "to", false);
        check(!Learning.hasParam(from) && !Learning.hasParam(to), "替换验证项不得包含用量、时间或火候");
        check(seenReplace.add(ruleId(kind, heading, from)), "替换验证项存在重复键");
        out.add(new EvalItem(kind, heading, from, to, false));
      } else throw new IllegalArgumentException("不支持的验证项类型：" + kind);
    }
    return out;
  }

  private static Stat evalFood(JSONObject model, double threshold, List<EvalItem> items) {
    Stat s = new Stat();
    for (EvalItem it : items) {
      if (!"food_label".equals(it.kind)) continue;
      s.total++;
      if (!it.bad) s.goodTotal++;
      if (model != null && FoodModel.score(model, it.from) >= threshold) {
        if (it.bad) s.correct++; else s.wrong++;
      }
    }
    return s;
  }

  private static Stat evalReplace(Map<String, String> rules, boolean step, List<EvalItem> items) {
    String target = step ? "step_replace" : "food_replace";
    Stat s = new Stat();
    for (EvalItem it : items) {
      if (!target.equals(it.kind)) continue;
      s.total++;
      String key = step ? stepKey(it.heading, it.from) : it.from;
      String hit = rules.get(key);
      if (hit != null) {
        if (hit.equals(it.to)) { s.correct++; s.verifiedKeys.add(key); }
        else s.wrong++;
      }
    }
    return s;
  }

  private static void checkRuleContent(String kind, String heading, String from, String toHeading, String to) {
    if ("tip".equals(kind)) {
      String h = heading.trim(), f = from.trim(), th = toHeading.trim(), t = to.trim();
      check(!(h.isEmpty() && f.isEmpty()) && !(th.isEmpty() && t.isEmpty()) && !(h.equals(th) && f.equals(t)),
          "技巧规则须为有效的非空替换");
    } else if ("food".equals(kind)) {
      check(!from.isEmpty() && !to.isEmpty() && !from.equals(to) && heading.isEmpty() && toHeading.isEmpty()
          && !Learning.hasParam(from) && !Learning.hasParam(to), "食材规则不合法");
    } else if ("step".equals(kind)) {
      check(!from.isEmpty() && !to.isEmpty() && !from.equals(to) && heading.equals(toHeading)
          && !Learning.hasParam(from) && !Learning.hasParam(to), "步骤规则不合法");
    } else throw new IllegalArgumentException("不支持的规则类型：" + kind);
  }

  private static void verifyMetric(JSONObject m, String name, int minHits, double minPrecision, int minGood) {
    boolean isFood = minGood >= 0;
    if (isFood) checkKeys(m, "指标字段无效：" + name, "enabled", "correct", "wrong", "precision", "coverage", "total", "goodTotal");
    else checkKeys(m, "指标字段无效：" + name, "enabled", "correct", "wrong", "precision", "coverage", "total");
    boolean enabled = bool(m, "enabled");
    int correct = intIn(m, "correct", 0, MAX_EVAL_ITEMS), wrong = intIn(m, "wrong", 0, MAX_EVAL_ITEMS);
    int coverage = intIn(m, "coverage", 0, MAX_EVAL_ITEMS), total = intIn(m, "total", 0, MAX_EVAL_ITEMS);
    check(coverage == correct + wrong && total >= coverage, "指标计数不一致：" + name);
    int goodTotal = isFood ? intIn(m, "goodTotal", 0, total) : 0;
    if (isFood) check(goodTotal >= wrong && total - goodTotal >= correct, "真食材保护样本计数不一致：" + name);
    if (coverage == 0) check(m.has("precision") && m.isNull("precision"), "无命中时精度须为 null：" + name);
    else {
      double p = numIn(m, "precision", 0.0, 1.0);
      check(Math.abs(p - (double) correct / coverage) <= 1e-6, "精度与计数不一致：" + name);
    }
    if (enabled) {
      check(coverage >= minHits && (double) correct / coverage >= minPrecision, "启用状态未达到门槛：" + name);
      if (isFood) check(goodTotal >= minGood, "真食材保护样本不足：" + name);
    }
  }

  private static final class Saved {
    final JSONObject foodModel;
    final Map<String, Candidate> candidates;
    Saved(JSONObject foodModel, Map<String, Candidate> candidates) {
      this.foodModel = foodModel;
      this.candidates = candidates;
    }
  }

  private static Saved loadSaved(JSONObject saved, long version) throws Exception {
    check(saved != null && version > 0, "训练模型或版本号无效");
    JSONObject foodModel = null;
    JSONArray rawRules = new JSONArray();
    if (saved.has("rules") || FoodModel.PKG_FORMAT.equals(saved.opt("format"))) {
      Object v = saved.has("version") ? saved.opt("version") : Long.valueOf(version);
      JSONArray rules = saved.optJSONArray("rules");
      check(rules != null, "已保存模型的 rules 字段无效");
      JSONObject normalized = new JSONObject().put("format", FoodModel.PKG_FORMAT).put("version", v).put("rules", rules);
      if (saved.has("model") && !saved.isNull("model")) {
        foodModel = new JSONObject(saved.getJSONObject("model").toString());
        normalized.put("food", foodModel);
      }
      FoodModel.validatePackage(normalized);
      rawRules = rules;
    } else {
      foodModel = new JSONObject(saved.getJSONObject("model").toString());
      FoodModel.validate(foodModel);
    }

    Map<String, Candidate> candidates = new LinkedHashMap<>();
    for (int i = 0; i < rawRules.length(); i++) {
      JSONObject o = rawRules.getJSONObject(i);
      String kind = o.getString("kind"), h = o.getString("heading"), f = o.getString("from");
      String th = o.getString("toHeading"), t = o.getString("to");
      String id = ruleId(kind, h, f);
      Candidate c = candidates.get(id);
      if (c == null) candidates.put(id, c = new Candidate(kind, h, f, th, t));
      else if (!th.equals(c.toHeading) || !t.equals(c.to)) c.conflict = true;
      JSONArray srcs = o.optJSONArray("sources");
      if (srcs != null) for (int j = 0; j < srcs.length(); j++) c.sources.add(srcs.getString(j));
    }
    return new Saved(foodModel, candidates);
  }

  private static JSONObject ruleJson(Candidate c, boolean active) throws JSONException {
    return new JSONObject().put("kind", c.kind).put("heading", c.heading).put("from", c.from)
        .put("toHeading", c.toHeading).put("to", c.to).put("active", active);
  }

  static OfficialModel evaluate(JSONObject saved, JSONObject validation, long version) throws Exception {
    Saved s = loadSaved(saved, version);
    List<EvalItem> items = parseValidation(validation);
    JSONObject foodModel = s.foodModel;
    Map<String, Candidate> candidates = s.candidates;

    Map<String, String> eligibleFood = new HashMap<>(), eligibleStep = new HashMap<>();
    for (Candidate c : candidates.values()) {
      if (c.conflict || c.sources.size() < MIN_RULE_SOURCES) continue;
      if ("food".equals(c.kind)) eligibleFood.put(c.from, c.to);
      else if ("step".equals(c.kind)) eligibleStep.put(stepKey(c.heading, c.from), c.to);
    }

    Stat foodStat = evalFood(foodModel, FOOD_THRESHOLD, items);
    Stat foodRuleStat = evalReplace(eligibleFood, false, items);
    Stat stepRuleStat = evalReplace(eligibleStep, true, items);
    boolean passFood = foodModel != null && foodStat.goodTotal >= MIN_GOOD_FOODS
        && foodStat.passed(MIN_FOOD_HITS, MIN_FOOD_PRECISION);
    boolean passFoodRule = !eligibleFood.isEmpty() && foodRuleStat.passed(MIN_RULE_HITS, MIN_RULE_PRECISION);
    boolean passStepRule = !eligibleStep.isEmpty() && stepRuleStat.passed(MIN_RULE_HITS, MIN_RULE_PRECISION);

    // 仅保留并启用直接验证正确且类别过门槛的食材/步骤规则；技巧规则保留但不得自动启用。
    JSONArray outRules = new JSONArray();
    for (Candidate c : candidates.values()) {
      if ("tip".equals(c.kind)) {
        outRules.put(ruleJson(c, false));
        continue;
      }
      if (c.conflict || c.sources.size() < MIN_RULE_SOURCES) continue;
      boolean keep = ("food".equals(c.kind) && passFoodRule && foodRuleStat.verifiedKeys.contains(c.from))
          || ("step".equals(c.kind) && passStepRule && stepRuleStat.verifiedKeys.contains(stepKey(c.heading, c.from)));
      if (keep) outRules.put(ruleJson(c, true));
    }
    JSONObject gates = new JSONObject().put("foodThreshold", FOOD_THRESHOLD).put("minFoodHits", MIN_FOOD_HITS)
        .put("minGoodFoods", MIN_GOOD_FOODS).put("minFoodPrecision", MIN_FOOD_PRECISION)
        .put("minRuleSources", MIN_RULE_SOURCES).put("minRuleHits", MIN_RULE_HITS)
        .put("minRulePrecision", MIN_RULE_PRECISION);
    JSONObject metrics = new JSONObject().put("food", foodStat.toJson(passFood, true))
        .put("foodRule", foodRuleStat.toJson(passFoodRule, false))
        .put("stepRule", stepRuleStat.toJson(passStepRule, false));
    JSONObject pkg = new JSONObject().put("format", FORMAT).put("version", version)
        .put("gates", gates).put("rules", outRules).put("metrics", metrics);
    if (passFood) pkg.put("food", foodModel);
    return parse(pkg);
  }

  static OfficialModel promote(JSONObject saved, long version) throws Exception {
    Saved s = loadSaved(saved, version);
    JSONArray outRules = new JSONArray();
    for (Candidate c : s.candidates.values()) {
      if ("tip".equals(c.kind)) outRules.put(ruleJson(c, false));
      else if (!c.conflict && c.sources.size() >= MIN_RULE_SOURCES) outRules.put(ruleJson(c, true));
    }
    JSONObject gates = new JSONObject().put("foodThreshold", MANUAL_FOOD_THRESHOLD)
        .put("minRuleSources", MIN_RULE_SOURCES);
    JSONObject pkg = new JSONObject().put("format", MANUAL_FORMAT).put("version", version)
        .put("gates", gates).put("rules", outRules);
    if (s.foodModel != null) pkg.put("food", new JSONObject(s.foodModel.toString()).put("validation", JSONObject.NULL));
    return parse(pkg);
  }

  static OfficialModel parse(JSONObject pkg) throws Exception {
    Object fmt = pkg == null ? null : pkg.opt("format");
    boolean manual = MANUAL_FORMAT.equals(fmt);
    check(manual || FORMAT.equals(fmt), "正式模型包格式标识须为 " + FORMAT + " 或 " + MANUAL_FORMAT);
    check(pkg.toString().getBytes(StandardCharsets.UTF_8).length <= FoodModel.MAX_PKG, "正式模型包超过 4 MB 上限");
    if (manual) checkKeys(pkg, "手动发布模型包包含无效或冗余字段", "format", "version", "gates", "food", "rules");
    else checkKeys(pkg, "正式模型包包含无效或冗余字段", "format", "version", "gates", "food", "rules", "metrics");
    long ver = posLong(pkg.opt("version"), "正式模型包版本号须为正整数");
    JSONObject gates = pkg.optJSONObject("gates");
    double threshold;
    boolean foodOn, foodRuleOn, stepRuleOn;
    int maxFoodRules = FoodModel.MAX_RULES, maxStepRules = FoodModel.MAX_RULES;
    if (manual) {
      checkKeys(gates, "门槛配置包含无效字段", "foodThreshold", "minRuleSources");
      threshold = numIn(gates, "foodThreshold", MANUAL_FOOD_THRESHOLD, 1.0 - 1e-6);
      intIn(gates, "minRuleSources", MIN_RULE_SOURCES, 1000);
      foodOn = pkg.has("food") && !pkg.isNull("food");
      foodRuleOn = true;
      stepRuleOn = true;
    } else {
      checkKeys(gates, "门槛配置包含无效字段", "foodThreshold", "minFoodHits", "minGoodFoods", "minFoodPrecision",
          "minRuleSources", "minRuleHits", "minRulePrecision");
      threshold = numIn(gates, "foodThreshold", FOOD_THRESHOLD, 1.0 - 1e-6);
      int minFoodHits = intIn(gates, "minFoodHits", MIN_FOOD_HITS, MAX_EVAL_ITEMS);
      int minGoodFoods = intIn(gates, "minGoodFoods", MIN_GOOD_FOODS, MAX_EVAL_ITEMS);
      double minFoodPrec = numIn(gates, "minFoodPrecision", MIN_FOOD_PRECISION, 1.0);
      intIn(gates, "minRuleSources", MIN_RULE_SOURCES, 1000);
      int minRuleHits = intIn(gates, "minRuleHits", MIN_RULE_HITS, MAX_EVAL_ITEMS);
      double minRulePrec = numIn(gates, "minRulePrecision", MIN_RULE_PRECISION, 1.0);

      JSONObject metrics = pkg.optJSONObject("metrics");
      checkKeys(metrics, "指标集合包含无效字段", "food", "foodRule", "stepRule");
      JSONObject fm = metrics.optJSONObject("food"), fr = metrics.optJSONObject("foodRule"), sr = metrics.optJSONObject("stepRule");
      check(fm != null && fr != null && sr != null, "指标集合须包含 food、foodRule、stepRule");
      verifyMetric(fm, "food", minFoodHits, minFoodPrec, minGoodFoods);
      verifyMetric(fr, "foodRule", minRuleHits, minRulePrec, -1);
      verifyMetric(sr, "stepRule", minRuleHits, minRulePrec, -1);
      foodOn = fm.getBoolean("enabled");
      foodRuleOn = fr.getBoolean("enabled");
      stepRuleOn = sr.getBoolean("enabled");
      maxFoodRules = fr.getInt("correct");
      maxStepRules = sr.getInt("correct");
    }

    JSONObject foodModel = null;
    if (foodOn) {
      foodModel = pkg.optJSONObject("food");
      check(foodModel != null && foodModel.toString().getBytes(StandardCharsets.UTF_8).length <= FoodModel.MAX_FOOD,
          "正式包食材模型缺失或超过 2 MB");
      FoodModel.validate(foodModel);
      foodModel = new JSONObject(foodModel.toString());
    } else check(!pkg.has("food") || pkg.isNull("food"), "未通过验证时不得导出食材模型权重");

    JSONArray rules = pkg.optJSONArray("rules");
    check(rules != null && rules.length() <= FoodModel.MAX_RULES, "规则数量超过 2000 条或格式无效");
    Map<String, String> activeFood = new HashMap<>(), activeStep = new HashMap<>();
    int tips = 0;
    for (int i = 0; i < rules.length(); i++) {
      JSONObject o = rules.optJSONObject(i);
      checkKeys(o, "正式规则包含无效或冗余字段", "kind", "heading", "from", "toHeading", "to", "active");
      String kind = str(o, "kind", false), h = str(o, "heading", true), f = str(o, "from", true);
      String th = str(o, "toHeading", true), t = str(o, "to", true);
      boolean active = bool(o, "active");
      checkRuleContent(kind, h, f, th, t);
      if ("tip".equals(kind)) {
        check(!active, "技巧规则不得自动放行");
        tips++;
        continue;
      }
      boolean isFood = "food".equals(kind);
      check(active, "正式包不得包含未启用的食材或步骤规则：" + kind);
      check(isFood ? foodRuleOn : stepRuleOn, "存在未通过验证却启用的规则：" + kind);
      Map<String, String> act = isFood ? activeFood : activeStep;
      check(act.put(isFood ? f : stepKey(h, f), t) == null, "启用规则存在重复或冲突键");
    }
    if (!manual) check(activeFood.size() <= maxFoodRules && activeStep.size() <= maxStepRules,
        "启用规则数量超过直接验证通过条数");
    return new OfficialModel(ver, new JSONObject(pkg.toString()), manual, threshold, foodModel,
        activeFood, activeStep, tips);
  }

  void apply(Import.Detail d) {
    if (d == null) return;
    if (!d.manualFoods && !d.foods.isEmpty() && (!foodRules.isEmpty() || foodModel != null)) {
      List<String[]> nextRows = d.foods;
      if (!foodRules.isEmpty()) {
        nextRows = new ArrayList<>(d.foods.size());
        for (String[] row : d.foods) {
          if (row != null && row.length >= 2 && row[1] != null && !Learning.hasParam(row[1])) {
            String to = foodRules.get(row[1]);
            if (to != null && !to.isEmpty() && !Learning.hasParam(to)) {
              String[] copy = row.clone();
              copy[1] = to;
              row = copy;
            }
          }
          nextRows.add(row);
        }
      }
      if (foodModel != null) {
        List<String[]> kept = new ArrayList<>(nextRows.size());
        for (String[] row : nextRows) {
          String name = row != null && row.length >= 2 && row[1] != null ? row[1].trim() : "";
          boolean hasAmount = manual && row != null && row.length >= 3 && row[2] != null && !row[2].trim().isEmpty();
          if (!name.isEmpty() && !protectedFoods.contains(name) && !hasAmount
              && FoodModel.score(foodModel, name) >= foodThreshold) continue;
          kept.add(row);
        }
        if (!kept.isEmpty() && kept.size() < nextRows.size()) nextRows = kept;
      }
      d.foods = nextRows;
    }
    if (!d.manualSteps && !d.steps.isEmpty() && !stepRules.isEmpty()) {
      List<String[]> nextSteps = new ArrayList<>(d.steps.size());
      for (String[] row : d.steps) {
        if (row != null && row.length >= 2 && row[0] != null && row[1] != null && !Learning.hasParam(row[1])) {
          String to = stepRules.get(stepKey(row[0], row[1]));
          if (to != null && !to.isEmpty() && !Learning.hasParam(to)) {
            String[] copy = row.clone();
            copy[1] = to;
            row = copy;
          }
        }
        nextSteps.add(row);
      }
      d.steps = nextSteps;
    }
  }

  String report(JSONObject validation) throws Exception {
    List<EvalItem> items = parseValidation(validation);
    StringBuilder s = new StringBuilder(manual ? "手动发布包验证（未独立验证，版本 " : "正式包生效策略验证（版本 ")
        .append(version).append("）\n");
    if (foodModel != null) {
      Stat fs = evalFood(foodModel, foodThreshold, items);
      s.append(fs.line("食材误提(≥" + foodThreshold + ")")).append(" · 真食材样本 ").append(fs.goodTotal).append('\n');
    } else {
      s.append("食材误提：未启用（无通过门槛的模型）\n");
    }
    s.append(evalReplace(foodRules, false, items).line("食材替换(已放行)")).append('\n');
    s.append(evalReplace(stepRules, true, items).line("步骤替换(已放行)")).append('\n');
    if (tipRules > 0) s.append("提示：已保留 ").append(tipRules).append(" 条技巧规则（简洁模式不自动应用，请人工审核）");
    return s.toString().trim();
  }

  private String metricLine(String label, JSONObject m, boolean withGood) {
    int cov = m.optInt("coverage"), total = m.optInt("total");
    return label + "：" + (m.optBoolean("enabled") ? "放行" : "拦截")
        + " · 正确 " + m.optInt("correct") + " · 错误 " + m.optInt("wrong")
        + " · 精度 " + fmtPct(m.optInt("correct"), cov) + " · 覆盖 " + cov + "/" + total
        + (withGood ? " · 真食材样本 " + m.optInt("goodTotal") : "");
  }

  String summary() {
    JSONObject g = json.optJSONObject("gates"), m = json.optJSONObject("metrics");
    if (manual) {
      return "手动发布模型包 " + MANUAL_FORMAT + " · 版本 " + version + (usable() ? "" : "（空策略，不可发布）") + "\n"
          + "验证状态：未独立验证（不含独立验证指标，请人工审核并谨慎启用）\n"
          + "保守门槛：食材误提 ≥" + g.optDouble("foodThreshold")
          + "；替换规则来源≥" + g.optInt("minRuleSources") + "、无冲突\n"
          + "规则：已放行食材 " + foodRules.size() + " · 已放行步骤 " + stepRules.size()
          + " · 保留技巧 " + tipRules + "\n"
          + "食材误提模型：" + (foodModel != null ? "已启用" : "未包含") + "\n"
          + "说明：手动发布未经过独立验证集校验，不碰手动行、用量计时、原图文，禁止剔除有明确用量食材，不删光食材，已确认替换食材不再被评分剔除；技巧规则不自动应用。";
    }
    return "正式模型包 " + FORMAT + " · 版本 " + version + (usable() ? "" : "（空策略，不可发布）") + "\n"
        + "门槛：食材误提 ≥" + g.optDouble("foodThreshold") + "（命中≥" + g.optInt("minFoodHits")
        + "，真食材≥" + g.optInt("minGoodFoods")
        + "，精度≥" + fmtPct((int) Math.round(g.optDouble("minFoodPrecision") * 100), 100) + "）"
        + "；替换规则来源≥" + g.optInt("minRuleSources") + "、无冲突、须直接验证正确（命中≥" + g.optInt("minRuleHits")
        + "，精度≥" + fmtPct((int) Math.round(g.optDouble("minRulePrecision") * 100), 100) + "）\n"
        + "规则：已放行食材 " + foodRules.size() + " · 已放行步骤 " + stepRules.size()
        + " · 保留技巧 " + tipRules + "\n"
        + metricLine("食材误提", m.optJSONObject("food"), true) + "\n"
        + metricLine("食材替换", m.optJSONObject("foodRule"), false) + "\n"
        + metricLine("步骤替换", m.optJSONObject("stepRule"), false) + "\n"
        + "说明：正式推理不碰手动行、用量计时、原图文，不删光食材，已确认替换食材不再被评分剔除；技巧规则不自动应用。";
  }
}
