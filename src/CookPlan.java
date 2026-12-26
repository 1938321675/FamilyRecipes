package cn.family.cookbook;

import java.util.*;
import java.util.regex.*;

final class CookPlan {
  static class Step {
    String dish, text;
    int minutes, start;
    boolean waitOnly, estimated;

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

  private static final Pattern HOT = Pattern.compile("[焯煮炒炖煎炸烤蒸焖烫煸烧]|锅中|锅内|开火|加热");
  private static final Pattern ACTION = Pattern.compile("[洗切剁拍拌搅揉抓捞沥倒淋撒捣煮焯炒煎煸炖炸烤蒸焖烫烧腌浸泡]"
      + "|备料|备菜|准备|去皮|打散|打发|加盐|加水|加入|放入|下入|入锅|下锅|热锅|热油|开火|关火|调味|收汁|出锅|装盘|盛出|盛入");

  static List<Step> parse(String dish, String text) {
    List<Step> steps = new ArrayList<>();
    List<String[]> numbered = Import.cooking(text);
    if (numbered.isEmpty()) {
      if (text != null) split(steps, dish, text, false);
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
        if (target.estimated && minutes > 0) {
          target.minutes = minutes;
          target.estimated = false;
        }
      }
    }
    if (steps.isEmpty()) steps.add(new Step(dish, "请参照原菜谱补充做法", 10, false, true));
    return steps;
  }

  private static void split(List<Step> steps, String dish, String body, boolean numbered) {
    // 连写的“腌制20分钟后焯水30秒”也要分开，保留“1小时30分钟”等连续时长。
    String[] clauses = body.split("[，,。；;！!\\r\\n]+|然后|接着|[后再](?=[将把放加倒切洗焯煮炒腌捞下浸取蒸煎烤])"
        + "|(?<=分钟|小时|秒钟|秒)\\s*(?:之?后)?\\s*(?=[捞取倒放加焯煮炒煎蒸烤切洗拌下入装出关盛焖炖腌浸泡翻转])");
    for (String raw : clauses) {
      String line = raw.trim().replaceFirst("^(?:做法|步骤|制作步骤)[:：]\\s*", "");
      if (line.isEmpty() || line.startsWith("#") || NO_WAIT.matcher(line).matches()) continue;
      if (line.matches("^(小贴士|提示|注意事项|小技巧)([:：].*)?")) break;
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
    for (int i = 0; i < n; i++) priority[i] = nextWait(dishes.get(i), 0);
    int now = 0;
    while (true) {
      int choice = -1, earliest = Integer.MAX_VALUE;
      for (int i = 0; i < n; i++) {
        List<Step> dish = dishes.get(i);
        // 离锅等待紧跟前一步启动，不占用人和锅。
        while (next[i] < dish.size() && dish.get(next[i]).waitOnly) {
          Step wait = dish.get(next[i]++);
          wait.start = ready[i];
          ready[i] += wait.minutes;
          plan.add(wait);
          priority[i] = nextWait(dish, next[i]);
        }
        if (next[i] == dish.size()) continue;
        if (ready[i] > now) earliest = Math.min(earliest, ready[i]);
        else if (choice < 0 || priority[i] > priority[choice]) choice = i;
      }
      if (choice < 0) {
        if (earliest == Integer.MAX_VALUE) break;
        now = earliest;
        continue;
      }
      Step step = dishes.get(choice).get(next[choice]++);
      step.start = now;
      now += step.minutes;
      ready[choice] = now;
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
