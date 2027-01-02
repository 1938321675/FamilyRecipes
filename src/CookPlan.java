package cn.family.cookbook;

import java.util.*;
import java.util.regex.*;

final class CookPlan {
  static class Step {
    String dish, text;
    int minutes, seconds, start, startSeconds;
    boolean waitOnly, estimated, soupPot;

    Step(String dish, String text, int minutes, boolean waitOnly, boolean estimated) {
      this.dish = dish;
      this.text = text;
      this.minutes = minutes;
      this.seconds = minutes * 60;
      this.waitOnly = waitOnly;
      this.estimated = estimated;
    }

    Step timed(int seconds) {
      if (seconds > 0) {
        this.seconds = seconds;
        minutes = (int) Math.ceil(seconds / 60.0);
        estimated = false;
      }
      return this;
    }
  }

  private static final String NUMBER = "(?:[0-9]{1,5}(?:\\.[0-9]+)?|半|[一二两三四五六七八九十]{1,3})";
  private static final Pattern TIME = Pattern.compile("(?:" + NUMBER + "\\s*[-~～至到—]\\s*)?(" + NUMBER
      + ")\\s*个?\\s*(半?小时半?|分钟半?|min(?![a-zA-Z])|秒钟?|sec(?![a-zA-Z])|分(?!量|成|开|之|熟))", Pattern.CASE_INSENSITIVE);
  private static final Pattern WAIT = Pattern.compile("腌(?!制?[好过完料菜的])制?|浸泡|泡发|泡(?=水|在|入|软|\\s*"
      + NUMBER + ")|静置|醒面|发酵|冷藏|晾凉");
  private static final Pattern NO_WAIT = Pattern.compile("(?:无需|不用|不需[要]?|不要|不必|免|不)(?:再|提前)?(?:腌制?|浸泡?|泡发?|静置|醒面|发酵|冷藏|晾凉)");
  private static final Pattern SHORT_HEAD = Pattern.compile("^([^：:，,。；;]{1,10})[：:]\\s*(.+)$");
  private static String stripWaitHead(String line) {
    Matcher m = SHORT_HEAD.matcher(line);
    return m.matches() && durationSeconds(m.group(1)) == 0 ? m.group(2) : line;
  }
  private static boolean isWait(String line) {
    String target = stripWaitHead(line);
    return WAIT.matcher(target).find() && !NO_WAIT.matcher(target).find();
  }
  private static int defaultWaitMinutes(String line) {
    if (line.matches(".*(?:一下|片刻|一会|一会儿|稍|略).*")) return 5;
    if (line.matches(".*(?:泡发|发酵|醒面|冷藏).*")) return 20;
    return 10;
  }

  private static final Pattern HOT = Pattern.compile("[焯煮炒炖煎炸烤蒸焖烫煸烧撇熬煲]|收汁|锅中|锅内|开火|加热");
  private static final Pattern ACTION = Pattern.compile("[洗切剁拍拌搅揉抓捞沥倒淋撒捣煮焯炒煎煸炖炸烤蒸焖烫烧腌浸泡撇熬煲剖挖撕剥掰削剪冲漂淘滤筛划]|刮(?!油|脂)|水开|沸腾|^加|^下(?!面|次|一步)|^放盐|[转改]小火"
      + "|改刀|勾芡|回锅|复炸|熄火|留底油|装碗|揭盖|开盖|备用"
      + "|备料|备菜|准备|去皮|去瓤|去籽|打散|打发|加盐|加水|加入|放入|下入|入锅|下锅|热锅|热油|开火|关火|调味|收汁|出锅|装盘|盛出|盛入"
      + "|翻面|裹粉|裹(?!满|匀)|抹匀|码放|摆盘|盖盖|盖上|取出|挤干|控水|调匀|调汁|调酱|翻拌|炒熟|定型|断生|放点|放少许|浇");
  private static final Pattern PROMO = Pattern.compile(".*(?:点赞|收藏|关注|转发|强烈推荐|赶紧学|太好吃|超好吃|一学就会|这样做|这样炒|这样煮|这样炖|分享一道|低卡低脂|清热|祛湿|刮油|解腻|减脂|营养丰富|美容养颜|开胃下饭|下饭神器|口感[脆嫩爽滑鲜]|全家都爱|大人小孩|适合周末|更适合|问题往往|不仅不腥不老|气血是人体的根本|气xue是人体的根本|真的不是夸张|一会儿就被夹光|越吃越上头|一定要试试|厨房小白也能|今晚配饭|想喝点热乎|你更爱|夏天的快乐|甜咸不腻|尝?试新菜的过程|简单，上手快|口感嫩到脱骨|虾肉Q弹多汁|配米饭我都能多干|拌着?米饭|巨下饭|记得多留|杏鲍菇口感厚实|炒出来不老不柴|先炒[:：]|这样.*不需要焯水|不用放料酒).*");
  private static final Pattern PURE_INGREDIENT = Pattern.compile("^(?:少量|少许|适量|若干).*");
  private static final Pattern COOK_OP = Pattern.compile("[加放倒淋撒拌抓切洗炒煮炖蒸煎炸烤焖捞沥挤打热留关出盛装焯腌泡剖挖撕剥掰削剪冲裹]|刮(?!油|脂)");
  private static final Pattern SHORT_LEAD = Pattern.compile("(?:(?:锅内|锅中)?(?:留底油|热锅|热油|少油|放油|倒油)|加入?|放入?|加盐|倒入?|撒入?|淋入?|下(?!面|次|一步)).*");
  private static final Pattern SPLIT_NUM = Pattern.compile("(?m)^[ \\t]*(?:步骤\\s*)?(?:([①-⑳])|第([一二三四五六七八九十0-9]+)步|([0-9]{1,2})(?:[.．](?![0-9])|[、:：)）]|\\uFE0F?\\u20E3))[ \\t]*");

