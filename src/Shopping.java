package cn.family.cookbook;

import java.util.*;
import java.util.regex.*;

/** 本地食材清单生成：合并明确用量，模糊用量并排保留。 */
final class Shopping {
  private static final String UNIT =
      "kg|千克|公斤|g|克|ml|毫升|l|升|斤|两|大汤勺|汤勺|汤匙|茶勺|茶匙|大勺|小勺|勺|个|只|颗|根|段|片|块|瓣|把|碗|杯|盒|袋|包|瓶|滴|张|条|棵|枚|粒|朵";
  private static final String NUM = "(?:[0-9]+(?:\\.[0-9]+)?|[大小多]半|半|两|十?几|[一二三四五六七八九十]+)";
  static final Pattern QTY = Pattern.compile(
      "(" + NUM + "(?:\\s*[-~～至—]\\s*" + NUM + ")?)\\s*(" + UNIT + ")"
          + "|(适量|少许|少量|若干|一点点|一丢丢)", Pattern.CASE_INSENSITIVE);
  private static final Pattern LEAD = Pattern.compile(
      "^(?:来?点(?=盐$|糖$|生抽$|老抽$|醋$|胡椒粉$|鱼露$|蚝油$|淀粉$|料酒$|水$)|加入|加上|放进|放入|放上|倒入|淋入|淋上|淋|撒入|撒上|撒|调入|调|下入|下|铺上|加|倒|放|取|用|备|再|把|将|后|和|与|及|大约|约|剩下|剩余|提前|事先|最后|然后|接着|先|另起锅|起锅|热锅|平底锅|不粘锅|炒锅|砂锅|锅[中里内边热]|碗[中里内]|盘[中里内]|剁碎|切碎|洗净|沥干|去皮|去虾线|准备好的|准备的|要么|的)+");
  private static final String DRAIN = "(?:挤干|挤出|沥干|控干)(?:(?:多余的?)?水[分份]?)?";
  private static final Pattern PREPARED = Pattern.compile(
      "(?:" + DRAIN
          + "|(?:腌制?|滑|炒|煎|炸|煮|炖|蒸|烤|焯|烫|泡发?|调|拌|抓|切|剁|洗|处理|准备|备)[好过熟完]"
          + "|焯[好过]?水|过凉|去[皮籽壳骨腥蒂]|去虾线|洗净|切[碎末片丝块丁条段]|拍碎|剁碎|泡软|泡发|打散|多余)的");
  private static final Pattern DESCRIPTION = Pattern.compile(
      "下锅|入锅|出锅|" + DRAIN + "|清热|祛湿|去湿|解毒|降火|消暑|开胃|健脾|补气|富含|有助于|功效");
  private static final Pattern ACTION = Pattern.compile(
      "卷进|裹均匀?|裹上?|撕条|爆香|煎|烧[热开至]|煮开"
          + "|(?:(?:转?[大中小]火|快速|迅速|一起|继续|轻轻|稍微|反复|不停)+)?(?:翻炒|爆炒|快炒|滑炒|煸炒|炒|煸)"
          + "|焯水|泡软|泡(?=\\s*\\d)|洗净|(?:斜刀|滚刀|改刀|对半|斜)?切(?:成?[大小薄厚细粗]?[片丝块丁条段末碎开]|成|好)|改刀"
          + "|过筛|腌制?|炸香|收汁|拌匀|抓匀|泼油|加[入上]?|放[入进上]?|倒入|倒回|下入|(?:锅[中里内热再]|再)下|淋[入上]|撒[入上]|调入|打散|打入|煮|炖|焖");
  private static final Pattern SEASONING = Pattern.compile("蒜末|葱花|姜末|葱|姜|蒜|辣酱|生抽|老抽|蚝油|鱼露|盐|糖|鸡精|味精|淀粉");
  private static final String FOOD_LABEL = "(?:食材准备|准备食材|所需食材|食材|用料|材料|主料|配料|辅料|调料|调味料|腌料)";
  private static final Pattern COMMENT = Pattern.compile(
      "避免|不要|不用|不必|无需|切勿|千万别|刮油|解腻|减脂|真香|太香|炫(?=\\s*" + NUM + ")|(?:我|你|全家)(?:能|可以|都爱)");
  private static final Pattern NON = Pattern.compile(
      "^(?:水|开水|清水|温水|冷水|凉水|热水|冰水|食用油|油|热油|冷油|底油|热锅|锅|锅中|锅里|锅内|锅底|锅边|锅再|碗|碗中|碗里|盘|盘中|盘里|一起|最后|然后|接着|再|汁|料汁|调味汁|汤汁|酱汁|卤汁|水分|水份|血水|匀|均匀|它|它们|其|味道|香味|香气|菜梗|菜叶|菜帮)?$"
          + "|.*锅$|.*(?:出锅|即可|备用|断生|金黄|熟透|变色|入味|上色|凝固|融化|翻面|分开|烧热|烧开|表面|两面|火候|颜色|焖煮|大火|小火|中火|方法|步骤|做法|时间|浮沫|油温|浓稠|分钟|小时|秒|计时|下饭|好做|舒服|美味|简单|好香|一定|今天|每道|不知道).*");
  private static final Pattern CUT_PART = Pattern.compile(
      "(?:叶子|叶|梗|茎|帮|头|尾|根|白|绿|青|片|丝|块|丁|条|段|末|碎|蓉|泥|粒|花|瓣|汁|液)$");

