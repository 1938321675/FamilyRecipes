package cn.family.cookbook;

import java.util.*;
import java.util.regex.*;

/** 本地食材清单生成：合并明确用量，模糊用量并排保留。 */
final class Shopping {
  private static final String UNIT =
      "kg|千克|公斤|g|克|ml|毫升|l|升|斤|两|大汤勺|汤勺|汤匙|茶勺|茶匙|大勺|小勺|勺|个|只|颗|根|段|片|块|瓣|把|碗|杯|盒|袋|包|瓶|罐|滴|张|条|棵|枚|粒|朵";
  private static final String NUM = "(?:[0-9]+(?:\\.[0-9]+)?|[大小多]半|半|两|十?几|[一二三四五六七八九十]+)";
  static final Pattern QTY = Pattern.compile(
      "(" + NUM + "(?:\\s*[-~～至—]\\s*" + NUM + ")?)\\s*(" + UNIT + ")"
          + "|(适量|少许|少量|若干|一点点|一丢丢)", Pattern.CASE_INSENSITIVE);
  private static final String SINGLE_OK = "盐糖醋姜蒜葱肉鸡鸭鹅牛羊猪鱼虾蟹贝蛤蛋藕芋笋梨枣豆米面粉茶酒菜瓜椒菇";
  private static final Pattern LEAD = Pattern.compile(
      "^(?:来?点(?=盐$|糖$|生抽$|老抽$|醋$|胡椒粉$|鱼露$|蚝油$|淀粉$|料酒$|小米辣$)"
          + "|加入|加上|放进|放入|放上|倒入|倒回|淋入|淋上|淋|撒入|撒上|撒|调入|下入|铺上|摆上|捞出|加|倒|放|取|用|备|再|把|将|在|后|和|与|及|大约|约|剩下|剩余|提前|事先|最后|然后|接着|先"
          + "|另起锅|起锅|热锅|平底锅|不粘锅|炒锅|砂锅|锅[中里内边热]?|碗[中里内]?|盘[中里内]?|少油|凉油|热油|底油|油热|锅留底油|大火|中火|小火"
          + "|剁碎|切碎|洗净|沥干|去皮|去鳞|去内脏|去虾线|去车|去籽|免洗|整罐|整株|准备好的|准备的|准备|依次|的|少量|少许|一点点|一点|一圈|一层|整|一些)+");
  private static final String DRAIN = "(?:挤干|挤出|沥干|控干|吸干)(?:(?:多余的?)?水[分份]?)?";
  private static final Pattern PREPARED = Pattern.compile(
      "(?:" + DRAIN + "|(?:腌制?|滑|炒|煎|炸|煮|炖|蒸|烤|焯|烫|泡发?|调|拌|抓|切|剁|洗|处理|准备|备)[好过熟完]"
          + "|焯[好过]?水|过凉|去鳞去内脏后?|去[皮籽壳骨腥蒂]|去虾线|洗净|切[碎末片丝块丁条段]|拍碎|剁碎|泡软|泡发|打散|多余|炒香)的");
  private static final Pattern DESCRIPTION = Pattern.compile(
      "下锅|入锅|出锅|" + DRAIN + "|清热|祛湿|去湿|解毒|降火|消暑|开胃|健脾|补气|富含|有助于|功效|优质蛋白|低脂|低卡|营养|碳水|膳食纤维|维生素|热量|脂肪|胶原蛋白");
  private static final Pattern FOOD_EXIT = Pattern.compile(
      "洗净|冲洗|焯水|烧热|烧开|煮开|煮沸|翻炒|爆炒|快炒|滑炒|煸炒|爆香|炒[香至出软熟匀]|煎[至熟]?|炸[香至]?|炖[至煮]?|焖[至煮]?|蒸[至]?|烤|捞出|沥干|控干|挤干|打散|抓匀|抓拌|拌匀|搅拌|过筛|切[成薄厚大小]?[片丝块丁条段末碎开圈]|改刀|剁[成碎末]|撕成|泡软|冷水下锅|压泥|压成");
  private static final Pattern PRE_ACTION = Pattern.compile(
      "(?:斜刀|滚刀|改刀|对半|斜)?切(?:成[大小薄厚细粗]?[片丝块丁条段末碎开圈]|[片丝块丁条段末碎开圈]|成|好|两厘米左右)?"
          + "|改刀|剁(?:成|碎|末|泥)?|宰(?:成)?小块|宰|手?撕(?:成|条)?|剪[掉去]虾须虾脚|削皮|去皮|去虾线|去根|刮掉?"
          + "|洗(?:净|干净)?|多?冲洗|刷干净|温水泡软|冷水泡|泡(?:发|软|出血水|水|(?=\\s*\\d))|浸(?:泡)?|焯水|冷水下锅|打散|过筛|擦干|沥干|控干|挤干"
          + "|爆香|炸香|炒香|炒熟|炒软|炒至|煸焦|煸香|煎(?:熟|至|金黄|一下)");
  private static final Pattern POST_ACTION = Pattern.compile(
      "(?:热锅|锅[中里内边]?|砂锅[中里内]?|碗[中里内]?|盘[中里内]?)?(?:锅留底油|油热|热油|凉油|底油|小火|中火|大火)?"
          + "(?:加[入上]?|放[入进上]?|倒[入回]?|下入|(?<=油热|凉油|热油|锅[中里内边]?|锅再|先|再|后)下|淋[入上]?|撒[入上]?|调入|调(?=盐|糖|醋)|打入|裹(?!满|匀)上?|抹(?:上|一层|一点|少许)?(?:薄薄的)?(?=淀粉)|卷进|摆上|铺上|沿锅边倒[入]?|准备)(?:把)?"
          + "|(?:锅留底油|油热|热油|凉油)把|(?:锅留底油|小火)?炒(?=蒜末|姜末|葱花)");
  private static final Pattern TAIL_CUT = Pattern.compile(
      "(?:翻炒|爆炒|快炒|滑炒|煸炒|炒[香至出软匀熟变好]?|煎[至熟]?|炸[香至]?|煮[开熟至沸]?|炖[至煮]?|焖[至煮]?|蒸[至]?|烤|烧[开热至]?|焯[水]?|烫"
          + "|翻拌|翻匀|拌匀|抓匀|抓拌|搅拌|搅匀|打散|调味(?!料|品)|提鲜|去腥|点缀|增香|上色|收汁|出锅|装盘|盛出|即可|就完成|就关火|备用|没过|爆香"
          + "|断生|变色|金黄|软糯|熟透|入味|浓稠|融化|定型|浸泡|浸(?!泡)|腌制|腌(?!料)|泡发|泡软|勾芡|泼油|淋热油|激出|混匀|分别|一起|均匀|轻轻|稍微|继续|快速|迅速|慢慢|反复|全程"
          + "|大火|中火|小火|用水|就可以|啦|哦|呀|吧|切[碎末片丝块丁条段]|撒|淋).*$");
  private static final Pattern SEASONING = Pattern.compile(
      "白胡椒粉|黑胡椒粉|白胡椒粒|五香粉|十三香|辣椒粉|辣椒面|花椒面|花椒粉|孜然粉|松茸调味料|蒜蓉酱|豆瓣酱|黄豆酱|番茄酱|沙茶酱|辣酱|生抽|老抽|蚝油|鱼露|陈醋|白醋|米醋|醋|料酒|米酒|黄酒|味[淋醂]|白糖|冰糖|红糖|食盐|盐|糖|鸡精|味精|鸡粉|胡椒粉|花椒|八角|桂皮|香叶|孜然|玉米淀粉|淀粉|生粉|白芝麻|芝麻|香油|葱花|葱段|葱白|蒜末|蒜片|蒜蓉|姜片|姜末|生姜|葱|姜|蒜|食用油|油");
  private static final Pattern AROMATIC = Pattern.compile(
      "(?:大|小|老|生)?(?:葱花|葱段|葱白|葱|姜片|姜末|姜丝|姜|蒜末|蒜片|蒜蓉|蒜粒|蒜)");
  static final String FOOD_NAMES = "食材准备|准备食材|所需食材|准备调味品|两人份?食材|食材|用料|材料|主料|配料|辅料|调料|调味料|调味品|调味|腌料";
  static final String FOOD_COUNT = "\\s*(?:仅需|只需)要?\\s*(?:[0-9]{1,2}|[一二两三四五六七八九十]{1,3})\\s*[种样](?=\\s*(?:[：:]|$))";
  private static final String FOOD_LABEL = "(?:" + FOOD_NAMES + ")(?:" + FOOD_COUNT + ")?";
  private static final Pattern FOOD_HEAD = Pattern.compile(
      "^(?:[一二三四五六七八九十0-9]+[、.．｜|]\\s*)?(?:" + FOOD_LABEL + "|[\\p{IsHan}]{0,3}(?:红烧汁|酱汁|料汁|汤底|调汁))"
          + "\\s*(?:[｜|].*)?(?:[：:](.*))?$");
  private static final Pattern STRUCT_HEAD = Pattern.compile(
      "^(?:[一二三四五六七八九十0-9]+[、.．｜|]\\s*)?" + FOOD_LABEL + "\\s*(?:[｜|].*)?(?:[：:].*)?$");
  private static final Pattern PORTION_HEAD = Pattern.compile(
      "^[0-9一二两三四五六七八九十]+\\s*人份?(?:配餐量)?\\s*[｜|:：]\\s*(.*)$");
  private static final Pattern STEP_HEAD = Pattern.compile(
      "^(?:[一二三四五六七八九十0-9]+[、.．｜|]\\s*)?(?:制作步骤|烹饪步骤|做法步骤|详细步骤|简易步骤|步骤简单|步骤|做法|制作方法|制作过程)\\s*(?:[：:](.*))?$");
  private static final Pattern SKIP_HEAD = Pattern.compile(
      "^(?:[一二三四五六七八九十0-9]+[、.．｜|]\\s*)?(?:小贴士|小提示|提示|贴士|小技巧|制作小技巧|烹饪技巧|技巧|注意事项|注意点|温馨提示|好吃秘诀|秘诀|小窍门|窍门|经验总结|总结|营养亮点|适合人群|出锅标准|低卡低脂|宝宝吃法|减脂友好|家庭聚餐|tips)\\s*(?:[：:].*)?$",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern STEP_NUM = Pattern.compile("^(?:[①-⑳]|[0-9]{1,2}(?:[.．](?![0-9])|[、)）｜|]|\\u20E3))\\s*");
  private static final Pattern SHORT_STEP_TITLE = Pattern.compile("^(?:0?[1-9]|1[0-9])[｜|、.．]\\s*[\\p{IsHan}]{2,6}$");
  private static final Pattern COMMENT = Pattern.compile(
      "避免|不要|不用|不必|无需|切勿|千万别|别用|风味会差|刮油|解腻|减脂|真香|太香|炫(?=\\s*" + NUM + ")"
          + "|(?:我|你|全家)(?:能|可以|都爱|多吃|都能)|问题往往|不介意|不需要|不用放|可以不放|省去|降低钠|不容易|糖浆状|防止破皮|定型再翻|勤翻拌|来回翻|自己爱吃|买现成");
  private static final Pattern NON = Pattern.compile(
      "^(?:水|开水|清水|温水|冷水|凉水|热水|冰水|水中|沸水|足量清水|食用油|油|热油|冷油|底油|红油|糖色|油温|热锅|锅|锅中|锅里|锅内|锅底|锅边|锅再|砂锅|碗|碗中|碗里|盘|盘中|盘里|一起|最后|然后|接着|再|汁|料汁|红烧汁|调味汁|汤汁|酱汁|卤汁|汤|汤底|面糊|蛋花|水分|水份|血水|苦水|浮沫|杂质|匀|均匀|它|它们|其|味道|香味|香气|咸味|苦味|鲜味|异味|菜梗|菜叶|菜帮|根部|内脏|头部|屁股|肥油|爪子|黑膜|贴骨血块|血块|鱼皮|鱼身|鱼腹|鱼骨|鱼鳃|虾须|虾脚|虾线|虾壳|虾头|虾尾|鳃|生殖腺|沙子|筋膜|白瓤|开背|筷子|锅铲|厨房纸巾?|刷子|勺子|锅盖|炖盅|料|所有材料|材料|食材|配料|调料|调味品|调味料|配菜|颗粒|低脂|低卡|充分|继续|保留|至少|左右|上下|前后|全部|所有|整块|整株|部分|一部分|一半|一层|两层|另一面|这一面|两面|表面|边缘|中央|中间|内部|这一步|中途|期间|阶段|时候|时间|火候|颜色|色泽|状态|层次|方法|步骤|做法|过程|标准|结果|情况|效果|口感|喜好|咸淡|口味|问题|关键|秘诀|技巧|经验|气血|姨妈|手脚|女孩子|小朋友|宝妈|家人|自己|厨房小白|搭子|杀手|早餐|晚餐|午餐|加餐|餐都合适|滋滋|一口|一圈|一片片|一点|一些|稍微|其他|其余|各种|每种|沸水煮熟后|入水|株入水汆)?$"
          + "|.*锅$|.*(?:根据|出锅|即可|断生|金黄|熟透|煮熟|变色|入味|上色|凝固|融化|翻面|分开|烧热|烧开|煮开|表面|两面|火候|颜色|焖煮|大火|小火|中火|方法|步骤|做法|时间|浮沫|油温|浓稠|分钟|小时|秒|计时|下饭|好做|舒服|美味|简单|好香|一定|今天|每道|不知道|备用|匀|均匀|翻拌|抓拌|搅拌|完成|关火|软糯|提鲜|点缀|增香|按干|带水|能滑动|不破皮|都合适|量少|冰凉|不足|少放|多干|稍微|容易|注意|技巧|秘诀|提示|贴士|亮点|人群|标准|入水|汆烫|勺子|彻底|清水多).*");
  private static final Pattern CUT_PART = Pattern.compile("(?:叶子|叶|梗|茎|帮|头|尾|根|白|绿|青|片|丝|块|丁|条|段|末|碎|蓉|泥|粒|花|瓣|圈|汁|液)$");
  private static final Pattern HALF_UNIT = Pattern.compile("([0-9]+|[一二两三四五六七八九十]+)\\s*(大汤勺|汤勺|汤匙|茶勺|茶匙|大勺|小勺|勺|碗|杯|个|根|块|片|斤)\\s*半");
  private static final String[][] OCR_FIX = {
      {"胡板粉", "胡椒粉"}, {"脐制好的", "腌制好的"}, {"把蒋未", "把蒜末"}, {"把藉未", "把蒜末"},
      {"两久生抽", "两勺生抽"}, {"一义食用油", "一勺食用油"}, {"撒汗", "撒上"}, {"者开", "煮开"},
      {"党味", "尝味"}, {"党着", "尝着"}, {"去车", "去籽"}, {"梅花倘", "梅花肉"}, {"梅花内", "梅花肉"},
      {"锅留旋油", "锅留底油"}, {"锅留度油", "锅留底油"}, {"盖羡", "盖盖"}, {"松茸松调味", "松茸调味料"},
      {"封油脐制", "封油腌制"}
  };

  private Shopping() {}

  static boolean seasoning(String food) {
    return food.matches(".*(酱|醋|油$|盐|糖|味精|鸡精|鸡粉|鱼露|料酒|米酒|黄酒|味[淋醂]|生抽|老抽|胡椒|花椒|八角|桂皮|香叶|淀粉|生粉|辣椒粉|辣椒面|花椒面|五香粉|十三香|豆豉|腐乳|南乳|孜然|调料|调味料|调味品|松茸鲜).*");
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

  private static String normalizeText(String s) {
    for (String[] pair : OCR_FIX) s = s.replace(pair[0], pair[1]);
    s = s.replaceAll("委(?=[0-9一二两三四五六七八九十]+\\s*片)", "姜")
        .replaceAll("两三(?=[颗粒个片根段块勺瓣克])", "2-3")
        .replaceAll("二三十(?=[颗粒个片根段块勺瓣克])", "20-30");
    Matcher half = HALF_UNIT.matcher(s);
    StringBuffer sb = new StringBuffer();
    while (half.find()) {
      double n = number(half.group(1));
      if (n > 0) half.appendReplacement(sb, java.math.BigDecimal.valueOf(n + 0.5).stripTrailingZeros().toPlainString() + half.group(2));
    }
    return half.appendTail(sb).toString();
  }

  private static String unitKey(String raw) {
    String u = raw.toLowerCase(Locale.ROOT);
    if (u.equals("kg") || u.equals("千克") || u.equals("公斤")) return "克";
    if (u.equals("l") || u.equals("升") || u.equals("ml")) return "毫升";
    if (u.equals("g") || u.equals("两") || u.equals("斤")) return "克";
    if (u.contains("汤勺") || u.equals("汤匙") || u.equals("大勺")) return "勺";
    if (u.equals("茶勺")) return "茶匙";
    return u;
  }

  private static String stripLine(String raw) {
    String t = raw.replaceAll("[\\u00a0\\u3000]", " ").replace("\u200b", "").replace("\uFE0F", "")
        .replaceAll("\\[[^\\]]{1,6}R\\]", "").replaceAll("#[^#\\r\\n]*#", " ").replaceAll("@\\S+", " ").trim();
    t = t.replaceFirst("^[^\\p{IsHan}0-9A-Za-z①-⑳*•·\\-【（(]+", "");
    return t.replaceFirst("^[【（(]?\\s*(?=" + FOOD_LABEL + ")", "").trim();
  }

  private static String cleanName(String raw) {
    if (DESCRIPTION.matcher(raw).find()) return "";
    String s = LEAD.matcher(raw.trim()).replaceFirst("")
        .replaceFirst("(?:大约|约|仅|共|足量|稍微|分别|一起|全部|都|先|再|就|还|也|能|可以|一定|尽量|提前|事先|要|需要|左右|温水|冷水|热水|清水)+$", "")
        .replaceFirst("根部$", "").replaceFirst("[中里内上]$", "").trim();
    if (s.endsWith("调味")) {
      s = s.substring(0, s.length() - 2);
      if (!s.matches(".*(?:调味料|酱|粉|醋|油)") && !SEASONING.matcher(s).matches()) return "";
    }
    if (s.equals("食盐")) s = "盐";
    else if (s.equals("杞子")) s = "枸杞";
    else if (s.equals("生姜")) s = "姜";
    else if (s.equals("大蒜") || s.equals("鲜蒜片")) s = "蒜";
    else if (s.equals("小葱")) s = "葱";
    else if (s.equals("整罐啤酒")) s = "啤酒";
    else if (s.equals("去皮冬瓜")) s = "冬瓜";
    else if (s.equals("大葱段")) s = "大葱";
    if (!s.matches("[\\p{IsHan}]{1,8}") || NON.matcher(s).matches()
        || s.matches(FOOD_LABEL) || s.matches(NUM + "|.*每.*|[籽芯蒂壳皮核]")) return "";
    if (s.length() == 1 && SINGLE_OK.indexOf(s.charAt(0)) < 0) return "";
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
    if (unit.equals("千克") || unit.equals("公斤") || unit.equals("kg") || unit.equals("升") || unit.equals("l")) base = v * 1000;
    else if (unit.equals("斤")) base = v * 500;
    else if (unit.equals("两")) base = v * 50;
    String k = unitKey(unit);
    nums.get(name).put(k, nums.get(name).getOrDefault(k, 0.0) + base);
  }

  private static void parseAmount(String text, Map<String, Double> nums, Set<String> loose) {
    if (text == null || text.trim().isEmpty()) return;
    for (String raw : text.split("、")) {
      String part = raw.trim();
      if (part.isEmpty()) continue;
      Matcher m = QTY.matcher(part);
      if (!m.matches() || m.group(3) != null || m.group(1).matches("[大小多]半|十?几|.*[-~～至—].*")) {
        loose.add(part);
        continue;
      }
      double v = number(m.group(1));
      if (v < 0) { loose.add(part); continue; }
      String unit = m.group(2).toLowerCase(Locale.ROOT);
      double base = v;
      if (unit.equals("千克") || unit.equals("公斤") || unit.equals("kg") || unit.equals("升") || unit.equals("l")) base = v * 1000;
      else if (unit.equals("斤")) base = v * 500;
      else if (unit.equals("两")) base = v * 50;
      String k = unitKey(unit);
      nums.put(k, nums.getOrDefault(k, 0.0) + base);
    }
  }

  private static String formatAmounts(Map<String, Double> nums, Set<String> loose) {
    List<String> parts = new ArrayList<>();
    for (Map.Entry<String, Double> en : nums.entrySet()) {
      if (en.getValue() <= 0) continue;
      parts.add(java.math.BigDecimal.valueOf(en.getValue()).setScale(6, java.math.RoundingMode.HALF_UP)
          .stripTrailingZeros().toPlainString() + en.getKey());
    }
    boolean hasOther = !parts.isEmpty();
    if (!hasOther) for (String s : loose) if (!s.isEmpty() && !s.equals("适量")) { hasOther = true; break; }
    for (String s : loose) {
      if (s.isEmpty() || parts.contains(s) || (hasOther && s.equals("适量"))) continue;
      parts.add(s);
    }
    return join(parts);
  }

  /** 合并两段已格式化的食材用量（同单位相加，无法换算单位与模糊描述保留）。 */
  static String mergeAmounts(String a, String b) {
    String sa = a == null ? "" : a.trim(), sb = b == null ? "" : b.trim();
    if (sa.isEmpty()) return sb;
    if (sb.isEmpty()) return sa;
    Map<String, Double> nums = new LinkedHashMap<>();
    Set<String> loose = new LinkedHashSet<>();
    parseAmount(sa, nums, loose);
    parseAmount(sb, nums, loose);
    return formatAmounts(nums, loose);
  }

  /** 计算增量补购缺口：仅返回新增或超出的部分，无缺口返回 null，不对适量或异单位强行换算。 */
  static String diffAmount(String boughtAmt, String currentAmt) {
    String oldS = boughtAmt == null ? "" : boughtAmt.trim();
    String curS = currentAmt == null ? "" : currentAmt.trim();
    if (oldS.isEmpty() || curS.isEmpty() || oldS.equals(curS)) return null;
    Map<String, Double> oldNums = new LinkedHashMap<>(), curNums = new LinkedHashMap<>();
    Set<String> oldLoose = new LinkedHashSet<>(), curLoose = new LinkedHashSet<>();
    parseAmount(oldS, oldNums, oldLoose);
    parseAmount(curS, curNums, curLoose);
    Map<String, Double> diffNums = new LinkedHashMap<>();
    Set<String> diffLoose = new LinkedHashSet<>();
    for (Map.Entry<String, Double> e : curNums.entrySet()) {
      Double prev = oldNums.get(e.getKey());
      double delta = prev == null ? e.getValue() : e.getValue() - prev;
      if (delta > 1e-6) diffNums.put(e.getKey(), delta);
    }
    for (String s : curLoose) {
      if (s.equals("适量") && (!oldNums.isEmpty() || !oldLoose.isEmpty())) continue;
      if (!oldLoose.contains(s)) diffLoose.add(s);
    }
    String res = formatAmounts(diffNums, diffLoose);
    return res.isEmpty() ? null : res;
  }

  /** 比较买菜清单已勾选快照与当前合并用量：仅在数值增大或新增分量描述时返回 true。 */
  static boolean amountIncreased(String boughtAmt, String currentAmt) {
    return diffAmount(boughtAmt, currentAmt) != null;
  }

  private static void record(Map<String, List<String>> items, String raw, String amount) {
    String trimmed = raw.trim();
    if (trimmed.equals("葱姜水") || trimmed.equals("油葱姜蒜")) {
      String stripped = trimmed.replaceFirst("^油", "").replaceFirst("水$", "");
      for (int i = 0; i < stripped.length(); i++) items.putIfAbsent(String.valueOf(stripped.charAt(i)), new ArrayList<>());
      return;
    }
    String name = cleanName(trimmed);
    if (name.isEmpty()) return;
    if (name.equals("蒜水") && amount == null) name = "蒜";
    if (name.matches("洋葱碎|红椒碎|青椒碎|青椒块|土豆块|排骨里|番茄丁")) name = name.substring(0, name.length() - 1);
    Matcher leadArom = AROMATIC.matcher(name);
    if (amount == null && leadArom.lookingAt() && leadArom.end() < name.length()) {
      String tail = cleanName(name.substring(leadArom.end()));
      if (!tail.isEmpty() && tail.length() >= 2 && !tail.matches("水|油|末|片|丝|段|花")) {
        record(items, leadArom.group(), null);
        record(items, tail, null);
        return;
      }
    }
    Matcher seasoning = SEASONING.matcher(name);
    if (seasoning.replaceAll("").isEmpty() && !seasoning.matches()) {
      seasoning.reset();
      while (seasoning.find()) record(items, seasoning.group(), null);
      return;
    }
    items.putIfAbsent(name, new ArrayList<>());
    if (amount != null) items.get(name).add(amount.replaceAll("\\s+", ""));
  }

  private static void parsePiece(String piece, boolean allowBare, Map<String, List<String>> items) {
    Matcher m = QTY.matcher(piece);
    if (!m.find()) {
      if (allowBare || piece.trim().endsWith("调味")) record(items, piece, null);
      return;
    }
    int last = 0;
    boolean more;
    do {
      String amount = m.group();
      String left = piece.substring(last, m.start()).trim();
      last = m.end();
      more = m.find();
      if (!cleanName(left).isEmpty()) {
        record(items, left, amount);
        while (more && piece.substring(last, m.start()).matches("\\s*[约/／]?\\s*")) {
          last = m.end();
          more = m.find();
        }
      } else {
        String right = piece.substring(last, more ? m.start() : piece.length());
        String name = TAIL_CUT.matcher(right.trim()).replaceFirst("")
            .replaceFirst("^[\\s约大约仅]+", "")
            .split("[\\s蒸烤抓搅翻撒淋盛沥至后摊铺取]", 2)[0];
        name = DESCRIPTION.split(name, 2)[0];
        if (!name.isEmpty()) {
          record(items, name, amount);
          int idx = right.indexOf(name);
          if (idx >= 0) last += idx + name.length();
        }
      }
    } while (more);
  }

  private static boolean isPureListLine(String sentence) {
    String clean = TAIL_CUT.matcher(sentence).replaceFirst("").trim();
    if (!clean.matches(".*[+＋、].*") || POST_ACTION.matcher(clean).find() || PRE_ACTION.matcher(clean).find()) return false;
    String[] parts = clean.split("[+＋、和与]+");
    if (parts.length < 2) return false;
    int good = 0;
    for (String p : parts) {
      String t = p.trim();
      if (t.matches(".*[加放倒撒淋炒煮煎炸焖炖蒸烤爆拌抓切洗泡].*")) return false;
      if (QTY.matcher(t).find()) { good++; continue; }
      String c = cleanName(t);
      if (c.isEmpty() || c.length() > 5) return false;
      if (SEASONING.matcher(c).matches() || c.equals("葱姜水") || c.equals("油葱姜蒜") || c.equals("腐竹")) good++;
    }
    return good >= 1;
  }

  private static boolean parseStepSentence(String sentence, boolean afterAdd, Map<String, List<String>> items) {
    if (COMMENT.matcher(sentence).find() || sentence.matches(".*(?:喝|(?<!能)吃(?!辣)|点赞|收藏|关注|推荐|评论|艾特|#).*")) return false;
    if (sentence.matches("^\\s*(?:让|使|令|这样|否则|反之|其实|如果|想要).*") && !QTY.matcher(sentence).find()) return false;
    if (isPureListLine(sentence)) {
      for (String p : TAIL_CUT.matcher(sentence).replaceFirst("").trim().split("[+＋、和与]+")) parsePiece(p, true, items);
      return afterAdd;
    }
    boolean hasPost = false;
    List<int[]> spans = new ArrayList<>();
    Matcher post = POST_ACTION.matcher(sentence);
    while (post.find()) spans.add(new int[] {post.start(), post.end()});
    if (!spans.isEmpty() && spans.get(0)[0] > 0) {
      String head = sentence.substring(spans.get(0)[0], spans.get(0)[1]);
      String before = sentence.substring(0, spans.get(0)[0]).trim();
      if (head.matches(".*(?:加[入]?|卷进|裹上?)$") && !before.matches(".*(?:依次|调味|根据).*")) {
        for (String p : before.split("[+＋、和与]+")) {
          String t = p.trim();
          if (t.isEmpty()) continue;
          if (QTY.matcher(t).find()) parsePiece(t, false, items);
          else { String c = cleanName(t); if (!c.isEmpty() && c.length() <= 5) record(items, t, null); }
        }
      } else if (before.matches(".*把[\\p{IsHan}]{1,5}$") && head.matches(".*(?:倒入|放入|加入)$")) {
        record(items, before.replaceFirst("^.*把", ""), null);
      }
    }
    for (int i = 0; i < spans.size(); i++) {
      int end = i + 1 < spans.size() ? spans.get(i + 1)[0] : sentence.length();
      String seg = TAIL_CUT.matcher(sentence.substring(spans.get(i)[1], end)).replaceFirst("").trim();
      if (seg.isEmpty()) continue;
      hasPost = true;
      for (String p : seg.split("[+＋、和与]+")) parsePiece(p, true, items);
    }
    if (hasPost) return sentence.matches(".*(?:依次|分别|调味|料汁|摆上|撒上).*") || sentence.endsWith("加入") || sentence.endsWith("加");
    if (sentence.endsWith("依次加入") || sentence.endsWith("调味")) return true;
    Matcher pre = PRE_ACTION.matcher(sentence);
    if (pre.find()) {
      String before = TAIL_CUT.matcher(sentence.substring(0, pre.start())).replaceFirst("").trim();
      for (String p : before.split("[+＋、和与]+|(?<![食使可不备])用(?![来于途])")) {
        String t = p.trim();
        if (t.isEmpty()) continue;
        if (QTY.matcher(t).find()) parsePiece(t, false, items);
        else { String c = cleanName(t); if (!c.isEmpty() && c.length() <= 5) record(items, t, null); }
      }
      return false;
    }
    Matcher qm = QTY.matcher(sentence);
    if (qm.find()) {
      String c = cleanName(sentence.replaceAll(QTY.pattern(), "").trim());
      if (!c.isEmpty() && c.length() <= 4 && !c.matches(".*[的和与里带香到炒煮煎翻].*")
          && (afterAdd || SEASONING.matcher(c).matches() || c.matches(".*(?:辣椒|葱|姜|蒜|鱼|虾|肉|蛋|菇|瓜|菜|豆|萝卜)")))
        parsePiece(sentence, false, items);
      return afterAdd;
    }
    if (afterAdd) {
      String c = cleanName(sentence);
      if (!c.isEmpty() && SEASONING.matcher(c).matches()) { record(items, sentence, null); return true; }
    }
    String c = cleanName(sentence);
    if (c.matches(".*(?:鱼片|肉片|肉丝|鸡腿肉|腐竹)$") && c.length() <= 4) record(items, c, null);
    return false;
  }

  private static void parseClause(String line, boolean inFood, Map<String, List<String>> items) {
    line = STEP_NUM.matcher(line).replaceFirst("").replaceFirst("^[-*•·]\\s*", "")
        .replaceAll("[（(][^）)]*[）)]", "").replaceAll(NUM + "\\s*个\\s*小时", "");
    if (!inFood) line = line.replaceAll("\\s+(?=(?:加|放|倒|淋|撒|下入|调入|焯水|翻炒|炖|煮|收汁|期间))", "，");
    boolean afterAdd = false;
    for (String sentence : line.split("[，,。；;：:！!？?]+")) {
      sentence = sentence.trim();
      if (sentence.isEmpty()) continue;
      if (inFood) {
        if (sentence.matches(".*(?:点赞|收藏|关注|评论|艾特).*")) continue;
        for (String piece : sentence.split("[+＋、和与]+")) {
          if (COMMENT.matcher(piece).find()) continue;
          Matcher action = Pattern.compile("加[入上]?|放[入进上]?|倒入").matcher(piece);
          int from = 0;
          while (action.find()) { parsePiece(piece.substring(from, action.start()), true, items); from = action.end(); }
          parsePiece(piece.substring(from), true, items);
        }
      } else {
        afterAdd = parseStepSentence(sentence, afterAdd, items);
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

  private static final String[][] ALIASES = {
      {"鸡腿肉", "鸡肉"}, {"鸡腿肉", "鸡块"}, {"鸡翅中", "鸡翅"}, {"牛肉", "牛肉片"},
      {"大虾", "虾"}, {"鲜虾", "虾"}, {"瘦肉", "肉丝"},
      {"葱", "葱花"}, {"葱", "葱段"}, {"葱", "葱白"},
      {"姜", "姜片"}, {"姜", "姜末"}, {"姜", "姜丝"},
      {"蒜", "蒜末"}, {"蒜", "蒜片"}, {"蒜", "蒜蓉"}, {"蒜", "蒜粒"}, {"蒜末", "蒜蓉"},
      {"鱿鱼", "鱿鱼条"}, {"鱿鱼", "鱿鱼圈"}, {"鱿鱼", "鱿鱼丁"},
      {"韭菜", "韭菜段"}, {"鸡蛋", "蛋液"}, {"鸡蛋", "鸡蛋液"}
  };

  private static String findSameFood(Map<String, List<String>> map, String key) {
    if (map.containsKey(key)) return key;
    String base = CUT_PART.matcher(key).replaceFirst("");
    if (!base.isEmpty() && !base.equals(key) && map.containsKey(base)) return base;
    for (String[] p : ALIASES) {
      if (key.equals(p[0]) && map.containsKey(p[1])) return p[1];
      if (key.equals(p[1]) && map.containsKey(p[0])) return p[0];
    }
    if (key.length() >= 2) {
      boolean isSeas = seasoning(key);
      for (String existing : map.keySet()) {
        if (existing.length() >= 2 && seasoning(existing) == isSeas
            && (existing.endsWith(key) || key.endsWith(existing))) return existing;
      }
    }
    return null;
  }

  static String canonicalName(String name) {
    if (name == null) return "";
    switch (name) {
      case "葱段": case "葱花": case "葱白": case "小葱": return "葱";
      case "大葱段": return "大葱";
      case "姜片": case "姜末": case "姜丝": case "生姜": return "姜";
      case "蒜末": case "蒜片": case "蒜蓉": case "蒜粒": case "蒜瓣": case "大蒜": return "蒜";
      case "鱿鱼条": case "鱿鱼圈": case "鱿鱼丁": return "鱿鱼";
      case "韭菜段": return "韭菜";
      case "包菜丝": return "包菜";
      case "土豆块": case "土豆片": case "土豆泥": return "土豆";
      case "青椒块": case "青椒丝": return "青椒";
      case "胡萝卜块": case "胡萝卜丝": return "胡萝卜";
      case "番茄丁": case "番茄块": return "番茄";
      case "玉米段": return "玉米";
      case "蛋液": case "鸡蛋液": return "鸡蛋";
      case "牛肉片": case "牛肉丝": return "牛肉";
      case "食盐": return "盐";
      default: return name;
    }
  }

  static List<String[]> build(List<String> texts) { return build(texts, Collections.emptyMap()); }

  static List<String[]> build(List<String> texts, Map<Integer, List<String[]>> adjusted) {
    Map<String, LinkedHashMap<String, Double>> nums = new LinkedHashMap<>();
    Map<String, LinkedHashSet<String>> loose = new LinkedHashMap<>();
    if (texts == null) return new ArrayList<>();
    for (int i = 0; i < texts.size(); i++) {
      String text = texts.get(i);
      if (!adjusted.containsKey(i) && (text == null || text.trim().isEmpty())) continue;
      Map<String, List<String>> foods = new LinkedHashMap<>(), steps = new LinkedHashMap<>();
      boolean hasAdjusted = adjusted.containsKey(i);
      if (hasAdjusted) for (String[] food : adjusted.get(i)) {
        String key = canonicalName(food[1]);
        foods.putIfAbsent(key, new ArrayList<>());
        String amt = food[2].replaceAll("[（(][^）)]*[）)]", "").trim();
        if (!amt.isEmpty()) foods.get(key).add(amt);
      }
      List<String> lines = new ArrayList<>();
      int firstStruct = -1;
      for (String raw : (text == null ? "" : text).split("[\\r\\n]+|[，,。;； ]+(?=(?:做法|制作步骤|步骤)\\s*[：:])")) {
        String t = normalizeText(PREPARED.matcher(stripLine(raw)).replaceAll(""));
        if (t.isEmpty() || t.startsWith("作者声明")) continue;
        lines.add(t);
        if (firstStruct < 0) {
          String noParen = t.replaceAll("[（(][^）)]*[）)]", "").trim();
          if (STRUCT_HEAD.matcher(noParen).matches() || PORTION_HEAD.matcher(t).matches()
              || STEP_HEAD.matcher(noParen).matches() || STEP_NUM.matcher(t).find()) firstStruct = lines.size() - 1;
        }
      }
      int state = 0; // 0=NONE, 1=FOOD, 2=STEP, 3=SKIP
      boolean seenStruct = false, hasFoodSection = hasAdjusted;
      List<String> skipped = new ArrayList<>();
      for (int li = Math.max(0, firstStruct); li < lines.size(); li++) {
        String t = lines.get(li), noParen = t.replaceAll("[（(][^）)]*[）)]", "").trim();
        Matcher pm = PORTION_HEAD.matcher(t);
        if (pm.matches()) { state = 1; seenStruct = true; hasFoodSection = true; parseClause(pm.group(1), true, foods); continue; }
        if (FOOD_HEAD.matcher(noParen).matches()) {
          boolean fullFood = STRUCT_HEAD.matcher(noParen).matches();
          if (hasAdjusted && !fullFood) {
            if (t.contains("：") || t.contains(":"))
              parseClause(t.replaceFirst("^[^：:]*[：:]", ""), true, steps);
            continue;
          }
          state = 1; seenStruct = true; if (fullFood) hasFoodSection = true;
          if (!hasAdjusted && (t.contains("：") || t.contains(":")))
            parseClause(t.replaceFirst("^[^：:]*[：:]", ""), true, (fullFood || hasFoodSection) ? foods : steps);
          continue;
        }
        if (STEP_HEAD.matcher(noParen).matches()) {
          state = 2; seenStruct = true;
          if (t.contains("：") || t.contains(":")) parseClause(t.replaceFirst("^[^：:]*[：:]", ""), false, steps);
          continue;
        }
        if (SKIP_HEAD.matcher(noParen).matches()) {
          state = 3;
          if (t.contains("：") || t.contains(":")) skipped.add(t.replaceFirst("^[^：:]*[：:]", ""));
          continue;
        }
        if (state == 3) { if (!seenStruct && STEP_NUM.matcher(t).find()) state = 2; else { skipped.add(t); continue; } }
        if (SHORT_STEP_TITLE.matcher(t).matches()) { state = 2; continue; }
        if (state == 1 && t.matches("^.{0,4}腌制\\s*[：:].*$")) { state = 2; continue; }
        if (state == 1 && (STEP_NUM.matcher(t).find() || FOOD_EXIT.matcher(t).find())) state = 2;
        if (hasAdjusted && state == 1) continue;
        parseClause(t, state == 1, state == 1 ? foods : steps);
      }
      if (foods.isEmpty() && steps.isEmpty() && !skipped.isEmpty()) for (String t : skipped) parseClause(t, false, steps);
      for (Map.Entry<String, List<String>> e : steps.entrySet()) {
        String key = e.getKey(); List<String> val = e.getValue();
        if (key.equals("蛋液") && val.isEmpty() && (foods.containsKey("鸡蛋") || steps.containsKey("鸡蛋"))) continue;
        String match = findSameFood(foods, key);
        if (match != null) { if (!hasExact(foods.get(match)) && hasExact(val)) foods.put(match, val); continue; }
        if (hasAdjusted && val.isEmpty()) continue;
        if (hasFoodSection && !seasoning(key) && !hasExact(val)) continue;
        foods.put(key, val);
      }
      for (String[] p : ALIASES) {
        if (foods.containsKey(p[0]) && foods.containsKey(p[1])) {
          List<String> keep = foods.get(p[0]), drop = foods.remove(p[1]);
          if (!hasExact(keep) && hasExact(drop)) foods.put(p[0], drop);
        }
      }
      for (Map.Entry<String, List<String>> e : foods.entrySet()) {
        String name = canonicalName(e.getKey());
        if (e.getValue().isEmpty()) add(nums, loose, name, "适量", false);
        for (String amount : e.getValue()) add(nums, loose, name, amount, hasAdjusted);
      }
    }
    List<String[]> out = new ArrayList<>();
    for (Map.Entry<String, LinkedHashMap<String, Double>> e : nums.entrySet()) {
      String text = formatAmounts(e.getValue(), loose.get(e.getKey()));
      if (!text.isEmpty()) out.add(new String[] {e.getKey(), text});
    }
    return out;
  }

  private static String join(List<String> list) {
    StringBuilder sb = new StringBuilder();
    for (String s : list) { if (sb.length() > 0) sb.append('、'); sb.append(s); }
    return sb.toString();
  }
}