  private static final Pattern SIMMER = Pattern.compile("[炖煲]|慢煮|小火(?:熬|煮)|熬汤|煮汤");
  private static final Pattern HANDS = Pattern.compile("[焯炒煎炸搅翻撇]|收汁|大火|烧开|煮开|煮沸|沸腾|看火|看守|不停|不断");
  private static final Pattern START_POT = Pattern.compile("[锅焯煮炖煲烧熬烫撇]|开火|加热|[加倒注].*水|放入|倒入|下入|加入|水开|沸腾");

  private static boolean simmer(String dish, String line) {
    return !HANDS.matcher(line).find() && (SIMMER.matcher(line).find()
        || (dish.contains("汤") && line.matches(".*[煮熬].*")));
  }

  // 做菜入口独用：允许子菜内部重新编号，但不把目录、食材清单当作做法。
  static List<String[]> collection(String title, String text) {
    if (title == null || text == null) return Collections.emptyList();
    int count = Import.dishCount(title);
    if (count < 2 && !title.matches(".*(?:合集|大全|系列).*")) return Collections.emptyList();
    List<String[]> dishes = Import.dishes(title, text);
    if (dishes.isEmpty()) {
      dishes = new ArrayList<>();
      Pattern heading = Pattern.compile("^(?:第?[一二三四五六七八九十0-9]{1,3}(?:道|款|[、.．)）:：]|\\uFE0F?\\u20E3|(?=[\\s|｜]))|[①-⑳])?"
          + "[\\s:：|｜\\p{So}\\uFE0F]*(?:菜名[:：]\\s*)?【?([\\p{IsHan}]{2,16})】?(?:[：:｜| \\t]+(.*))?$");
      StringBuilder body = new StringBuilder();
      for (String raw : text.split("[\\r\\n]+")) {
        String line = raw.trim();
        Matcher m = heading.matcher(line);
        if (m.matches() && dishHeading(m.group(1))) {
          if (!dishes.isEmpty()) dishes.get(dishes.size() - 1)[1] = body.toString().trim();
          dishes.add(new String[] {m.group(1), ""});
          body.setLength(0);
          if (m.group(2) != null) body.append(m.group(2));
        } else if (!dishes.isEmpty()) body.append('\n').append(line);
      }
      if (!dishes.isEmpty()) dishes.get(dishes.size() - 1)[1] = body.toString().trim();
    }
    if (dishes.size() < 2 || count > 1 && dishes.size() != count) return Collections.emptyList();
    Set<String> names = new HashSet<>();
    for (String[] d : dishes) {
      if (!names.add(d[0]) || !dishHeading(d[0])) return Collections.emptyList();
      String method = d[1].replaceAll("(?m)^【?(?:食材|用料|材料|配料|调料)】?[:：].*$", "");
      if (!ACTION.matcher(method).find() && !HOT.matcher(method).find()) return Collections.emptyList();
    }
    return dishes;
  }

  private static boolean dishHeading(String name) {
    return !name.matches("(?:大火|小火|中火|切|加|放|下|倒|热锅|锅中|翻炒|煮开|焯水|洗|捞|撒|装盘|收汁|关火|调味|做法|步骤|食材|备料|炖至|炒至).*|.*(?:秒|炒匀|炒熟|备用|烧开|煮沸|变软|变色|入锅)$")
        && name.equals(Import.shortName("", name));
  }

  static List<Step> parse(String dish, String text) {
    return parse(dish, text, "");
  }

  static List<Step> parse(String dish, String text, String photoText, Import.Detail adjusted) {
    if (adjusted == null) return parse(dish, text, photoText);
    List<Step> steps;
    if (adjusted.manualSteps) {
      // 手动步骤已按人数换算。逐行保留，即使没有可识别的动作词也不丢弃。
      steps = new ArrayList<>();
      for (String[] row : adjusted.steps) {
        if (row == null || row.length < 2) continue;
        String head = row[0] == null ? "" : row[0].trim();
        String body = row[1] == null ? "" : row[1].trim();
        if (body.isEmpty()) continue;
        String line = (head + " " + body).trim();
        int seconds = estimateSeconds(line);
        Step step = new Step(dish, line, (seconds + 59) / 60, false, true);
        step.seconds = seconds;
        steps.add(step.timed(durationSeconds(line)));
      }
      finishSteps(steps, dish);
    } else {
      steps = parseDetailSteps(dish, adjusted.steps);
      if (steps.isEmpty()) {
        steps = parse(dish, text, photoText);
        if (adjusted.counts != null) for (Step step : steps) step.text = adjusted.scaleStep(step.text);
      }
    }
    if (steps.isEmpty() || (adjusted.counts == null && !adjusted.manualFoods && !adjusted.manualSteps)
        || (adjusted.foods.isEmpty() && adjusted.portion.isEmpty())) return steps;
    StringBuilder prep = new StringBuilder(adjusted.portion);
    for (String[] food : adjusted.foods) prep.append("  ").append(food[1]).append(food[2]);
    Step first = steps.get(0);
    first.text = prep + "（调味料酌量）\n" + first.text;
    return steps;
  }