  private Shopping() {}

  static boolean seasoning(String food) {
    return food.matches(".*(酱|醋|油$|盐|糖|味精|鸡精|鸡粉|鱼露|料酒|米酒|黄酒|味[淋醂]|生抽|老抽|胡椒|花椒|八角|桂皮|香叶|淀粉|生粉|辣椒粉|辣椒面|花椒面|五香粉|十三香|豆豉|腐乳|南乳|孜然|调料).*");
  }

  static double number(String s) {
    if (s.equals("半")) return 0.5;
    if (s.equals("两")) return 2;
    if (s.matches("[0-9.]+")) return Double.parseDouble(s);
    String digits = "一二三四五六七八九";
    if (s.equals("十")) return 10;
    if (s.startsWith("十")) return 10 + digits.indexOf(s.charAt(1)) + 1;
    if (s.endsWith("十")) return (digits.indexOf(s.charAt(0)) + 1) * 10;
    if (s.length() == 3 && s.charAt(1) == '十')
      return (digits.indexOf(s.charAt(0)) + 1) * 10 + digits.indexOf(s.charAt(2)) + 1;
    int i = digits.indexOf(s);
    return i >= 0 ? i + 1 : -1;
  }

  private static String unitKey(String raw) {
    String u = raw.toLowerCase(Locale.ROOT);
    if (u.equals("kg") || u.equals("千克") || u.equals("公斤")) return "克";
    if (u.equals("l") || u.equals("升")) return "毫升";
    if (u.equals("ml")) return "毫升";
    if (u.equals("g")) return "克";
    if (u.equals("两")) return "克";
    if (u.contains("汤勺") || u.equals("汤匙") || u.equals("大勺")) return "勺";
    if (u.equals("茶勺")) return "茶匙";
    return u;
  }

  private static String cleanName(String raw) {
    if (DESCRIPTION.matcher(raw).find()) return "";
    String s = LEAD.matcher(raw.trim()).replaceFirst("");
    if (s.endsWith("调味")) {
      // 只剥离明确调料后的动作，不从含混的文字中猜食材。
      s = s.substring(0, s.length() - 2);
      if (!s.matches(".*(?:调味料|酱|粉|醋|油)") && !SEASONING.matcher(s).matches()) return "";
    }
    // 数量不能把标题、数词、分配词或孤立的加工残片变成食材。
    if (!s.matches("[一-龥]{1,8}") || NON.matcher(s).matches()
        || s.matches(FOOD_LABEL) || s.matches(NUM + "|.*每.*|[籽芯蒂壳皮核]")) return "";
    return s;
  }

  private static void add(Map<String, LinkedHashMap<String, Double>> nums,
      Map<String, LinkedHashSet<String>> loose, String name, String amount, boolean adjusted) {
    nums.putIfAbsent(name, new LinkedHashMap<>());
    loose.putIfAbsent(name, new LinkedHashSet<>());
    Matcher m = QTY.matcher(amount);
    if (!m.matches() || m.group(3) != null || m.group(1).matches("[大小多]半|十?几|.*[-~～至—].*")) {
      loose.get(name).add(!adjusted && amount.startsWith("少") ? "适量" : amount);
      return;
    }
    double v = number(m.group(1));
    if (v < 0) return;
    String unit = m.group(2).toLowerCase(Locale.ROOT);
    double base = v;
    if (unit.equals("千克") || unit.equals("公斤") || unit.equals("kg")) base = v * 1000;
    else if (unit.equals("升") || unit.equals("l")) base = v * 1000;
    else if (unit.equals("两")) base = v * 50;
    String k = unitKey(unit);
    nums.get(name).put(k, nums.get(name).getOrDefault(k, 0.0) + base);
  }

