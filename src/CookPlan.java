package cn.family.cookbook;

import java.util.*;
import java.util.regex.*;

final class CookPlan {
  static class Step {
    String dish, text;
    int minutes, seconds, start;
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
      + ")\\s*个?\\s*(半?小时半?|分钟半?|秒钟?|分(?!量|成|开|之|熟))");
  private static final Pattern WAIT = Pattern.compile("腌(?!制?[好过完料菜的])制?|浸泡|泡发|泡(?=水|在|入|软|\\s*"
      + NUMBER + ")|静置|醒面|发酵|冷藏|晾凉");
  private static final Pattern NO_WAIT = Pattern.compile("(?:无需|不用|不需[要]?|不要|不必|免|不)(?:再|提前)?(?:腌制?|浸泡?|泡发?|静置|醒面|发酵|冷藏|晾凉)");
  private static boolean isWait(String line) {
    return WAIT.matcher(line).find() && !NO_WAIT.matcher(line).find();
  }

  private static final Pattern HOT = Pattern.compile("[焯煮炒炖煎炸烤蒸焖烫煸烧撇熬煲]|收汁|锅中|锅内|开火|加热");
  private static final Pattern ACTION = Pattern.compile("[洗切剁拍拌搅揉抓捞沥倒淋撒捣煮焯炒煎煸炖炸烤蒸焖烫烧腌浸泡撇熬煲]|水开|沸腾|^加|^下(?!面|次|一步)|^放盐|转小火"
      + "|备料|备菜|准备|去皮|打散|打发|加盐|加水|加入|放入|下入|入锅|下锅|热锅|热油|开火|关火|调味|收汁|出锅|装盘|盛出|盛入"
      + "|翻面|裹粉|抹匀|码放|摆盘|盖盖|盖上|取出|挤干|控水|调匀|调汁|调酱");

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
            steps.add(new Step(dish, "等待：" + title, 20, true, true).timed(seconds));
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
    if (steps.isEmpty() && photoText != null) split(steps, dish, photoText);
    if (steps.isEmpty() && text != null) split(steps, dish, text);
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
        Step start = new Step(dish, "准备并开始：" + preparation(step.text), 2, false, true);
        start.soupPot = true;
        steps.add(i++, start);
        step.waitOnly = true;
        step.text = waiting(step.text, step.seconds);
      }
    }
    return steps;
  }

  private static void split(List<Step> steps, String dish, String body) {
    // 图片可能从中间一页开始，编号不连续时仍保留各段边界。
    body = body.replaceFirst("(?m)^[ \\t]*【?(?:小贴士|提示|注意事项|小技巧|温馨提示)】?(?:[:：]|$)[\\s\\S]*", "");
    String[] parts = body.split("(?m)^[ \\t]*(?:步骤\\s*)?(?:[①-⑳]|第[一二三四五六七八九十0-9]+步|[0-9]{1,2}(?:[.．](?![0-9])|[、:：)）]))[ \\t]*", -1);
    // 无编号时，换行后的入锅、拌料、出锅等独立操作另起一步，单独的调料和“翻炒均匀”仍接上文。
    for (String group : parts[0].split("[。；;！!]+|\\n\\s*\\n|[\\r\\n]+[ \\t]*(?=起锅|热锅|锅中|锅内|下锅|开火|关火|装盘|出锅|盛出"
        + "|(?:倒入|放入|下入|加入)[^，,\\r\\n]*锅|(?:加|放|倒|撒)[^，,\\r\\n]+(?:抓匀|拌匀|盛出|出锅|装盘))"))
      splitActions(steps, dish, group, null);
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
    String[] clauses = group.split("[，,。；;！!\\r\\n]+|然后|接着|后(?=[将把放加倒切洗焯煮炒腌捞下浸取蒸煎烤撇])"
        + "|(?<=烧开|煮开|煮沸|沸腾|浮沫|水开)后?(?=转|改|小火|慢炖|炖|煲|撇)"
        + "|(?<=分钟|小时|秒钟|秒)\\s*(?:之?后)?再?\\s*(?=[捞取倒放加焯煮炒煎蒸烤切洗拌下入装出关盛焖炖腌浸泡翻转撇])");
    String pending = "";
    for (String raw : clauses) {
      String line = raw.trim().replaceFirst("^【?(?:做法|步骤|制作步骤|烹饪步骤|做法步骤|制作方法|制作过程)】?[:：]?\\s*", "");
      if (line.isEmpty() || line.startsWith("#") || line.equals(dish)) continue;
      if (line.matches(".*(?:点赞|收藏|关注|转发|强烈推荐|赶紧学|太好吃|超好吃|一学就会|这样做|这样炒|这样煮|这样炖|分享一道).*")) continue;
      if (pending.isEmpty() && line.matches("(?:泡椒|泡菜|炒菜油|烧烤料|蒸鱼豉油)\\s*(?:适量|少许|[0-9.一二三四五六七八九十半]+(?:克|勺|个|g|ml))?")) continue;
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
      if (!idle && seconds == 0) {
        // 动作后的调料、分量及换行说明属于同一步，不逐项计时。
        if (pending.isEmpty() && title == null && !ACTION.matcher(line).find() && !NO_WAIT.matcher(line).find()) continue;
        pending = pending.isEmpty() ? line : pending + "，" + line;
        continue;
      }
      if (idle) {
        String prep = preparation(line);
        if (!pending.isEmpty()) prep = pending + "，" + prep;
        steps.add(new Step(dish, "准备并开始：" + prep, 2, false, true));
        String wait = seconds > 0 ? waiting(line, seconds) : "等待完成";
        steps.add(new Step(dish, wait, 20, true, true).timed(seconds));
      } else {
        if (pending.isEmpty() && title == null && !ACTION.matcher(line).find() && !HOT.matcher(line).find()) continue;
        if (!pending.isEmpty() && !simmer(dish, line) && pending.matches("(?:加入|放入|加盐|倒入|撒入|淋入|下(?!锅|面|次|一步)).*"))
          line = pending + "，" + line;
        else addAction(steps, dish, pending, title);
        steps.add(new Step(dish, line, 0, false, false).timed(seconds));
      }
      pending = "";
    }
    addAction(steps, dish, pending, title);
  }

  private static void addAction(List<Step> steps, String dish, String text, String title) {
    if (text.isEmpty() || NO_WAIT.matcher(text).matches()) return;
    // 空标题仍是编号步骤，只有无编号散文才用动作词筛选。
    if (title == null && !ACTION.matcher(text).find() && !HOT.matcher(text).find()) return;
    Step action = new Step(dish, text, text.contains("焯") ? 2 : 3, false, true);
    String seasoning = "(?:最后|再)?(?:[加放]入?|[撒淋][入上]?)(?:少许|适量|一点)?"
        + "(?:食?盐|糖|味精|鸡精|胡椒粉|生抽|老抽|酱油|醋|香油|葱花)(?:调味|提鲜)?";
    if (text.matches(seasoning + "|关火|翻面")) action.seconds = 10;
    else if (text.matches("(?:" + seasoning + "，?)?(?:翻炒均匀|炒匀|拌匀|出锅|装盘|盛出|调味)")) action.seconds = 30;
    if (action.seconds < 60) action.minutes = 1;
    steps.add(action);
  }

  private static int durationSeconds(String line) {
    if (NO_WAIT.matcher(line).find() && !HOT.matcher(line).find()) return 0;
    Matcher time = TIME.matcher(line);
    double seconds = 0;
    while (time.find()) {
      String unit = time.group(2);
      double n = number(time.group(1)) + (unit.contains("半") ? 0.5 : 0);
      seconds += n * (unit.contains("小时") ? 3600 : unit.startsWith("分") ? 60 : 1);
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
        if (step.soupPot && step.waitOnly) simmerTime[i] += step.minutes;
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
        if (owner >= 0 && owner != i && now + candidate.minutes > ready[owner]) continue;
        if (choice < 0 || simmerTime[i] > simmerTime[choice]
            || (simmerTime[i] == simmerTime[choice] && priority[i] > priority[choice])) choice = i;
      }
      if (choice < 0) {
        if (earliest == Integer.MAX_VALUE) break;
        now = earliest;
        continue;
      }
      Step step = dishes.get(choice).get(next[choice]++);
      step.start = now;
      ready[choice] = now + step.minutes;
      if (step.soupPot) {
        // 加料、续炖直到最后一次用锅，均由同一道菜占锅。
        owner = next[choice] < potEnd[choice] ? choice : -1;
        potFree = ready[choice];
      }
      if (step.waitOnly) priority[choice] = nextWait(dishes.get(choice), next[choice]);
      else now = ready[choice];
      plan.add(step);
    }
    plan.sort(Comparator.comparingInt(step -> step.start));
    return plan;
  }

  private static int nextWait(List<Step> dish, int from) {
    for (int i = from; i < dish.size(); i++) {
      Step step = dish.get(i);
      if (step.waitOnly) return step.minutes;
    }
    return 0;
  }
}