  private static final Pattern BOIL_SIMMER = Pattern.compile("(?<=烧开|煮开|煮沸|沸腾|水开)后?[，,\\s]*(?=[转改]?小火(?:炖|熬|煮|煲)|慢煮|炖煮)");

  private static List<Step> parseDetailSteps(String dish, List<String[]> rows) {
    if (rows == null || rows.isEmpty()) return Collections.emptyList();
    List<String[]> kept = new ArrayList<>();
    boolean hasValid = false;
    for (String[] row : rows) {
      if (row == null || row.length < 2) continue;
      String head = row[0] == null ? "" : row[0].trim();
      String body = row[1] == null ? "" : row[1].trim();
      if (body.isEmpty()) continue;
      String line = head.isEmpty() ? body : head + "：" + body;
      if (line.isEmpty() || Import.METHOD.matcher(line).matches() || Import.FOOD.matcher(line).matches()
          || Import.END.matcher(line).matches() || Import.EMOJI_LINE.matcher(line).matches()
          || line.matches(".*[？?].*")) continue;
      int sec = durationSeconds(line);
      hasValid |= isWait(line) || sec > 0 || ACTION.matcher(line).find() || HOT.matcher(line).find();
      kept.add(new String[] {head, body, line});
    }
    if (!hasValid) return Collections.emptyList();
    List<Step> steps = new ArrayList<>();
    for (String[] item : kept) {
      String head = item[0], body = item[1], line = item[2];
      int sec = durationSeconds(line);
      boolean wait = isWait(line);
      if (wait && !HOT.matcher(line).find()) {
        String prep = preparation(line);
        if (!prep.isEmpty()) {
          int ps = prepSeconds(prep, false);
          Step start = new Step(dish, "准备并开始：" + prep, (ps + 59) / 60, false, true);
          start.seconds = ps;
          steps.add(start);
        }
        String waitText = sec > 0 ? waiting(line, sec) : (head.isEmpty() ? "等待完成" : "等待：" + head);
        steps.add(new Step(dish, waitText, defaultWaitMinutes(line), true, true).timed(sec));
      } else if (wait) {
        int before = steps.size();
        splitActions(steps, dish, line, head);
        if (steps.size() == before) addDetailStep(steps, dish, line, sec);
        else restoreLeading(steps.get(before), body.isEmpty() ? line : body);
      } else {
        if (sec > 0 && !simmer(dish, line) && SIMMER.matcher(line).find()) {
          String[] split = BOIL_SIMMER.split(line, 2);
          if (split.length == 2 && durationSeconds(split[1]) > 0 && simmer(dish, split[1])) {
            addDetailStep(steps, dish, split[0].trim(), durationSeconds(split[0]));
            addDetailStep(steps, dish, split[1].trim(), durationSeconds(split[1]));
            continue;
          }
        }
        addDetailStep(steps, dish, line, sec);
      }
    }
    return steps.isEmpty() ? steps : finishSteps(steps, dish);
  }

  private static void restoreLeading(Step first, String text) {
    if (first.waitOnly) return;
    String[] segs = text.split("[，,。；;！!\\r\\n]+");
    StringBuilder missed = new StringBuilder();
    for (int k = 0; k < segs.length - 1; k++) {
      String seg = segs[k].trim();
      if (seg.isEmpty()) continue;
      if (isWait(seg) || ACTION.matcher(seg).find() || HOT.matcher(seg).find()
          || durationSeconds(seg) > 0 || first.text.contains(seg)) break;
      if (missed.length() > 0) missed.append('，');
      missed.append(seg);
    }
    if (missed.length() > 0) {
      first.text = first.text.startsWith("准备并开始：")
          ? "准备并开始：" + missed + "，" + first.text.substring("准备并开始：".length())
          : missed + "，" + first.text;
    }
  }

  private static void addDetailStep(List<Step> steps, String dish, String line, int sec) {
    int est = estimateSeconds(line);
    Step step = new Step(dish, line, (est + 59) / 60, false, true);
    step.seconds = est;
    steps.add(step.timed(sec));
  }

  static List<Step> parse(String dish, String text, String photoText) {
    List<Step> steps = new ArrayList<>();
    // 正文的明确步骤优先；图片同样按编号识别，再回退到散文做法。
    for (String source : new String[] {text, photoText}) {
      for (String[] part : Import.cooking(source)) {
        String title = part[0], body = part[1];
        int first = steps.size();
        splitActions(steps, dish, body, title);
        if (title.isEmpty() || first == steps.size()) continue;
        int seconds = durationSeconds(title);
        Step target = steps.get(steps.size() - 1);
        if (isWait(title) && !HOT.matcher(title).find()) {
          if (NO_WAIT.matcher(body).find()) continue;
          int i = first;
          while (i < steps.size() && !steps.get(i).waitOnly) i++;
          if (i == steps.size()) {
            // 标题说明等待，正文已包含抓匀、加水等准备动作。
            steps.add(new Step(dish, "等待：" + title, defaultWaitMinutes(title), true, true).timed(seconds));
            continue;
          }
          target = steps.get(i);
        } else if (TIME.matcher(body).find()) continue;
        if (seconds > 0 && simmer(dish, title) && !body.matches("(?s).*(?:搅|翻|收汁|不停|不断).*")
            && !simmer(dish, target.text)) {
          steps.add(new Step(dish, title, 0, false, false).timed(seconds));
          continue;
        }
        if (target.estimated && seconds > 0) {
          target.timed(seconds);
          if (target.waitOnly) target.text = "等待：" + title;
          else if (title.contains("炒") && !target.text.contains(title)) target.text = title + "，" + target.text;
        }
      }
      if (!steps.isEmpty()) break;
    }
    if (steps.isEmpty() && text != null) split(steps, dish, text);
    if (steps.isEmpty() && photoText != null) split(steps, dish, photoText);
    return finishSteps(steps, dish);
  }