  private static void record(Map<String, List<String>> items, String raw, String amount) {
    String name = cleanName(raw);
    if (name.isEmpty()) return;
    // 蒜水有明确用量时保留原名，避免把液体用量算成蒜的用量。
    if (name.matches("鲜?蒜片") || (name.equals("蒜水") && amount == null)) name = "蒜";
    if (name.matches("洋葱碎|红椒碎|排骨里")) name = name.substring(0, name.length() - 1);
    // 只有整段都是已知调料时才拆分，不把一个总量分摊给多种调料。
    Matcher seasoning = SEASONING.matcher(name);
    if (seasoning.replaceAll("").isEmpty() && !seasoning.matches()) {
      seasoning.reset();
      while (seasoning.find()) items.putIfAbsent(seasoning.group(), new ArrayList<>());
      return;
    }
    items.putIfAbsent(name, new ArrayList<>());
    // 做法重复提到某种原料不代表需要再买一份。
    if (amount != null) items.get(name).add(amount.replaceAll("\\s+", ""));
  }

  private static void parsePiece(String piece, boolean allowBare, Map<String, List<String>> items) {
    Matcher m = QTY.matcher(piece);
    if (!m.find()) {
      if (allowBare || piece.trim().endsWith("调味")) record(items, piece, null);
      return;
    }
    // 取右侧名称后向前推进，下一组用量不能再借用同一个名称。
    int last = 0;
    boolean more;
    do {
      String amount = m.group();
      String left = piece.substring(last, m.start()).trim();
      last = m.end();
      more = m.find();
      if (!LEAD.matcher(left).replaceFirst("").isEmpty()) {
        record(items, left, amount);
      } else {
        String right = piece.substring(last, more ? m.start() : piece.length());
        String name = right.trim().split("[\\s蒸烤抓搅翻撒淋盛沥至后入开摊热铺取]", 2)[0];
        // 量在前时，保留紧随用量、位于操作或功效描述之前的食材。
        name = DESCRIPTION.split(name, 2)[0];
        record(items, name, amount);
        last += right.indexOf(name) + name.length();
      }
    } while (more);
  }

  private static void parseClause(String line, boolean inFood, Map<String, List<String>> items) {
    boolean bullet = line.matches("^[-*•·].*");
    line = line.replaceFirst("^(?:[-*•·①-⑳]|[0-9]{1,3}(?:[.．](?![0-9])|[、)）｜|]|\\uFE0F?\\u20E3))\\s*", "")
        .replaceAll("[（(][^）)]*[）)]", "")
        .replaceAll(NUM + "\\s*个\\s*小时", "");
    for (String sentence : line.split("[，,。；;：:！!？?]+")) {
      if (sentence.matches(".*(?:喝|吃|点赞|收藏|关注|推荐|#).*")) continue;
      if (!inFood && sentence.matches("^\\s*(?:让|使|令).*") && !QTY.matcher(sentence).find()) continue;
      // 在按“和”拆分前，先把口语中的选料提示归为已有的加料动作。
      sentence = sentence.replaceFirst("^\\s*(?:要么(?:[跟和]我一样)?|[跟和]我一样)用", "加入");
      boolean list = inFood || bullet || sentence.matches(".*[+＋、和与].*");
      for (String piece : sentence.split("[+＋、和与]+")) {
        // 先排除提示或宣传，避免把“不要加入…”拆成一次真实加料。
        if (COMMENT.matcher(piece).find()) continue;
        Matcher action = ACTION.matcher(piece);
        int from = 0;
        boolean ingredient = list;
        while (action.find()) {
          parsePiece(piece.substring(from, action.start()), from == 0 || ingredient, items);
          from = action.end();
          ingredient = action.group().matches("卷进|裹上?|加[入上]?|放[入进上]?|倒入|下入|(?:锅[中里内热再]|再)下|淋[入上]|撒[入上]|调入");
        }
        parsePiece(piece.substring(from), ingredient, items);
      }
    }
  }

  private static boolean hasExact(List<String> amounts) {
    for (String a : amounts) {
      Matcher m = QTY.matcher(a);
      if (m.matches() && m.group(3) == null && !m.group(1).matches("[大小多]半|十?几")) return true;
    }
    return false;
  }

