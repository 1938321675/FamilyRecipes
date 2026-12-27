package cn.family.cookbook;

import java.util.*;
import java.util.regex.*;

final class CookPlan {
  static class Step {
    String dish, text;
    int minutes, start;
    boolean waitOnly, estimated, soupPot;

    Step(String dish, String text, int minutes, boolean waitOnly, boolean estimated) {
      this.dish = dish;
      this.text = text;
      this.minutes = minutes;
      this.waitOnly = waitOnly;
      this.estimated = estimated;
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
  private static final Pattern ACTION = Pattern.compile("[洗切剁拍拌搅揉抓捞沥倒淋撒捣煮焯炒煎煸炖炸烤蒸焖烫烧腌浸泡撇熬煲]|水开|沸腾|^加|转小火"
      + "|备料|备菜|准备|去皮|打散|打发|加盐|加水|加入|放入|下入|入锅|下锅|热锅|热油|开火|关火|调味|收汁|出锅|装盘|盛出|盛入");

  private static final Pattern SIMMER = Pattern.compile("[炖煲]|慢煮|小火(?:熬|煮)|熬汤|煮汤");
  private static final Pattern HANDS = Pattern.compile("[焯炒煎炸搅翻撇]|收汁|大火|烧开|煮开|煮沸|沸腾|看火|看守|不停|不断");
  private static final Pattern START_POT = Pattern.compile("[锅焯煮炖煲烧熬烫撇]|开火|加热|[加倒注].*水|放入|倒入|下入|加入|水开|沸腾");

  private static boolean simmer(String dish, String line) {
    return !HANDS.matcher(line).find() && (SIMMER.matcher(line).find()
        || (dish.contains("汤") && line.matches(".*[煮熬].*")));
  }

  static List<Step> parse(String dish, String text) {
    return parse(dish, text, "");
  }

  static List<Step> parse(String dish, String text, String photoText) {
    List<Step> steps = new ArrayList<>();
    List<String[]> numbered = Import.cooking(text);
    if (numbered.isEmpty()) {
      // 作者简介可能提到“慢炖”等零散动作，不能仅凭出现动作词就丢掉图片中的完整做法。
      if (!photoText.isEmpty()) split(steps, dish, photoText, false);
      if (steps.isEmpty() && text != null) split(steps, dish, text, false);
    } else {
      for (String[] part : numbered) {
        String title = part[0], body = part[1];
        int first = steps.size();
        split(steps, dish, body, true);
        if (title.isEmpty() || first == steps.size()) continue;
        int minutes = duration(title);
        Step target = steps.get(steps.size() - 1);
        if (isWait(title) && !HOT.matcher(title).find()) {
          if (NO_WAIT.matcher(body).find()) continue;
          int i = first;
          while (i < steps.size() && !steps.get(i).waitOnly) i++;
          if (i == steps.size()) {
            // 标题说明等待，正文已包含抓匀、加水等准备动作。
            steps.add(new Step(dish, "等待：" + title, minutes > 0 ? minutes : 20, true, minutes == 0));
            continue;
          }
          target = steps.get(i);
        } else if (TIME.matcher(body).find()) continue;
        if (minutes > 0 && simmer(dish, title) && !body.matches("(?s).*(?:搅|翻|收汁|不停|不断).*")
            && !simmer(dish, target.text)) {
          steps.add(new Step(dish, title, minutes, false, false));
          continue;
        }
        if (target.estimated && minutes > 0) {
          target.minutes = minutes;
          target.estimated = false;
        }
      }
    }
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
        if (i + 1 < steps.size() && steps.get(i + 1).text.matches(
            ".*(?:期间|中途|不时|不断|不停|需|每隔|随时|全程).*[搅翻].*")) continue;
        // 单独写“炖50分钟”也必须先有人上锅、调火，不能在另一道菜动手时自行启动。
        String prep = TIME.matcher(step.text).replaceAll("").trim();
        Step start = new Step(dish, "准备并开始：" + prep, 2, false, true);
        start.soupPot = true;
        steps.add(i++, start);
        step.waitOnly = true;
        step.text = "等待：" + step.text;
      }
    }
    return steps;
  }

  private static void split(List<Step> steps, String dish, String body, boolean numbered) {
    // 连写的“腌制20分钟后焯水30秒”也要分开，保留“1小时30分钟”等连续时长。
    if (!numbered) body = body.replaceAll("(?m)^[ \\t]*【?(?:食材准备|准备食材|所需食材|食材|用料|材料|主料|配料|辅料|调料|调味料|腌料)】?[ \\t]*[:：][^。；;\\r\\n]*?(?=做法|步骤|[。；;]|$)", "");
    String[] clauses = body.split("[，,。；;！!\\r\\n]+|然后|接着|[后再](?=[将把放加倒切洗焯煮炒腌捞下浸取蒸煎烤撇])"
        + "|(?<=烧开|煮开|煮沸|沸腾|浮沫|水开)后?(?=转|改|小火|慢炖|炖|煲|撇)"
        + "|(?<=分钟|小时|秒钟|秒)\\s*(?:之?后)?\\s*(?=[捞取倒放加焯煮炒煎蒸烤切洗拌下入装出关盛焖炖腌浸泡翻转撇])");
    for (String raw : clauses) {
      String line = raw.trim().replaceFirst("^(?:做法|步骤|制作步骤)[:：]\\s*", "");
      if (line.isEmpty() || line.startsWith("#") || NO_WAIT.matcher(line).matches()) continue;
      if (line.matches("^(小贴士|提示|注意事项|小技巧)([:：].*)?")) break;
      if (line.equals(dish) || line.matches(".*(?:点赞|收藏|关注|转发|强烈推荐|赶紧学|太好吃|超好吃|一学就会|这样做|这样炒|这样煮|这样炖|分享一道).*")) continue;
      if (line.matches("【?(?:腌料|食材|准备食材|食材准备)】?|(?:泡椒|泡菜|炒菜油|烧烤料|蒸鱼豉油)\\s*(?:适量|少许|[0-9.一二三四五六七八九十半]+(?:克|勺|个|g|ml))?")) continue;
      boolean idle = isWait(line) && !HOT.matcher(line).find();
      int minutes = duration(line);
      boolean estimated = minutes == 0;
      if (!numbered && !idle && !ACTION.matcher(line).find() && estimated) continue;
      if (idle) {
        String prep = TIME.matcher(line).replaceAll("").trim();
        steps.add(new Step(dish, "准备并开始：" + prep, 2, false, true));
      }
      if (estimated) minutes = idle ? 20 : line.contains("焯") ? 2 : 3;
      steps.add(new Step(dish, idle ? "等待：" + line : line, minutes, idle, estimated));
    }
  }

  private static int duration(String line) {
    Matcher time = TIME.matcher(line);
    double seconds = 0;
    while (time.find()) {
      String unit = time.group(2);
      double n = number(time.group(1)) + (unit.contains("半") ? 0.5 : 0);
      seconds += n * (unit.contains("小时") ? 3600 : unit.startsWith("分") ? 60 : 1);
    }
    return (int) Math.ceil(seconds / 60);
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