  private static List<Step> finishSteps(List<Step> steps, String dish) {
    if (steps.isEmpty()) steps.add(new Step(dish, "请参照原菜谱补充做法", 10, false, true));
    boolean soup = dish.contains("汤");
    for (Step step : steps) soup |= SIMMER.matcher(step.text).find();
    if (soup) {
      boolean inPot = false;
      for (int i = 0; i < steps.size(); i++) {
        Step step = steps.get(i);
        if (step.waitOnly) continue;
        inPot |= START_POT.matcher(step.text).find();
        step.soupPot = inPot;
        if (step.estimated || !simmer(dish, step.text)) continue;
        if (i + 1 < steps.size()) {
          // 收汁后的翻动属于收汁阶段，不要求全程看守前面的慢炖。
          String next = steps.get(i + 1).text;
          Matcher stir = Pattern.compile("(?:期间|中途|不时|不断|不停|需|每隔|随时|全程).*[搅翻]").matcher(next);
          if (stir.find() && !next.substring(0, stir.start()).contains("收汁")) continue;
        }
        // 单独写“炖50分钟”也必须先有人上锅、调火，不能在另一道菜动手时自行启动。
        String prep = preparation(step.text);
        int ps = prepSeconds(prep, true);
        Step start = new Step(dish, "准备并开始：" + prep, (ps + 59) / 60, false, true);
        start.seconds = ps;
        start.soupPot = true;
        steps.add(i++, start);
        step.waitOnly = true;
        step.text = waiting(step.text, step.seconds);
      }
    }
    return steps;
  }

  private static void split(List<Step> steps, String dish, String body) {
    // 若有明确做法章节头，直接截掉其之前的食材/引言段；再截断结尾的小贴士/特点/宣传段。
    String[] lines = body.split("[\\r\\n]+");
    int from = 0;
    for (int i = 0; i < lines.length; i++)
      if (Import.METHOD.matcher(Import.stripDecor(lines[i])).matches()) from = i + 1;
    StringBuilder trimmed = new StringBuilder();
    boolean skipHead = false, inFood = false;
    for (int i = from; i < lines.length; i++) {
      String raw = lines[i].trim();
      String line = Import.stripDecor(raw);
      if (line.isEmpty() || line.matches("^[（(]?[#＃].*")) continue;
      if (line.matches("^[0-9一二两三四五六七八九十~～至–-]+\\s*人份?配餐量.*")) {
        inFood = false;
        continue;
      }
      if (Import.END.matcher(line).matches()) {
        if (trimmed.length() > 0) break;
        skipHead = true;
        inFood = false;
        continue;
      }
      if (Import.EMOJI_LINE.matcher(line).matches()) {
        if (trimmed.length() > 0 && !ACTION.matcher(line).find() && !HOT.matcher(line).find()) break;
        continue;
      }
      if (Import.FOOD.matcher(line).matches()) {
        if (trimmed.length() > 0 && inFood) continue;
        if (trimmed.length() == 0) { inFood = true; skipHead = false; continue; }
      }
      if (skipHead) {
        if (SPLIT_NUM.matcher(line).find() || Import.METHOD.matcher(line).matches()) skipHead = false;
        else continue;
      }
      if (inFood) {
        if (SPLIT_NUM.matcher(line).find() || (!raw.equals(line) && (ACTION.matcher(line).find() || HOT.matcher(line).find()))
            || (line.length() > 16 && (ACTION.matcher(line).find() || HOT.matcher(line).find()))) inFood = false;
        else continue;
      }
      if (line.matches(".*[？?].*") && (trimmed.length() == 0 || i >= lines.length - 4)) continue;
      // 跳过带前置装饰符的短小标题（如“🔥 单面定型3分钟再翻”），避免与正文重复计时。
      if (!raw.equals(line) && line.length() <= 14 && !line.matches(".*[。；;]$")
          && !SPLIT_NUM.matcher(line).find() && i + 1 < lines.length
          && !lines[i + 1].trim().isEmpty() && !Import.END.matcher(Import.stripDecor(lines[i + 1])).matches())
        continue;
      if (trimmed.length() > 0) trimmed.append('\n');
      trimmed.append(line);
    }
    body = trimmed.toString();
    // 图片可能从中间一页开始，编号不连续时仍保留各段边界；从第 1 步开始则丢弃前言段。
    Matcher first = SPLIT_NUM.matcher(body);
    boolean startsAtOne = false;
    if (first.find()) {
      int k = first.group(1) != null ? first.group(1).charAt(0) - '①' + 1
          : first.group(2) != null ? (int) number(first.group(2)) : Integer.parseInt(first.group(3));
      startsAtOne = k == 1;
    }
    String[] parts = SPLIT_NUM.split(body, -1);
    if (!startsAtOne) {
      // 无编号时，换行后的入锅、拌料、出锅等独立操作另起一步，单独的调料和“翻炒均匀”仍接上文。
      for (String group : parts[0].split("[。；;！!]+|\\n\\s*\\n|[\\r\\n]+[ \\t]*(?=起锅|热锅|锅中|锅内|下锅|开火|关火|装盘|出锅|盛出"
          + "|(?:倒入|放入|下入|加入)[^，,\\r\\n]*锅|(?:加|放|倒|撒)[^，,\\r\\n]+(?:抓匀|拌匀|盛出|出锅|装盘))"))
        splitActions(steps, dish, group, null);
    }
    for (int i = 1; i < parts.length; i++) splitActions(steps, dish, parts[i], "");
  }