  static List<String[]> build(List<String> texts) {
    return build(texts, Collections.emptyMap());
  }

  static List<String[]> build(List<String> texts, Map<Integer, List<String[]>> adjusted) {
    Map<String, LinkedHashMap<String, Double>> nums = new LinkedHashMap<>();
    Map<String, LinkedHashSet<String>> loose = new LinkedHashMap<>();
    if (texts == null) return new ArrayList<>();
    for (int i = 0; i < texts.size(); i++) {
      String text = texts.get(i);
      if (!adjusted.containsKey(i) && (text == null || text.trim().isEmpty())) continue;
      Map<String, List<String>> foods = new LinkedHashMap<>(), steps = new LinkedHashMap<>();
      // 已换算的食材表含截图中的水、油等明确用量，不再从原文重复推断。
      if (adjusted.containsKey(i)) for (String[] food : adjusted.get(i)) {
        foods.putIfAbsent(food[1], new ArrayList<>());
        if (!food[2].isEmpty()) foods.get(food[1]).add(food[2]);
      }
      boolean inFood = false;
      for (String raw : text.split("[\\r\\n]+|[，,。;； ]+(?=(?:做法|制作步骤|步骤)\\s*[：:])")) {
        String t = raw.replaceAll("[\\u00a0\\u3000]", " ").replace("\u200b", "").trim();
        // 先去掉加工定语，避免误判为步骤或在动作切分后留下“水分的…”等残片。
        t = PREPARED.matcher(t).replaceAll("");
        if (t.isEmpty()) continue;
        boolean heading = t.matches("^(?:[一二三四五六七八九十0-9]+[、.．]\\s*)?" + FOOD_LABEL + "\\s*(?:[：:](.*))?$");
        if (heading) {
          inFood = true;
          if (t.contains("：") || t.contains(":")) parseClause(t.replaceFirst("^[^：:]*[：:]", ""), true, foods);
          continue;
        }
        if (t.matches("^(?:[一二三四五六七八九十0-9]+[、.．]\\s*)?(制作步骤|烹饪步骤|做法步骤|详细步骤|步骤|做法|制作方法|制作过程|小贴士|注意事项|温馨提示).*$")) {
          inFood = false;
          if (!t.contains("：") && !t.contains(":")) continue;
          t = t.replaceFirst("^[^：:]*[：:]", "");
        }
        if (inFood && ACTION.matcher(t).find()) inFood = false;
        parseClause(t, inFood, inFood ? foods : steps);
      }
      // 先在单道菜内以食材表为准，再跨菜累计。
      for (Map.Entry<String, List<String>> e : steps.entrySet()) {
        String key = e.getKey();
        List<String> val = e.getValue();
        if (key.equals("蛋液") && val.isEmpty()
            && (foods.containsKey("鸡蛋") || steps.containsKey("鸡蛋"))) continue;
        String base = CUT_PART.matcher(key).replaceFirst("");
        if (!base.isEmpty() && !base.equals(key) && !hasExact(val)
            && (foods.containsKey(base) || steps.containsKey(base))) continue;
        if (adjusted.containsKey(i) && val.isEmpty()) continue;
        List<String> listed = foods.get(key);
        if (listed == null || listed.isEmpty()) foods.put(key, val);
      }
      for (Map.Entry<String, List<String>> e : foods.entrySet()) {
        if (e.getValue().isEmpty()) add(nums, loose, e.getKey(), "适量", false);
        for (String amount : e.getValue()) add(nums, loose, e.getKey(), amount, adjusted.containsKey(i));
      }
    }
    List<String[]> out = new ArrayList<>();
    for (Map.Entry<String, LinkedHashMap<String, Double>> e : nums.entrySet()) {
      List<String> parts = new ArrayList<>();
      for (Map.Entry<String, Double> en : e.getValue().entrySet()) {
        if (en.getValue() <= 0) continue;
        String val = java.math.BigDecimal.valueOf(en.getValue()).stripTrailingZeros().toPlainString();
        parts.add(val + en.getKey());
      }
      for (String s : loose.get(e.getKey())) {
        if (!s.isEmpty() && !parts.contains(s)) parts.add(s);
      }
      if (!parts.isEmpty()) out.add(new String[] {e.getKey(), join(parts)});
    }
    return out;
  }

  private static String join(List<String> list) {
    StringBuilder sb = new StringBuilder();
    for (String s : list) {
      if (sb.length() > 0) sb.append('、');
      sb.append(s);
    }
    return sb.toString();
  }
}