  private static final Pattern WAIT_TIME = Pattern.compile("(?:大约|约|至少)?(?:" + TIME + "\\s*)+(?:左右|以上)?");

  private static String preparation(String line) {
    return WAIT_TIME.matcher(line).replaceAll("").trim();
  }

  private static String waiting(String line, int seconds) {
    Matcher time = WAIT_TIME.matcher(line);
    return "等待：" + (time.find() ? time.group() : seconds % 60 == 0 ? seconds / 60 + "分钟" : seconds + "秒");
  }

  private static void splitActions(List<Step> steps, String dish, String group, String title) {
    group = group.replaceAll("(?m)^[ \\t]*【?(?:食材清单|食材准备|准备食材|所需食材|食材|用料|材料|主料|配料|辅料|调料|调味料|腌料)】?[ \\t]*(?:[:：](?![^。；;\\r\\n]*(?:洗净|切[片段丝块末丁]|抓匀|拌匀|翻炒))[^。；;\\r\\n]*?(?=做法|步骤|[。；;]|$)|$)", "");
    // 连写的“腌制20分钟后焯水30秒”也要分开，保留“1小时30分钟”等连续时长。
    group = group.replaceAll("[\\r\\n]+\\s*(?=" + TIME + ")", "");
    String[] clauses = group.split("[，,。；;！!\\r\\n]+|然后|接着|(?<!最)后(?=[将把放加倒切洗焯煮炒腌捞下浸取蒸煎烤撇])"
        + "|(?<=烧开|煮开|煮沸|沸腾|浮沫|水开)后?(?=转|改|小火|慢炖|炖|煲|撇)"
        + "|(?<=分钟|小时|秒钟|秒)\\s*(?:之?后)?再?\\s*(?=[捞取倒放加焯煮炒煎蒸烤切洗拌下入装出关盛焖炖腌浸泡翻转撇])");
    String pending = "";
    for (int idx = 0; idx < clauses.length; idx++) {
      String line = Import.stripDecor(clauses[idx]).replaceFirst("^【?(?:做法|步骤|制作步骤|烹饪步骤|做法步骤|制作方法|制作过程)】?[:：]?\\s*", "")
          .replaceAll("\\s*[#＃][^#＃\\r\\n]+[#＃]?\\s*", "").trim();
      if (line.isEmpty() || line.matches("^[（(]?[#＃].*") || line.equals(dish)
          || line.startsWith(dish + "丨") || line.startsWith(dish + "|")) continue;
      if (Import.METHOD.matcher(line).matches() || Import.FOOD.matcher(line).matches()
          || Import.END.matcher(line).matches() || Import.EMOJI_LINE.matcher(line).matches()
          || PROMO.matcher(line).matches()) continue;
      if (line.matches(".*[？?].*")) continue;
      if (pending.isEmpty() && line.matches("(?:泡椒|泡菜|炒菜油|烧烤料|蒸鱼豉油)\\s*(?:适量|少许|[0-9.一二三四五六七八九十半]+(?:克|勺|个|g|ml))?")) continue;
      if (pending.isEmpty() && PURE_INGREDIENT.matcher(line).matches() && !COOK_OP.matcher(line).find()) continue;
      // 相邻编号也可能只是在描述上一步快炒的终点，不再启动一次计时。
      if (pending.isEmpty() && !steps.isEmpty() && (title == null || title.isEmpty())
          && line.matches("(?:翻?炒)?[到至](?:包菜|菜叶|食材)?(?:稍微|微微|略微|略|微)?(?:变软|发软|变色|断生|透明|金黄|软)(?:即可)?")) {
        Step last = steps.get(steps.size() - 1);
        if (!last.waitOnly && last.text.contains("炒")) {
          last.text += "，" + line;
          continue;
        }
      }
      boolean idle = isWait(line) && !HOT.matcher(line).find();
      int seconds = durationSeconds(line);
      if (idle && seconds == 0) {
        // 紧邻下一子句自带明确等待时长时，并入准备动作，避免产生双重等待。
        for (int j = idx + 1; j < clauses.length; j++) {
          String next = clauses[j].trim();
          if (next.isEmpty()) continue;
          if (isWait(next) && !HOT.matcher(next).find() && durationSeconds(next) > 0) idle = false;
          break;
        }
      }
      if (!idle && seconds == 0) {
        // 动作后的调料、分量及换行说明属于同一步，不逐项计时；独立无动作词句一律过滤。
        if (pending.isEmpty() && !ACTION.matcher(line).find() && !HOT.matcher(line).find() && !NO_WAIT.matcher(line).find()) continue;
        pending = pending.isEmpty() ? line : pending + "，" + line;
        continue;
      }
      if (idle) {
        String prep = preparation(line);
        if (!pending.isEmpty()) prep = pending + "，" + prep;
        int ps = prepSeconds(prep, false);
        Step start = new Step(dish, "准备并开始：" + prep, (ps + 59) / 60, false, true);
        start.seconds = ps;
        steps.add(start);
        String wait = seconds > 0 ? waiting(line, seconds) : "等待完成";
        steps.add(new Step(dish, wait, defaultWaitMinutes(line), true, true).timed(seconds));
      } else {
        if (pending.isEmpty() && !ACTION.matcher(line).find() && !HOT.matcher(line).find()) continue;
        if (!pending.isEmpty() && !simmer(dish, line) && pending.length() <= 36
            && SHORT_LEAD.matcher(pending).matches()
            && !pending.matches(".*(?:炒成|煎至|盛出|煮开|烧开|焯水|打散).*"))
          line = pending + "，" + line;
        else addAction(steps, dish, pending, title);
        steps.add(new Step(dish, line, 0, false, false).timed(seconds));
      }
      pending = "";
    }
    addAction(steps, dish, pending, title);
  }

  private static int prepSeconds(String prep, boolean isSimmer) {
    if (isSimmer && !prep.matches(".*(?:洗|切|削|剥|剖|刮|挖|剁|焯).*")) return 60;
    return Math.max(15, Math.min(90, estimateSeconds(prep)));
  }

  private static int estimateSeconds(String text) {
    text = text.replace('\n', ' ');
    if (text.matches(".*(?:炖|煲|焖|熬|慢煮|小火煮|蒸|烤|收汁).*")) return 150;
    if (text.matches(".*(?:焯|烧开|煮开|煮沸|沸腾|炒成|炒蛋|煎蛋|煎至|蛋液下锅).*")) return 120;
    if (text.matches(".*(?:爆炒|翻炒(?!均?匀)|快炒|滑炒|煸炒|炒(?!香|均?匀|成|蛋)).*")) return 90;
    if (text.matches(".*(?:切[薄厚细大小]?[片丝块段丁末]|剖|挖|剁|去皮|去瓤|改刀|撕|剥|掰|削|剪|刮(?!油|脂)).*"))
      return text.matches(".*(?:加|抓|拌|洗|冲|挤|沥).*") ? 90 : 60;
    if (text.matches(".*(?:爆香|炒香|打散|冲洗|挤干|沥干|抓匀|拌匀).*")) return 45;
    if (text.matches(".*(?:倒[入回]?|放入?|下[入锅]|调匀|勾芡|清洗|洗净|淘|漂|滤|筛|控水|捞出|盛出|装盘|装碗|出锅|调味).*")) return 30;
    if (text.matches(".*(?:关火|熄火|翻面|盖盖|盖上|揭盖|开盖|热锅|热油|留底油|撒葱花|加|放|淋|撒).*")) return 15;
    return 45;
  }

  private static void addAction(List<Step> steps, String dish, String text, String title) {
    if (text.isEmpty() || NO_WAIT.matcher(text).matches()) return;
    if (!ACTION.matcher(text).find() && !HOT.matcher(text).find()) return;
    if (PURE_INGREDIENT.matcher(text).matches() && !COOK_OP.matcher(text).find()) return;
    int sec = estimateSeconds(text);
    Step action = new Step(dish, text, Math.max(1, (sec + 59) / 60), false, true);
    action.seconds = sec;
    steps.add(action);
  }

  private static int durationSeconds(String line) {
    if (NO_WAIT.matcher(line).find() && !HOT.matcher(line).find()) return 0;
    Matcher time = TIME.matcher(line);
    double seconds = 0;
    while (time.find()) {
      String unit = time.group(2).toLowerCase(Locale.ROOT);
      double n = number(time.group(1)) + (unit.contains("半") ? 0.5 : 0);
      seconds += n * (unit.contains("小时") ? 3600 : (unit.startsWith("分") || unit.equals("min")) ? 60 : 1);
    }
    return (int) Math.ceil(seconds);
  }

  private static double number(String s) {
    if (s.equals("半")) return 0.5;
    if (Character.isDigit(s.charAt(0))) return Double.parseDouble(s);
    String digits = "零一二三四五六七八九";
    s = s.replace('两', '二');
    int ten = s.indexOf('十');
    if (ten < 0) return digits.indexOf(s.charAt(0));
    return (ten == 0 ? 1 : digits.indexOf(s.charAt(0))) * 10
        + (ten + 1 == s.length() ? 0 : digits.indexOf(s.charAt(ten + 1)));
  }

  static List<Step> schedule(List<List<Step>> dishes) {
    List<Step> plan = new ArrayList<>();
    int n = dishes.size();
    int[] next = new int[n], ready = new int[n], priority = new int[n];
    int[] potEnd = new int[n], simmerTime = new int[n];
    for (int i = 0; i < n; i++) {
      List<Step> dish = dishes.get(i);
      priority[i] = nextWait(dish, 0);
      for (int j = 0; j < dish.size(); j++) {
        Step step = dish.get(j);
        if (step.soupPot) potEnd[i] = j + 1;
        if (step.soupPot && step.waitOnly) simmerTime[i] += step.seconds;
      }
    }
    int now = 0, owner = -1, potFree = 0;
    while (true) {
      int choice = -1, earliest = Integer.MAX_VALUE;
      for (int i = 0; i < n; i++) {
        List<Step> dish = dishes.get(i);
        if (next[i] == dish.size()) continue;
        Step candidate = dish.get(next[i]);
        if (candidate.soupPot && owner != -1 && owner != i) continue;
        int available = candidate.soupPot ? Math.max(ready[i], potFree) : ready[i];
        if (available > now) {
          earliest = Math.min(earliest, available);
          continue;
        }
        // 等待在前一步结束时立即开始，不推进人的时钟。
        if (candidate.waitOnly) { choice = i; break; }
        // 不把一个不可拆的动手操作排到汤锅需要加料或出锅的时间点上。
        if (owner >= 0 && owner != i && now + candidate.seconds > ready[owner]) continue;
        if (choice < 0 || simmerTime[i] > simmerTime[choice]
            || (simmerTime[i] == simmerTime[choice] && priority[i] > priority[choice])) choice = i;
      }
      if (choice < 0) {
        if (earliest == Integer.MAX_VALUE) break;
        now = earliest;
        continue;
      }
      Step step = dishes.get(choice).get(next[choice]++);
      step.startSeconds = now;
      step.start = now / 60;
      ready[choice] = now + step.seconds;
      if (step.soupPot) {
        // 加料、续炖直到最后一次用锅，均由同一道菜占锅。
        owner = next[choice] < potEnd[choice] ? choice : -1;
        potFree = ready[choice];
      }
      if (step.waitOnly) priority[choice] = nextWait(dishes.get(choice), next[choice]);
      else now = ready[choice];
      plan.add(step);
    }
    plan.sort(Comparator.comparingInt(step -> step.startSeconds));
    return plan;
  }

  static int totalMinutes(List<Step> plan) {
    int total = 0;
    for (Step s : plan) total = Math.max(total, s.startSeconds + s.seconds);
    return (total + 59) / 60;
  }

  static int estimateDishMinutes(String dish, String text, String photoText) {
    List<Step> steps = parse(dish == null ? "" : dish, text == null ? "" : text, photoText == null ? "" : photoText);
    if (steps.isEmpty() || (steps.size() == 1 && "请参照原菜谱补充做法".equals(steps.get(0).text))) return 0;
    return totalMinutes(schedule(Collections.singletonList(steps)));
  }

  static boolean isQuickDish(int minutes) {
    return minutes > 0 && minutes <= 15;
  }

  static int savedMinutes(List<Step> plan) {
    int total = 0, serial = 0;
    for (Step s : plan) {
      total = Math.max(total, s.startSeconds + s.seconds);
      serial += s.seconds;
    }
    return Math.max(0, (serial + 59) / 60 - (total + 59) / 60);
  }

  private static int nextWait(List<Step> dish, int from) {
    for (int i = from; i < dish.size(); i++) {
      Step step = dish.get(i);
      if (step.waitOnly) return step.seconds;
    }
    return 0;
  }

  private static int estMinutes(String[] c) {
    try { return c.length > 3 ? Integer.parseInt(c[3]) : 999; } catch (Exception e) { return 999; }
  }

  private static String pickOne(List<String[]> cands, Set<String> used, Set<String> types, boolean fast, Random rng) {
    List<String[]> fresh = new ArrayList<>(), all = new ArrayList<>();
    for (String[] c : cands) {
      if (used.contains(c[0]) || (types != null && !types.contains(c[1]))) continue;
      all.add(c);
      if ("0".equals(c[2])) fresh.add(c);
    }
    List<String[]> pool = fresh.isEmpty() ? all : fresh;
    if (pool.isEmpty()) return null;
    if (!fast) return pool.get(rng.nextInt(pool.size()))[0];
    pool.sort(Comparator.comparingInt(CookPlan::estMinutes));
    return pool.get(rng.nextInt(Math.max(1, Math.min(pool.size(), Math.min(5, (pool.size() + 1) / 2)))))[0];
  }

  static List<String[]> autoMenuCandidates(Map<String, String[]> choices, Map<String, Recipe> recipes, long now) {
    List<String[]> candidates = new ArrayList<>();
    for (Map.Entry<String, String[]> e : choices.entrySet()) {
      String key = e.getKey(); String[] item = e.getValue(); Recipe r = recipes.get(item[2]);
      if (key.endsWith("#all") || r == null) continue;
      boolean child = item.length > 3; String dish = child ? item[3] : item[0];
      long last = r.lastCooked(child ? item[5] : "");
      int est = estimateDishMinutes(dish, item[1], child ? "" : r.photoText());
      candidates.add(new String[] {key, child ? Import.type(dish, item[1]) : r.type(dish), last > 0 && now - last < 259200000L ? "1" : "0", String.valueOf(est)});
    }
    return candidates;
  }

  static String[][] menuSlots(int mode) {
    return mode == 1 ? new String[][] {{"烧炖", "蒸菜"}, {"小炒", "凉菜", "其他"}, {"小炒", "凉菜", "其他"}, {"汤"}}
        : mode == 2 ? new String[][] {{"小炒", "凉菜", "主食"}, {"汤"}}
        : new String[][] {{"烧炖", "蒸菜", "其他"}, {"小炒", "凉菜"}, {"汤"}};
  }

  private static int intAt(String[] c, int idx, int def) {
    try { return c.length > idx ? Integer.parseInt(c[idx]) : def; } catch (Exception e) { return def; }
  }

  private static String pickPref(List<String[]> cands, Set<String> used, Set<String> types,
      boolean fast, int maxMinutes, boolean preferFridge, Set<String> avoid, Random rng) {
    List<String[]> pool = new ArrayList<>();
    for (String[] c : cands) {
      if (!used.contains(c[0]) && (types == null || types.contains(c[1]))) pool.add(c);
    }
    if (pool.isEmpty()) return null;
    if (avoid != null && !avoid.isEmpty()) {
      List<String[]> f = new ArrayList<>();
      for (String[] c : pool) if (!avoid.contains(c[0])) f.add(c);
      if (!f.isEmpty()) pool = f;
    }
    if (maxMinutes > 0) {
      List<String[]> f = new ArrayList<>();
      for (String[] c : pool) { int m = intAt(c, 3, 0); if (m > 0 && m <= maxMinutes) f.add(c); }
      if (!f.isEmpty()) pool = f;
    }
    List<String[]> fresh = new ArrayList<>();
    for (String[] c : pool) if ("0".equals(c[2])) fresh.add(c);
    if (!fresh.isEmpty()) pool = fresh;
    if (preferFridge) {
      List<String[]> hit = new ArrayList<>();
      for (String[] c : pool) if (intAt(c, 4, -1) >= 0) hit.add(c);
      if (!hit.isEmpty()) {
        pool = hit;
        pool.sort(Comparator.comparingInt(c -> intAt(c, 4, 999)));
      }
    } else if (fast) {
      pool.sort(Comparator.comparingInt(c -> { int m = intAt(c, 3, 0); return m > 0 ? m : 999; }));
    }
    if (preferFridge || fast) {
      int top = Math.max(1, Math.min(pool.size(), Math.min(5, (pool.size() + 1) / 2)));
      if (preferFridge && intAt(pool.get(0), 4, 999) == 0) {
        int zeros = 0; while (zeros < pool.size() && intAt(pool.get(zeros), 4, 999) == 0) zeros++;
        top = Math.max(1, Math.min(pool.size(), Math.max(zeros, top)));
      }
      return pool.get(rng.nextInt(top))[0];
    }
    return pool.get(rng.nextInt(pool.size()))[0];
  }

  // candidates: {key, type, recentFlag("1"/"0"), estMinutes, missingCount("-1"未命中冰箱)}
  static List<String> autoMenu(List<String[]> candidates, int mode, int maxMinutes,
      boolean preferFridge, Collection<String> locked, Set<String> avoid, Random rng) {
    if (candidates == null || candidates.isEmpty()) return new ArrayList<>();
    if (rng == null) rng = new Random();
    String[][] slots = menuSlots(mode);
    Set<String> valid = new HashSet<>();
    for (String[] c : candidates) valid.add(c[0]);
    Set<String> used = new LinkedHashSet<>();
    if (locked != null) for (String k : locked) if (valid.contains(k)) used.add(k);
    int target = Math.min(slots.length, candidates.size());
    List<String[]> openSlots = new ArrayList<>(Arrays.asList(slots));
    for (String k : used) {
      String t = "";
      for (String[] c : candidates) if (c[0].equals(k)) { t = c[1]; break; }
      for (int i = 0; i < openSlots.size(); i++) {
        if (Arrays.asList(openSlots.get(i)).contains(t)) { openSlots.remove(i); break; }
      }
    }
    for (String[] g : openSlots) {
      if (used.size() >= target) break;
      String p = pickPref(candidates, used, new HashSet<>(Arrays.asList(g)), mode == 2, maxMinutes, preferFridge, avoid, rng);
      if (p != null) used.add(p);
    }
    while (used.size() < target) {
      String p = pickPref(candidates, used, null, mode == 2, maxMinutes, preferFridge, avoid, rng);
      if (p == null) break;
      used.add(p);
    }
    return new ArrayList<>(used);
  }
  // candidates: {key, type, recentFlag("1"/"0"), estMinutes}；mode: 0 两菜一汤，1 三菜一汤，2 快手一人食
  static List<String> autoMenu(List<String[]> candidates, int mode, Random rng) {
    if (candidates == null || candidates.isEmpty()) return new ArrayList<>();
    if (rng == null) rng = new Random();
    Set<String> used = new LinkedHashSet<>();
    String[][] slots = menuSlots(mode);
    for (String[] g : slots) {
      if (used.size() >= candidates.size()) break;
      String p = pickOne(candidates, used, new HashSet<>(Arrays.asList(g)), mode == 2, rng);
      if (p != null) used.add(p);
    }
    while (used.size() < Math.min(slots.length, candidates.size())) {
      String p = pickOne(candidates, used, null, mode == 2, rng);
      if (p == null) break;
      used.add(p);
    }
    return new ArrayList<>(used);
  }
}
