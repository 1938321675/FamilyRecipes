package cn.family.cookbook;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.function.*;
import java.util.regex.*;
import org.json.*;

final class Import {
  String title = "", text = "", source = "", id = "";
  final List<String> photos = new ArrayList<>();
  boolean video;
  private String videoUrl = "";
  private final List<String> videoUrls = new ArrayList<>();

  static String link(String s) {
    Matcher m = Pattern.compile("https?://[a-zA-Z0-9./_?&=%+~:#@!-]+").matcher(s);
    return m.find() ? m.group().replaceAll("[.!]+$", "") : "";
  }

  static boolean domain(String host, String... suffixes) {
    for (String s : suffixes) if (host.equals(s) || host.endsWith("." + s)) return true;
    return false;
  }

  private static boolean shareHost(String host) {
    return domain(host, "xiaohongshu.com", "xhslink.com", "douyin.com", "iesdouyin.com");
  }

  static String clipboardLink(String text) {
    String link = link(text);
    if (link.isEmpty()) return "";
    try {
      URI uri = new URI(link);
      String host = uri.getHost();
      if (host == null || !host.equalsIgnoreCase(uri.getRawAuthority())
          || !shareHost(host.toLowerCase(Locale.ROOT)) || uri.getRawPath().length() <= 1) return "";
      return link;
    } catch (URISyntaxException ignored) {
      return "";
    }
  }

  static byte[] read(InputStream stream, int limit) throws IOException {
    try (InputStream in = stream;
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] buf = new byte[16384];
      int n;
      while ((n = in.read(buf)) != -1) {
        if (Thread.currentThread().isInterrupted()) throw new IOException("请求已取消");
        if (out.size() + n > limit) throw new IOException("页面或文件大小超出限制");
        out.write(buf, 0, n);
      }
      return out.toByteArray();
    }
  }

  static HttpURLConnection connect(URL u, boolean allowed) throws IOException {
    if (!allowed) throw new IOException("不支持或不在白名单内的域名：" + u.getHost());
    if (!"https".equals(u.getProtocol())) throw new IOException("仅支持 HTTPS 安全链接");
    if (u.getUserInfo() != null || u.getPort() != -1 || !u.getHost().matches("[a-zA-Z0-9.-]+"))
      throw new IOException("链接地址格式不受支持");
    HttpURLConnection c = (HttpURLConnection) u.openConnection();
    c.setConnectTimeout(9000);
    c.setReadTimeout(14000);
    c.setInstanceFollowRedirects(false);
    c.setRequestProperty("User-Agent", "FamilyRecipes/1.0 (Android)");
    return c;
  }

  private static final Pattern PAGE_ID =
      Pattern.compile("/(?:item|explore|note|slides|video)/([a-fA-F0-9]{12,32})(?:/|$)");
  private static final Pattern BLOCKED_PAGE = Pattern.compile(
      "安全限制|访问异常|访问过于频繁|请先登录|登录后查看|扫码登录|滑块验证|人机验证|访问受限|暂时无法浏览|笔记不见了|verifyCenter|captcha",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern BLOCKED_TITLE = Pattern.compile(
      "登录|安全限制|访问异常|验证码|访问受限|页面不存在|无法访问");

  static String parseId(String host, String path) {
    if (host == null || path == null) return "";
    Matcher key = PAGE_ID.matcher(path);
    if (!key.find()) return "";
    String h = host.toLowerCase(Locale.ROOT);
    return (h.endsWith("douyin.com") ? "dy:" : "xhs:") + key.group(1);
  }

  static IOException httpError(int code) {
    if (code == 403 || code == 429)
      return new IOException("平台访问受限或触发限流（HTTP " + code + "），请稍后再试");
    if (code == 404) return new IOException("分享页面不存在或已被删除（HTTP 404）");
    return new IOException("页面请求失败（HTTP " + code + "）");
  }

  byte[] get(String address, boolean photo) throws Exception {
    URL u = new URL(address.replaceFirst("^http:", "https:"));
    for (int i = 0; i < 7; i++) {
      String h = u.getHost().toLowerCase(Locale.ROOT);
      boolean ok =
          photo
              ? domain(
                  h,
                  "xhscdn.com",
                  "douyinpic.com",
                  "byteimg.com",
                  "douyinstatic.com",
                  "douyincdn.com",
                  "byteimg.com.cn")
              : shareHost(h);
      HttpURLConnection c = connect(u, ok);
      try {
        int code = c.getResponseCode();
        if (code >= 300 && code < 400) {
          String loc = c.getHeaderField("Location");
          if (loc == null || loc.trim().isEmpty()) throw new IOException("页面跳转缺少重定向地址");
          u = new URL(u, loc.trim());
          continue;
        }
        if (code != 200) throw httpError(code);
        if (!photo) {
          String parsed = parseId(h, u.getPath());
          if (!parsed.isEmpty()) id = parsed;
        }
        return read(c.getInputStream(), photo ? 12582912 : 6291456);
      } finally {
        c.disconnect();
      }
    }
    throw new IOException("页面重定向次数过多");
  }

  static String value(String html, String key) throws Exception {
    Matcher m = Pattern.compile("\"" + key + "\"\\s*:\\s*\"").matcher(html);
    if (!m.find()) return "";
    return new JSONTokener(html.substring(m.end() - 1)).nextValue().toString();
  }

  private static boolean hasMatchingId(JSONObject obj, String targetId) {
    for (String k : new String[] {"aweme_id", "awemeId", "noteId", "noteID"})
      if (targetId.equalsIgnoreCase(obj.optString(k))) return true;
    return false;
  }

  private static JSONObject findJsonById(String html, String keyRegex, String targetId) {
    Matcher m = Pattern.compile("\"(?:" + keyRegex + ")\"\\s*:\\s*\"?" + Pattern.quote(targetId) + "(?=[\",}\\s])",
        Pattern.CASE_INSENSITIVE).matcher(html);
    JSONObject fallback = null;
    while (m.find()) {
      int pos = m.start(), depth = 0, tried = 0;
      for (int i = pos - 1; i >= 0 && pos - i <= 16384 && tried < 6; i--) {
        char ch = html.charAt(i);
        if (ch == '}') depth++;
        else if (ch == '{') {
          if (depth > 0) { depth--; continue; }
          tried++;
          try {
            Object v = new JSONTokener(html.substring(i)).nextValue();
            if (v instanceof JSONObject && hasMatchingId((JSONObject) v, targetId)) {
              JSONObject obj = (JSONObject) v;
              if (obj.has("images") || obj.has("imageList") || obj.has("video") || obj.has("desc")) return obj;
              if (fallback == null) fallback = obj;
              break;
            }
          } catch (Exception ignored) {}
        }
      }
    }
    return fallback;
  }

  private static JSONObject findXhsNote(String html, String noteId) {
    Matcher m = Pattern.compile("\"(?:noteData|note)\"\\s*:\\s*\\{").matcher(html);
    while (m.find()) {
      try {
        Object v = new JSONTokener(html.substring(m.end() - 1)).nextValue();
        if (!(v instanceof JSONObject)) continue;
        JSONObject note = (JSONObject) v;
        if (!hasMatchingId(note, noteId) && note.optJSONObject("note") != null) note = note.optJSONObject("note");
        if (note != null && hasMatchingId(note, noteId)) return note;
      } catch (Exception ignored) {}
    }
    return findJsonById(html, "noteId|noteID", noteId);
  }

  private static IOException blockedOrError(String pageTitle, String title, String html, String fallback) {
    String head = (pageTitle == null ? "" : pageTitle) + "\n" + (title == null ? "" : title);
    if (head.contains("登录") || (BLOCKED_PAGE.matcher(html).find() && html.contains("登录")))
      return new IOException("页面需要登录后查看，暂时无法直接导入");
    if (BLOCKED_TITLE.matcher(head).find() || BLOCKED_PAGE.matcher(html).find())
      return new IOException("触发平台安全限制或访问异常，请稍后重试");
    return new IOException(fallback);
  }

  private void addPhotos(JSONArray arr, boolean dy) {
    for (int i = 0; arr != null && i < arr.length() && photos.size() < 40; i++) {
      JSONObject item = arr.optJSONObject(i);
      if (item == null) continue;
      JSONArray choices = dy ? item.optJSONArray("url_list") : null;
      if (dy && choices == null) choices = item.optJSONArray("urlList");
      String u = dy ? (choices == null ? "" : choices.optString(0))
          : item.optString("urlDefault", item.optString("url"));
      if (!u.trim().isEmpty()) photos.add(u.trim());
    }
  }

  void load(String url) throws Exception {
    source = url;
    parsePage(new String(get(url, false), "UTF-8"));
  }

  void parsePage(String s) throws Exception {
    String pageTitle = "";
    Matcher t = Pattern.compile("<title[^>]*>([^<]+)</title>").matcher(s);
    if (t.find()) pageTitle = t.group(1).replaceFirst("\\s*-\\s*(小红书|rednote)$", "").trim();
    if (id.startsWith("dy:")) {
      JSONObject aweme = findJsonById(s, "aweme_id|awemeId", id.substring(3));
      if (aweme == null) throw blockedOrError(pageTitle, "", s, "未在页面中找到该抖音作品内容");
      text = aweme.optString("desc", "");
      title = text.split("[#\\n]", 2)[0].trim();
      addPhotos(aweme.optJSONArray("images"), true);
      if (photos.isEmpty()) {
        if (aweme.optJSONObject("video") != null || source.contains("/video/"))
          throw new IOException("暂不支持直接导入抖音视频链接，请先保存视频到本地再导入");
        throw blockedOrError(pageTitle, title, s, "未在页面中找到可导入的抖音图文内容");
      }
    } else if (id.startsWith("xhs:")) {
      title = pageTitle;
      JSONObject note = findXhsNote(s, id.substring(4));
      if (note != null) {
        if (loadVideo(note)) return;
        if (title.isEmpty() || title.equals("小红书") || title.equalsIgnoreCase("rednote"))
          title = note.optString("title", "").trim();
        text = note.optString("desc", "").replace("[话题]", "");
        addPhotos(note.optJSONArray("imageList"), false);
      } else {
        if (title.isEmpty() || title.equals("小红书") || title.equalsIgnoreCase("rednote"))
          title = value(s, "title");
        text = value(s, "desc").replace("[话题]", "");
        Matcher list = Pattern.compile("\"imageList\"\\s*:\\s*\\[").matcher(s);
        if (list.find()) addPhotos((JSONArray) new JSONTokener(s.substring(list.end() - 1)).nextValue(), false);
      }
      if (photos.isEmpty() || BLOCKED_TITLE.matcher(title).find())
        throw blockedOrError(pageTitle, title, s, "未在页面中找到可导入的图文内容");
    } else {
      throw blockedOrError(pageTitle, "", s, "无法识别该分享链接的作品编号");
    }
    if (title.isEmpty()) title = "图文菜谱";
  }

  private void collectVideoUrls(JSONObject stream, String codec) {
    JSONArray tracks = stream == null ? null : stream.optJSONArray(codec);
    for (int i = 0; tracks != null && i < tracks.length(); i++) {
      JSONObject track = tracks.optJSONObject(i);
      if (track == null || !"mp4".equalsIgnoreCase(track.optString("format", "mp4"))) continue;
      addVideoUrl(track.optString("masterUrl"));
      JSONArray backups = track.optJSONArray("backupUrls");
      for (int j = 0; backups != null && j < backups.length(); j++) addVideoUrl(backups.optString(j));
    }
  }

  private void addVideoUrl(String raw) {
    String u = raw == null ? "" : raw.trim().replaceFirst("^http:", "https:");
    if (!u.isEmpty() && !videoUrls.contains(u)) videoUrls.add(u);
  }

  private boolean loadVideo(JSONObject note) {
    if (!"video".equals(note.optString("type"))) return false;
    video = true; videoUrls.clear(); videoUrl = "";
    text = note.optString("desc", text).replace("[话题]", "");
    String name = note.optString("title", title).trim();
    if (name.isEmpty()) name = text.split("[丨|｜，。！!#\\n]", 2)[0].trim();
    title = name.isEmpty() ? "视频菜谱" : name;
    JSONObject stream = note.optJSONObject("video");
    if (stream != null) stream = stream.optJSONObject("media");
    if (stream != null) stream = stream.optJSONObject("stream");
    collectVideoUrls(stream, "h264");
    collectVideoUrls(stream, "h265");
    if (!videoUrls.isEmpty()) videoUrl = videoUrls.get(0);
    return true;
  }

  List<String> videoCandidates() { return Collections.unmodifiableList(videoUrls); }

  private static void checkCancelled(BooleanSupplier cancelled) {
    if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new CancellationException();
  }

  void downloadVideo(File dest, BooleanSupplier cancelled, Consumer<String> progress) throws Exception {
    checkCancelled(cancelled);
    List<String> candidates = new ArrayList<>(videoUrls);
    if (candidates.isEmpty() && !videoUrl.isEmpty()) candidates.add(videoUrl);
    if (candidates.isEmpty()) throw new IOException("这篇笔记没有可用的公开视频地址");
    IOException lastErr = null;
    for (String candidate : candidates) {
      checkCancelled(cancelled);
      try {
        downloadVideoStream(candidate, dest, cancelled, progress);
        return;
      } catch (IOException e) {
        if (dest != null && dest.exists()) dest.delete();
        checkCancelled(cancelled);
        lastErr = e;
      } catch (RuntimeException e) {
        if (dest != null && dest.exists()) dest.delete();
        throw e;
      }
    }
    throw lastErr != null ? lastErr : new IOException("视频下载失败");
  }

  private void downloadVideoStream(
      String address, File dest, BooleanSupplier cancelled, Consumer<String> progress) throws Exception {
    URL u = new URL(address);
    final int limit = 100 * 1024 * 1024;
    boolean ok = false;
    try {
      for (int i = 0; i < 7; i++) {
        checkCancelled(cancelled);
        HttpURLConnection c = connect(u, domain(u.getHost().toLowerCase(Locale.ROOT), "xhscdn.com"));
        try {
          c.setRequestProperty("Accept-Encoding", "identity");
          int code = c.getResponseCode();
          checkCancelled(cancelled);
          if (code >= 300 && code < 400) {
            String location = c.getHeaderField("Location");
            if (location == null || location.trim().isEmpty()) throw new IOException("视频跳转地址缺失");
            u = new URL(u, location.trim());
            continue;
          }
          if (code == 403 || code == 429) throw new IOException("视频地址访问受限或已过期（HTTP " + code + "）");
          if (code != 200) throw new IOException("视频下载失败（HTTP " + code + "）");
          long length = c.getContentLengthLong();
          if (length > limit) throw new IOException("视频超过 100 MiB");
          try (DataInputStream in = new DataInputStream(c.getInputStream());
              OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[65536];
            in.readFully(buf, 0, 12);
            if (!"ftyp".equals(new String(buf, 4, 4, "US-ASCII"))) throw new IOException("不是 MP4 视频");
            int total = 0, last = -1;
            for (int n = 12; n != -1; n = in.read(buf)) {
              checkCancelled(cancelled);
              if ((total += n) > limit) throw new IOException("视频超过 100 MiB");
              out.write(buf, 0, n);
              int done = length > 0 ? (int) (100L * total / length) : total / 1048576;
              if (done != last) progress.accept("正在下载视频 " + done + (length > 0 ? "%" : " MiB"));
              last = done;
            }
            checkCancelled(cancelled);
            if (length >= 0 && total != length) throw new IOException("视频下载不完整");
            ok = true;
            return;
          }
        } catch (IOException e) {
          checkCancelled(cancelled);
          throw e;
        } finally {
          c.disconnect();
        }
      }
      throw new IOException("视频跳转次数过多");
    } finally {
      if (!ok && dest != null && dest.exists()) dest.delete();
    }
  }

  static String stripDecor(String raw) {
    if (raw == null) return "";
    String t = raw.replace('\u00a0', ' ').replace('\u3000', ' ').replace("\u200b", "")
        .replace("\uFE0F", "").replace("\uFE0E", "").trim();
    return t.replaceFirst("^[^\\p{IsHan}0-9A-Za-z①-⑳\\[#【（(*•·\\-]+\\s*", "").trim();
  }

  private static final String HEADING = "^(?:[一二三四五六七八九十0-9]+[、.．｜|]\\s*)?【?";
  static final Pattern FOOD = Pattern.compile(HEADING
      + "(" + Shopping.FOOD_NAMES + "|红烧汁|料汁|酱汁|蘸料)(?:" + Shopping.FOOD_COUNT + ")?"
      + "(?:[（(][^）)]*[）)])?】?\\s*(?:[｜|]([^：:]*))?(?:[：:]\\s*(.*))?$");
  private static final String METHOD_CORE =
      "(?:(?:腌制|炒制|炖煮|蒸制|煎制|炸制|焖煮|煮制|烤制|调汁|备料|备菜|处理|收汁|制作|烹饪|做法|详细|具体|简单|简易|操作)?(?:步骤|做法)|步骤简单|制作方法|制作过程)";
  static final Pattern METHOD = Pattern.compile(HEADING + METHOD_CORE
      + "(?:如下|说明|简单|教程|超简单|详解|来了)?】?\\s*[：:]?$");
  static final Pattern END = Pattern.compile(HEADING
      + "(?:小贴士|小提示|贴士|小技巧|制作小技巧|烹饪技巧|技巧|注意事项|注意点|温馨提示|提示|好吃秘诀|秘诀|小窍门|窍门|总结|经验总结|特点|亮点|营养亮点|适合人群|出锅标准|宝宝吃法|减脂友好|家庭聚餐|优势|功效|营养价值|口感特点|小\\s*Tips|Tips|结语|互动)】?(?:[：:].*)?$"
      + "|^#.*|^【?(?:低卡低脂|营养功效|减脂必备|温馨互动)】?(?:[：:].*)?$", Pattern.CASE_INSENSITIVE);
  private static final Pattern TAIL_CHAT = Pattern.compile(
      ".*(?:真的不是夸张|一会儿就被夹光|越吃越上头|一定要试试|厨房小白也能|喜欢.*还是|最怕.*还是|评论区|聊聊呀|快来试试|快艾特|收藏起来|记得收藏|推荐给|你更爱|今晚配饭|想喝点热乎|不知道喝什么|夏天的快乐|甜咸不腻|尝?试新菜的过程|气血是人体的根本|气xue是人体的根本|对女孩子补气|不仅不腥不老|口感嫩到脱骨|虾肉Q弹多汁|配米饭我都能多干|杏鲍菇口感厚实|炒出来不老不柴|简单，上手快|食材都是家里常备款|适合周末|更适合).*");
  static final Pattern EMOJI_LINE = Pattern.compile("^\\[[^\\]]{1,8}R\\].*");
  private static final Pattern STEP_HEAD = Pattern.compile(
      "^(?:挖|刮(?!油|脂)|削|撕|剥|掰|剪|洗|冲|剖|切|剁|拍|泡|焯|腌|改刀|去[腥苦皮籽瓤蒂]|杀水|控水|挤干|沥干"
          + "|备料|备菜|准备|打散|打发|调汁|调酱|调味|热锅|热油|起锅|留底油|爆香|翻炒|快炒|滑炒|炒制|焖煮|炖煮"
          + "|收汁|勾芡|回锅|复炸|出锅|装盘|盛出|装碗|熄火|关火|摆盘|码放|处理|切配|盐腌|浸泡|泡发|静置|醒面|发酵|焯水)"
          + "|(?:腌制?|浸泡|泡发|静置|醒面|发酵|焯水|杀水|去腥|去苦|控水|挤干|沥干|处理|切配|调味|收汁|出锅|装盘|盛出|打散)$");
  private static final Pattern DISH_PREFIX = Pattern.compile(
      "^(?:清蒸|红烧|糖醋|酸辣|麻辣|蒜蓉|葱爆|爆炒|干锅|凉拌|白灼|油焖|家常|香辣|孜然|椒盐|可乐|鱼香|宫保|麻婆).+");

  private static boolean isStepHeading(String head) {
    return STEP_HEAD.matcher(head).find() && !DISH_PREFIX.matcher(head).matches();
  }
  private static final Pattern AMOUNT = Pattern.compile(
      "^(.+?)\\s*[：:]?\\s*((?:适量|少许|少量|若干|[0-9一二三四五六七八九十两半./~–—-]+\\s*"
          + "(?:kg|ml|g|l|千克|公斤|毫升|[克斤两个只颗根段片块瓣朵把碗杯袋包瓶罐盒滴张条棵枚粒升]|[大小汤茶]?勺))"
          + "(?:\\s*[（(][^）)]*[）)])?)(?:\\s*[0-9.]+\\s*(?:kg|g|ml|克|毫升))?$", Pattern.CASE_INSENSITIVE);
  private static final Pattern LEAD_QTY = Pattern.compile("^(适量|少许|少量|若干|[0-9一二三四五六七八九十两半./~–—-]+\\s*(?:[大小汤茶]?勺|克|g|ml|个|根|罐|盒|斤))\\s*([\\p{IsHan}]{1,8})$", Pattern.CASE_INSENSITIVE);

  private static String cleanFoodName(String name) {
    String s = stripDecor(name).replaceFirst("^[-*•·]\\s*", "").replaceFirst("^.*后的?", "")
        .replaceAll("[（(][^）)]*[）)]", "").replace("松茸松调味", "松茸调味料").trim();
    return s.equals("食盐") ? "盐" : s;
  }

  static List<String[]> ingredients(String text) {
    List<String[]> out = new ArrayList<>();
    String group = null;
    if (text == null) return out;
    for (String raw : text.split("[\\r\\n]+")) {
      String line = stripDecor(raw);
      if (line.isEmpty()) continue;
      if (METHOD.matcher(line).matches()) break;
      if (END.matcher(line).matches()) {
        if (group != null && !out.isEmpty()) break;
        continue;
      }
      if (EMOJI_LINE.matcher(line).matches()) continue;
      Matcher food = FOOD.matcher(line);
      if (food.matches()) {
        group = food.group(1);
        if (group.contains("食材") || group.equals("用料") || group.equals("材料")) group = "";
        line = food.group(3);
        if (line == null || line.trim().isEmpty()) continue;
      }
      if (group == null) continue;
      if (STEP.matcher(line).matches() || line.matches("^[0-9]{1,2}[｜|].*")
          || (line.matches(".*[。！？].*") && !line.contains("、") && !line.contains("，") && line.length() > 16)) break;
      line = line.replaceFirst("^[*•·-]\\s*", "").replaceFirst("[。]+$", "");
      for (String item : line.split("[，,、；;]")) {
        item = stripDecor(item).replaceFirst("^[-*•·]\\s*", "").replaceFirst("[。]+$", "").trim();
        if (item.isEmpty() || item.length() > 32 || item.matches(".*[。！？].*")) continue;
        Matcher amount = AMOUNT.matcher(item);
        if (amount.matches()) {
          String name = cleanFoodName(amount.group(1));
          if (!name.isEmpty()) out.add(new String[] {group, name, amount.group(2).trim()});
        } else {
          String plainItem = item.replaceAll("[（(][^）)]*[）)]", "").trim();
          Matcher lead = LEAD_QTY.matcher(plainItem);
          if (lead.matches()) out.add(new String[] {group, cleanFoodName(lead.group(2)), lead.group(1).trim()});
          else if (item.length() <= 12) out.add(new String[] {group, cleanFoodName(item), ""});
        }
      }
    }
    return out;
  }

  private static final Pattern STEP = Pattern.compile(
      "^(?:步骤\\s*)?(?:第([一二三四五六七八九十0-9]+)步|([①-⑳])|"
          + "([0-9]{1,2})(?:[.．](?![0-9])|[、:：)）]|\\uFE0F?\\u20E3|(?=\\s*[|｜])))"
          + "\\s*([|｜:：]?)\\s*(.*)$");

  private static int stepNumber(Matcher m) {
    if (m.group(2) != null) return m.group(2).charAt(0) - '①' + 1;
    if (m.group(3) != null) return Integer.parseInt(m.group(3));
    String n = m.group(1);
    if (n.matches("[0-9]{1,2}")) return Integer.parseInt(n);
    String digits = "一二三四五六七八九十";
    if (n.length() == 1) return digits.indexOf(n) + 1;
    if (n.matches("十[一二三四五六七八九]")) return 11 + digits.indexOf(n.charAt(1));
    return n.equals("二十") ? 20 : -1;
  }

  static List<String[]> cooking(String text) {
    List<String[]> out = new ArrayList<>();
    if (text == null) return out;
    String[] lines = text.split("[\\r\\n]+");
    int start = 0;
    for (int i = 0; i < lines.length; i++) {
      if (METHOD.matcher(stripDecor(lines[i])).matches()) {
        start = i + 1;
        break;
      }
    }
    // 没有做法章节时，普通编号也可能是菜名目录。
    if (start == 0 && multiple(text)) return out;
    String title = "";
    StringBuilder body = new StringBuilder();
    int last = 0;
    boolean hasStep = false, inStep = false, inMidFood = false, relaxed = false;
    boolean explicit = start > 0, skipHead = false;
    for (int i = start; i < lines.length; i++) {
      String line = stripDecor(lines[i]);
      if (line.isEmpty()) continue;
      if (METHOD.matcher(line).matches()) {
        if (inStep) { addStep(out, title, body); title = ""; body.setLength(0); inStep = false; }
        explicit = true; skipHead = inMidFood = false;
        continue;
      }
      if (END.matcher(line).matches()) {
        if (hasStep) break;
        skipHead = true;
        continue;
      }
      if (EMOJI_LINE.matcher(line).matches()) {
        if (hasStep && !OPERATION.matcher(line).find()) break;
        continue;
      }
      if (FOOD.matcher(line).matches()) {
        if (hasStep) { inMidFood = true; continue; }
        skipHead = false;
        continue;
      }
      Matcher m = STEP.matcher(line);
      if (m.matches()) {
        int num = stepNumber(m);
        boolean ok = !hasStep ? (num == 1 || (explicit && num == 2)) : ((num > last && num <= last + 3) || num == 1);
        if (!ok) {
          if (!hasStep) continue;
          if (!explicit) return Collections.emptyList();
          if (inStep && !inMidFood) { if (body.length() > 0) body.append('\n'); body.append(line); }
          continue;
        }
        skipHead = inMidFood = false;
        if (inStep) addStep(out, title, body);
        if ((!hasStep && num != 1) || (hasStep && num != last + 1)) relaxed = true;
        last = num; hasStep = inStep = true;
        boolean heading = "|".equals(m.group(4)) || "｜".equals(m.group(4));
        explicit |= heading || m.group(1) != null || line.startsWith("步骤");
        title = heading ? m.group(5) : "";
        body.setLength(0);
        if (!heading) body.append(m.group(5));
      } else if (inMidFood) {
        if (OPERATION.matcher(line).find()) {
          inMidFood = false;
          if (inStep) { if (body.length() > 0) body.append('\n'); body.append(line); }
        }
      } else if (inStep) {
        if (TAIL_CHAT.matcher(line).matches() && !OPERATION.matcher(line).find()) break;
        if (body.length() > 0) body.append('\n');
        body.append(line);
      } else if (skipHead) {
        continue;
      }
    }
    if (inStep) addStep(out, title, body);
    if (out.isEmpty()) return Collections.emptyList();
    if (!explicit) {
      if (out.size() < 2) return Collections.emptyList();
      int actionCount = 0;
      Pattern headLine = Pattern.compile("(?s)^([^\\s，。；：:]{2,16})([：: ])(.+)$");
      for (String[] step : out) {
        Matcher hm = headLine.matcher(step[1]);
        if (hm.matches()) {
          String h = hm.group(1), sep = hm.group(2);
          boolean isDir = (sep.equals("：") || sep.equals(":")) ? !isStepHeading(h)
              : (h.length() <= 6 && DISH.matcher(h).matches() && !isStepHeading(h)
                  && !h.matches(".*[油热下锅入焯倒加翻煮烧切抓拌至着把将给让].*"));
          if (isDir) return Collections.emptyList();
        }
        if (step[1].matches("(?s).*(洗|切|剖|刮|挖|撕|剥|掰|削|剪|冲|放|加|倒|搅|焯|腌|炒|煮|炖|焖|蒸|烤|煎|炸|关火|盛出|打散|热锅|留底油|装盘|出锅|翻炒|备用|分钟|烧开|煮熟|备料).*"))
          actionCount++;
      }
      if (actionCount == 0 || (relaxed && actionCount * 2 < out.size())) return Collections.emptyList();
    }
    return out;
  }

  private static void addStep(List<String[]> out, String title, StringBuilder body) {
    if (body.length() > 0) out.add(new String[] {title, body.toString()});
    else if (!title.isEmpty()) out.add(new String[] {"", title});
  }

  // 只整理详情展示，不改导入原文，也不把做菜助手的估时、等待动作写成步骤。
  static final class Detail {
    List<String[]> foods = new ArrayList<>(), steps = new ArrayList<>();
    String tips = "", portion = "";
    boolean fromImage, manualFoods, manualSteps, structuredSteps;

    boolean empty() { return !manualFoods && !manualSteps && foods.isEmpty() && steps.isEmpty() && tips.isEmpty(); }

    // 手动食材为完整清单，不能再从步骤补回已删除的项目。
    String shoppingText() { return manualFoods ? "" : actions(); }

    int[] counts;
    final Set<String> scalable = new HashSet<>();

    String original(String title, String text) {
      Matcher m = Pattern.compile("(?:^|[\\s【（(：:|｜])([0-9]{1,2}|[一二两三四五六七八九十]{1,3})(?:\\s*[-~～至—–]\\s*(?:[0-9]{1,2}|[一二两三四五六七八九十]{1,3}))?\\s*人(?:份|配餐量|减脂份|量|食)")
          .matcher(portion.isEmpty() ? text + "\n" + title : portion);
      if (!m.find()) return "";
      int n = number(m.group(1).replace('两', '二'));
      return n > 0 ? String.valueOf(n) : "";
    }

    private String quantity(Matcher m) {
      String n = m.group(1);
      if (n == null || !n.matches("[0-9]{1,9}(?:\\.[0-9]+)?|半|两|[一二三四五六七八九]?十[一二三四五六七八九]?|[一二三四五六七八九]")) return m.group();
      java.math.BigDecimal value = java.math.BigDecimal.valueOf(Shopping.number(n))
          .multiply(java.math.BigDecimal.valueOf(counts[1]))
          .divide(java.math.BigDecimal.valueOf(counts[0]), 3, java.math.RoundingMode.HALF_UP);
      return value.signum() <= 0 ? m.group() : value.stripTrailingZeros().toPlainString() + m.group(2);
    }

    // 只动紧邻已识别食材的用量，不把切成几片、几个小时等当作原料。
    String scaleStep(String text) {
      if (counts[0] == counts[1]) return text;
      Matcher m = Shopping.QTY.matcher(text);
      StringBuffer out = new StringBuffer();
      while (m.find()) {
        String left = text.substring(0, m.start()).trim(), right = text.substring(m.end()).trim();
        if (m.group(1) == null || left.matches("(?s).*[0-9./／~～至—-]") || right.startsWith("小时")) continue;
        for (String name : scalable) {
          if (left.endsWith(name) || right.startsWith(name)) {
            m.appendReplacement(out, quantity(m));
            break;
          }
        }
      }
      return m.appendTail(out).toString();
    }

    void adjust(int[] pair) {
      counts = pair;
      portion = pair[1] + "人份";
      for (String[] food : foods) {
        if (food[0].matches("调料|调味料|腌料") || Shopping.seasoning(food[1])) continue;
        scalable.add(food[1]);
        Matcher m = Shopping.QTY.matcher(food[2]);
        if (pair[0] != pair[1] && m.lookingAt()) food[2] = quantity(m) + food[2].substring(m.end());
      }
      scalable.add("水");
      for (String[] step : steps) {
        step[0] = scaleStep(step[0]);
        step[1] = scaleStep(step[1]);
      }
    }

    String actions() {
      StringBuilder text = new StringBuilder();
      for (String[] step : steps) text.append(step[0]).append(' ').append(step[1]).append('\n');
      return text.toString();
    }
  }

  private static final Pattern PORTION = Pattern.compile(
      "^[【（(]?\\s*([0-9一二两三四五六七八九十~～至-]+\\s*人份?\\s*配餐量)\\s*[】）)]?\\s*[:：]?\\s*(.*)$");
  private static final Pattern TIP = Pattern.compile(HEADING
      + "(?:小贴士|小提示|贴士|小技巧|制作小技巧|烹饪技巧|技巧|注意事项|温馨提示|提示|好吃秘诀|秘诀|小窍门|窍门|小\\s*Tips|Tips)】?\\s*(?:[:：]\\s*(.*))?$", Pattern.CASE_INSENSITIVE);
  private static final Pattern OPERATION = Pattern.compile(
      "洗净|冲洗|泡发|浸泡|切[薄厚细大小]?[成块片段丁丝碎开圈]|平铺|擦干|打散|打入|过筛|抓匀|拌匀|搅拌|焯水|沸水|腌制?|热锅|锅中|入锅|下锅|放入|加入|倒入|加水|加盐|剪[掉去]|开背|按压|裹(?!满)|卷进|撕条|煎(?:到|至|熟|一下)"
          + "|翻炒|爆香|炒香|炒熟|炒匀|炒软|炒透|炒[至到]|炒好|勾芡|炸至|煮熟|煮开|烧开|炖煮|盖上|[大中小]火|收汁|关火|出锅|装盘|盛出|[淋撒](?=[^，。；]*[油葱蒜盐汁])|[蒸煮焖炖烤腌]\\s*[0-9一二三四五六七八九十半]");

  private static boolean multiple(String source) {
    if (source == null || source.isEmpty()) return false;
    String plain = source.replaceAll("[#＃][^#＃\\r\\n\\s]+[#＃]?", "");
    return dishCount(plain) > 1 || plain.contains("合集");
  }

  private static final Pattern EXTRA_OP = Pattern.compile(
      "翻面|定型|处理干净|抹.{0,6}(?:油|盐|粉|酱|淀粉)|加点?(?:盐|油|水|糖|醋)|去[腥皮鳞脏线籽]");
  private static final Pattern OP_TOKEN = Pattern.compile(
      "洗净|冲洗|处理|去腥|擦干|沥干|控干|挤干|腌制?|抓匀|拌匀|搅拌|焯水|抹|裹|切|剁|拍|泡|浸|热锅|油热|下锅|入锅|加|倒|放|翻面|定型|翻炒|爆香|炒|煎|炸|煮|炖|焖|蒸|烤|收汁|出锅|装盘|盛出|撒|淋");
  private static final Pattern PREP_TERM = Pattern.compile(
      "处理干净|洗净|冲洗|去腥|去皮|去鳞|去内脏|去虾线|擦干|沥干|控干|挤干|腌制?|抓匀|改刀|切[薄厚细大小]?[成块片段丁丝碎开圈]|拍碎|泡发|浸泡|焯水|抹.{0,6}(?:淀粉|生粉|面粉)|裹.{0,6}(?:淀粉|生粉|面粉)|静置");
  private static final Pattern TIME_TERM = Pattern.compile(
      "[0-9一二两三四五六七八九十半]+(?:\\s*[-~～至—]\\s*[0-9一二两三四五六七八九十半]+)?\\s*(?:分钟|min|秒|小时|h)", Pattern.CASE_INSENSITIVE);
  private static final Pattern HEAT_TERM = Pattern.compile(
      "[大小中]火|中小火|中大火|微火|油温|[一二三四五六七八九]成热|定型|金黄|起壳|微黄|断生|熟透|冒泡|收汁|微沸|沸腾|油热");
  private static final Pattern AD_NOISE = Pattern.compile(
      ".*(?:橱窗|同款链接|点击链接|下方链接|置顶评论|下单|购买|包邮|优惠券|领券|带货|直播间|加微信|加V|私信领取|主页自取|广告推广|已收录到.*合集|小红书号|rednote).*", Pattern.CASE_INSENSITIVE);
  private static final Pattern CHAT_NOISE = Pattern.compile(
      ".*(?:拉满|太香了?|巨香|绝绝子|yyds|封神|好吃|真香|安排起来|安排上|秒杀外卖|停不下来|下饭神器|家常做法|也能.*吃|都爱吃|爱吃|刺少|放心吃).*", Pattern.CASE_INSENSITIVE);
  private static final Pattern PREP_ONLY_OP = Pattern.compile(
      "处理干净|洗净|冲洗|去腥|去皮|去鳞|去内脏|去虾线|擦干|沥干|控干|挤干|腌制?|泡发|浸泡|焯水|改刀|抹.{0,6}(?:淀粉|生粉|面粉)|裹.{0,6}(?:淀粉|生粉|面粉)");
  private static final Pattern COOK_OP = Pattern.compile("翻炒|爆炒|煸|煎|炸|炖|焖|蒸|烤|煮开|烧开|收汁|翻面|定型|下锅|入锅|热锅|油热");
  private static final Pattern FINISH_OP = Pattern.compile("出锅|装盘|盛出|收汁|撒上?|淋上?|点缀");
  private static final Pattern TIP_CUE = Pattern.compile(
      "(?:^这(?:样|也)?是.*(?:关键|秘诀|窍门|技巧|原因|要点)|(?:^|[，,。；;])(?:这就是|关键在于|秘诀在于|窍门在于|核心在于).*(?:关键|秘诀|窍门|技巧|不破皮|不粘锅|不发黑|不变色|不碎|不散|去腥|入味|更嫩|更脆|更香)|.*(?:不破皮|不粘锅|不发黑|不变色)的(?:关键|秘诀|窍门|技巧|原因))");
  private static final Pattern BACK_REF_TIP = Pattern.compile("^这(?:样|也)?是.*(?:关键|秘诀|窍门|技巧|原因|要点)");
  private static final Pattern INLINE_WATERMARK = Pattern.compile("\\s*(?:[-—–·•|｜]\\s*)?(?:小红书|rednote)(?:号[:：]?\\s*[A-Za-z0-9_]+)?\\s*$", Pattern.CASE_INSENSITIVE);
  private static String normKey(String raw) { return raw == null ? "" : raw.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{P}\\p{S}]+", ""); }
  private static boolean isAdOrWatermark(String line) {
    if (line == null || line.isEmpty()) return true;
    String compact = line.replaceAll("[·•.,，。:：]+", "");
    return TIP_WATERMARK.matcher(line).matches() || TIP_WATERMARK.matcher(compact).matches() || TIP_INTERACT.matcher(line).matches() || AD_NOISE.matcher(line).matches();
  }
  private static boolean isChatNoise(String line) { return line != null && (TAIL_CHAT.matcher(line).matches() || CHAT_NOISE.matcher(line).matches()); }
  private static boolean isTipCue(String line) { return line != null && TIP_CUE.matcher(line).find(); }
  private static boolean hasAction(String line) { return line != null && (OPERATION.matcher(line).find() || EXTRA_OP.matcher(line).find()); }
  private static String stripNoiseSuffix(String raw) {
    String line = stripDecor(raw);
    return line.isEmpty() ? "" : INLINE_WATERMARK.matcher(TIP_SHARE.matcher(line).replaceAll("").trim()).replaceAll("").trim().replaceAll("(?:\\s*[#＃][^#＃\\s]+[#＃]?)+$", "").trim();
  }
  private static String cleanPhotoLine(String raw) {
    String line = stripNoiseSuffix(raw);
    if (line.isEmpty() || line.matches("(?:[#＃][^#＃\\s]+[#＃]?\\s*)+") || (isAdOrWatermark(line) && !hasAction(line)) || (isChatNoise(line) && !hasAction(line) && !isTipCue(line))) return "";
    return line;
  }

  private static int stepQuality(Detail d) {
    if (d == null || d.steps.isEmpty()) return Integer.MIN_VALUE / 4;
    int score = d.structuredSteps ? 3 : 0, valid = 0, prep = 0, heatTime = 0, noise = 0;
    Set<String> seen = new HashSet<>(), actions = new HashSet<>();
    for (String[] s : d.steps) {
      String line = ((s[0] == null ? "" : s[0]) + " " + (s[1] == null ? "" : s[1])).trim();
      String key = normKey(line);
      if (key.isEmpty() || !seen.add(key)) continue;
      boolean hasOp = hasAction(line);
      if (isAdOrWatermark(line)) { score -= hasOp ? 3 : 4; if (!hasOp) { noise++; continue; } }
      else if (isChatNoise(line) && !hasOp) { noise++; score -= 4; continue; }
      if (hasOp) {
        valid++; score += 3;
        for (Matcher am = OP_TOKEN.matcher(line); am.find();) actions.add(am.group());
      } else if (isTipCue(line)) continue;
      if (PREP_TERM.matcher(line).find()) { prep++; score += 2; }
      if (TIME_TERM.matcher(line).find()) { heatTime++; score += 2; }
      if (HEAT_TERM.matcher(line).find()) { heatTime++; score += 2; }
    }
    if (valid == 0) return -10 - noise * 4;
    score += Math.min(actions.size(), 10);
    return valid == 1 && prep == 0 && heatTime == 0 ? score - 2 : score;
  }

  private static boolean mergeFoods(Detail target, Detail other) {
    if (other.foods.isEmpty()) return false;
    if (target.foods.isEmpty()) {
      target.foods = other.foods;
      if (target.portion.isEmpty()) target.portion = other.portion;
      return true;
    }
    Map<String, String[]> byName = new LinkedHashMap<>();
    for (String[] f : target.foods) byName.put(normKey(f[1]), f);
    boolean changed = false;
    for (String[] f : other.foods) {
      String key = normKey(f[1]);
      if (key.isEmpty()) continue;
      String[] prev = byName.get(key);
      if (prev == null) { target.foods.add(f); byName.put(key, f); changed = true; }
      else if (prev[2].isEmpty() && !f[2].isEmpty()) { prev[2] = f[2]; changed = true; }
    }
    return changed;
  }

  private static boolean mergeTips(Detail target, String extraTips) {
    if (extraTips == null || extraTips.trim().isEmpty()) return false;
    List<String> merged = new ArrayList<>();
    for (int src = 0; src < 2; src++) {
      for (String part : (src == 0 ? target.tips : extraTips).split("[\\r\\n]+")) {
        String line = src == 0 ? stripNoiseSuffix(part) : cleanPhotoLine(part);
        if (line.isEmpty() || isAdOrWatermark(line)) continue;
        String key = normKey(line);
        if (key.isEmpty()) continue;
        boolean dup = false;
        for (int i = 0; i < merged.size(); i++) {
          String existing = normKey(merged.get(i));
          if (existing.equals(key) || existing.contains(key)) { dup = true; break; }
          if (key.contains(existing)) { merged.set(i, line); dup = true; break; }
        }
        if (!dup) merged.add(line);
      }
    }
    String joined = String.join("\n", merged).trim();
    if (joined.equals(target.tips.trim())) return false;
    target.tips = joined;
    return true;
  }

  private static boolean hasAnyMatch(Pattern p, String text, String target) {
    for (Matcher m = p.matcher(text); m.find();) if (target.contains(m.group())) return true;
    return false;
  }

  private static boolean supplementEdges(Detail chosen, List<String[]> otherSteps) {
    if (otherSteps.isEmpty() || (chosen.structuredSteps && chosen.steps.size() >= 2)) return false;
    StringBuilder all = new StringBuilder();
    for (String[] s : chosen.steps) all.append(s[0]).append(' ').append(s[1]).append('\n');
    String chosenText = all.toString();
    List<String[]> head = new ArrayList<>(), tail = new ArrayList<>();
    for (String[] s : otherSteps) {
      String line = s[1] == null ? "" : s[1].trim();
      if (line.isEmpty() || isAdOrWatermark(line) || isTipCue(line)) continue;
      boolean isPrep = PREP_ONLY_OP.matcher(line).find() && !COOK_OP.matcher(line).find() && !FINISH_OP.matcher(line).find();
      boolean isFinish = FINISH_OP.matcher(line).find() && !PREP_ONLY_OP.matcher(line).find()
          && !line.matches(".*(?:翻炒|爆炒|煸|煎|炸|炖|焖|蒸|烤).*");
      if (isPrep && !hasAnyMatch(PREP_ONLY_OP, line, chosenText)) { head.add(s); chosenText += line + "\n"; }
      else if (isFinish && !FINISH_OP.matcher(chosenText).find()) { tail.add(s); chosenText += line + "\n"; }
    }
    if (head.isEmpty() && tail.isEmpty()) return false;
    List<String[]> next = new ArrayList<>(head);
    next.addAll(chosen.steps); next.addAll(tail);
    chosen.steps = next;
    return true;
  }

  static Detail detail(String title, String text, List<String> photos) {
    if (multiple(title) || multiple(text)) return new Detail();
    Detail result = organize(text);
    Detail image = organizePhotos(title, text, photos);
    if (mergeFoods(result, image)) result.fromImage = true;
    boolean useImageSteps = !image.steps.isEmpty() && (result.steps.isEmpty()
        || (stepQuality(image) > stepQuality(result) + (result.structuredSteps && result.steps.size() >= 2 ? 3 : 0)
            && (!result.structuredSteps || image.steps.size() >= result.steps.size())));
    if (useImageSteps) {
      List<String[]> bodySteps = result.steps;
      result.steps = image.steps;
      result.structuredSteps = image.structuredSteps;
      result.fromImage = true;
      supplementEdges(result, bodySteps);
    } else if (supplementEdges(result, image.steps)) {
      result.fromImage = true;
    }
    if (!image.tips.isEmpty() && mergeTips(result, image.tips)) result.fromImage = true;
    if (result.foods.isEmpty() && !result.steps.isEmpty()) {
      StringBuilder actions = new StringBuilder();
      for (String[] step : result.steps) actions.append(step[1]).append('\n');
      for (String[] item : Shopping.build(Collections.singletonList(actions.toString())))
        result.foods.add(new String[] {"", item[0], item[1]});
    }
    return result;
  }

  private static Detail organizePhotos(String title, String text, List<String> photos) {
    // 只接续同菜图片；同一张图的重复识别不再追加。
    Detail result = new Detail();
    if (photos == null || photos.isEmpty()) return result;
    String name = shortName("", title), firstName = "", bodyTrim = text == null ? "" : text.trim();
    Set<String> seenLines = new HashSet<>();
    List<String> pages = new ArrayList<>();
    int lastStep = 0, numberedPages = 0;
    // 同一页备鱼与下锅的鱼名识别不一致时，仅采信标题、正文共同确认的鱼名。
    Matcher fish = Pattern.compile("[鱽-鳤]鱼").matcher(title == null ? "" : title);
    String main = fish.find() ? fish.group() : "";
    boolean checkFish = !main.isEmpty() && bodyTrim.contains(main) && !fish.find();
    for (String page : new LinkedHashSet<>(photos)) {
      if (page == null || page.trim().isEmpty() || page.trim().equals(bodyTrim)) continue;
      if (multiple(page)) { if (!pages.isEmpty()) continue; return result; }
      if (checkFish) {
        Matcher pair = Pattern.compile("(?m)^([鱽-鳤]鱼)(?:处理干净|洗净)[\\s\\S]*?下([鱽-鳤]鱼)(?=中?[中大小]火|入锅|，)").matcher(page);
        if (pair.find() && !pair.group(1).equals(pair.group(2))
            && !bodyTrim.contains(pair.group(1)) && !bodyTrim.contains(pair.group(2))) {
          page = page.substring(0, pair.start(1)) + main + page.substring(pair.end(1), pair.start(2))
              + main + page.substring(pair.end(2));
        }
      }
      List<String> lines = new ArrayList<>();
      for (String raw : page.split("[\\r\\n]+")) {
        String clean = cleanPhotoLine(raw);
        if (!clean.isEmpty()) lines.add(clean);
      }
      if (lines.isEmpty()) continue;
      String first = lines.get(0);
      if (!hasAction(first) && !STEP.matcher(first).matches()) {
        String dish = shortName("", first);
        if (!dish.isEmpty()) {
          if (!firstName.isEmpty() && !dish.equals(firstName)) continue;
          if (!name.isEmpty() && !name.contains(dish) && !dish.contains(name)) continue;
          firstName = dish;
        }
      }
      StringBuilder pageBuf = new StringBuilder();
      boolean useful = false;
      int pageStep = 0;
      for (String line : lines) {
        boolean heading = FOOD.matcher(line).matches() || METHOD.matcher(line).matches() || TIP.matcher(line).matches();
        String key = normKey(line);
        if (!heading && key.length() >= 4 && !seenLines.add(key)) continue;
        if (hasAction(line) || heading || AMOUNT.matcher(line).matches()) useful = true;
        Matcher step = STEP.matcher(line);
        if (!heading && step.matches()) pageStep = stepNumber(step);
        pageBuf.append(line).append('\n');
      }
      if (!useful) continue;
      pages.add(pageBuf.toString());
      if (pageStep > 0) {
        lastStep = pageStep;
        numberedPages = pages.size();
      }
    }
    // 只给最后一张编号图之后的动作图续号，编号之间的跨图续句仍按原文处理。
    for (int i = numberedPages; lastStep > 0 && i < pages.size(); i++) {
      String page = pages.get(i);
      StringBuilder caption = new StringBuilder();
      int end = 0;
      for (String line : page.split("\n")) {
        if (FOOD.matcher(line).matches() || METHOD.matcher(line).matches() || INLINE_METHOD.matcher(line).matches()
            || TIP.matcher(line).matches() || END.matcher(line).matches() || EMOJI_LINE.matcher(line).matches()) break;
        end += line.length() + 1;
        if (hanCount(line) == 0 && !line.matches("(?i)[0-9./~～-]+\\s*(?:kg|g|ml|l|min|h|s|℃|%)?[，。、]?")
            && !line.matches("[）)。，；]+")) continue;
        caption.append(line);
      }
      if (hasAction(caption.toString())) {
        pages.set(i, (++lastStep) + "、" + caption + "\n" + page.substring(end));
      }
      if (end < page.length()) break; // 进入食材、技巧等新章节后不再续号。
    }
    StringBuilder joined = new StringBuilder();
    for (String page : pages) joined.append(page);
    return joined.length() == 0 ? result : organize(joined.toString());
  }

  private static final Pattern INLINE_METHOD = Pattern.compile(
      HEADING + "(?:" + METHOD_CORE + "|视频步骤)】?\\s*[:：]\\s*(.*)$");

  private static Detail organize(String source) {
    Detail out = new Detail();
    if (source == null || source.trim().isEmpty()) return out;
    StringBuilder body = new StringBuilder(), tips = new StringBuilder(), extraFoods = new StringBuilder();
    List<String[]> plain = new ArrayList<>();
    boolean method = false, explicit = false, tip = false, numbered = false, inFood = false, inMidFood = false, ended = false;
    boolean continuation = false;
    for (String raw : source.replaceAll("[，,。；; ]+(?=(?:做法|步骤|小贴士|技巧)[:：])", "\n")
        .replaceAll("[|｜]\\s*(?=[0-9一二两三四五六七八九十]+人份?配餐量)", "\n")
        .split("[\\r\\n]+")) {
      String line = stripDecor(raw);
      if (line.isEmpty() || line.matches("(?:[#＃]|关注我|记得关注|点赞收藏|（#).*")) continue;
      line = INLINE_WATERMARK.matcher(TIP_SHARE.matcher(line).replaceAll("").trim()).replaceAll("").trim();
      if (line.isEmpty() || (isAdOrWatermark(line) && !hasAction(line))) continue;
      Matcher portion = PORTION.matcher(line);
      if (portion.matches()) {
        if (!out.portion.isEmpty() || method) continue;
        tip = false; out.portion = portion.group(1); line = "食材：" + portion.group(2);
      }
      Matcher hint = TIP.matcher(line);
      if (hint.matches()) {
        tip = true; inFood = inMidFood = ended = false;
        line = hint.group(1);
        if (line == null || line.trim().isEmpty()) continue;
        line = line.trim();
      }
      Matcher inline = INLINE_METHOD.matcher(line);
      boolean hasInline = inline.matches();
      if (METHOD.matcher(line).matches() || hasInline || line.equals("视频步骤")) {
        tip = inFood = inMidFood = ended = continuation = false;
        if (!explicit && !numbered) { if (!method) body.append("做法\n"); plain.clear(); }
        explicit = method = true;
        if (!hasInline || inline.group(1).trim().isEmpty()) continue;
        line = inline.group(1).trim();
      }
      if (tip) {
        if (!method && !explicit && !numbered && FOOD.matcher(line).matches()) {
          tip = false;
        } else {
          if (TAIL_CHAT.matcher(line).matches() && !line.matches(".*(?:避|免|不[要能用]|少放|控制).*")) {
            tip = false; ended = true; continue;
          }
          tips.append(line).append('\n');
          continue;
        }
      }
      boolean sentenceEnd = line.matches(".*[。；;！!]$");
      if (!out.portion.isEmpty() && !method && !numbered && !STEP.matcher(line).matches())
        line = line.replaceAll("(?<=[克个根片块斤勺瓣颗gG])\\s+(?=[\\p{IsHan}])|[|｜+＋]", "、")
            .replaceFirst("。$", "");
      Matcher food = FOOD.matcher(line);
      if (food.matches()) {
        if (explicit || numbered) {
          inMidFood = true; ended = false; extraFoods.append(line).append('\n'); continue;
        }
        if (method) { method = false; plain.clear(); body.setLength(0); }
        inFood = true; ended = false;
        if (food.group(2) != null && !food.group(2).trim().isEmpty() && out.portion.isEmpty())
          out.portion = food.group(2).trim();
        body.append(line).append('\n');
        continue;
      }
      if (END.matcher(line).matches()) { inFood = inMidFood = false; ended = true; continue; }
      if (EMOJI_LINE.matcher(line).matches()) {
        inMidFood = false;
        if ((method || numbered) && !OPERATION.matcher(line).find()) { ended = true; continue; }
        continue;
      }
      if ((inFood || inMidFood) && !STEP.matcher(line).matches()
          && !raw.trim().matches("^[^\\p{IsHan}0-9A-Za-z①-⑳\\[#【（(*•·\\-]+.*")
          && (line.contains("、") || line.contains("，") || AMOUNT.matcher(line).matches() || line.length() <= 14)
          && !OPERATION.matcher(line).find()) {
        (inMidFood ? extraFoods : body).append(line).append('\n');
        continue;
      }
      if (inMidFood) inMidFood = false;
      if (ended && !STEP.matcher(line).matches()) continue;
      if (ended && STEP.matcher(line).matches()) ended = false;
      if (inFood && (OPERATION.matcher(line).find() || STEP.matcher(line).matches())) inFood = false;
      if (!method && !explicit && !numbered && line.matches(".*[？?].*")) continue;
      if (!explicit && !numbered && line.matches("^(?:做法|步骤)[^：:]{0,6}[：:]$")) continue;
      if (!explicit && !numbered && TAIL_CHAT.matcher(line).matches()) {
        if (method) ended = true;
        continue;
      }
      if (numbered && TAIL_CHAT.matcher(line).matches() && !OPERATION.matcher(line).find()) {
        ended = true;
        continue;
      }
      if (numbered) line = line.replaceAll("\\s*[#＃][^#＃\\r\\n]+[#＃]?\\s*", "").trim();
      if (line.isEmpty()) continue;
      numbered |= STEP.matcher(line).matches();
      // 动作词只定位段落起点，后续字幕可能只有调料或承接上一行动作。
      if (!numbered && (method || hasAction(line))) {
        if (!explicit && method && !hasAction(line)) {
          if (isTipCue(line)) {
            String prev = !plain.isEmpty() && BACK_REF_TIP.matcher(line).find() ? plain.get(plain.size() - 1)[1].replaceFirst("[。；;！!]+$", "") : "";
            tips.append(prev.isEmpty() ? line : prev + "，" + line).append('\n');
            continuation = false;
            continue;
          }
          if (isChatNoise(line)) { continuation = false; continue; }
        }
        if (!method) {
          body.append("做法\n");
          method = true;
        }
        for (String part : line.split("[；;。]+")) {
          part = part.trim();
          if (part.isEmpty()) continue;
          if (continuation) plain.get(plain.size() - 1)[1] += part;
          else plain.add(new String[] {"", part});
          continuation = false;
        }
        // 配餐卡片按句号断步，排版产生的折行仍属于同一句。
        continuation = !out.portion.isEmpty() && !explicit && !sentenceEnd && !plain.isEmpty();
      }
      body.append(line).append('\n');
    }
    String clean = body.toString();
    out.foods = ingredients(clean);
    if (extraFoods.length() > 0) out.foods.addAll(ingredients(extraFoods.toString()));
    for (String[] food : out.foods) {
      if (food[1].endsWith("约") && !food[2].isEmpty()) {
        food[1] = food[1].substring(0, food[1].length() - 1).trim();
        food[2] = "约" + food[2];
      }
    }
    out.steps = numbered ? cooking(clean) : plain;
    out.structuredSteps = numbered || (explicit && !out.steps.isEmpty());
    out.tips = tips.toString().trim();
    return out;
  }

  private static final Pattern COUNT = Pattern.compile(
      "([0-9]{1,2}|[一二两三四五六七八九十]{1,3})\\s*[道种款](?!食材|调料|材料|配料|调味|工序|步骤|酱料)");

  // “食材只需要三种”统计的是食材，不是菜品。
  private static final Pattern COUNTED_FOOD = Pattern.compile(
      HEADING + "[ \\t]*(?:" + Shopping.FOOD_NAMES + ")" + Shopping.FOOD_COUNT, Pattern.MULTILINE);
  private static final Pattern NON_COLLECTION = Pattern.compile(
      "(?<![0-9一二两三四五六七八九十])(?:(?:[0-9]{1,2}|[一二两三四五六七八九十]{1,3})\\s*[道种款][\\p{IsHan}]{0,8}(?:之一|对比|比较|区别|差异|评测|测评|PK|pk|哪[个种款]|二选一|任选)"
          + "|(?:2|二|两)\\s*种(?:吃法|做法|方式|方法|口味|口感|版本|风格))");

  static int dishCount(String title) {
    if (title == null || title.isEmpty()) return 0;
    String cleaned = NON_COLLECTION.matcher(COUNTED_FOOD.matcher(title).replaceAll("")).replaceAll("");
    Matcher m = COUNT.matcher(cleaned);
    return m.find() ? number(m.group(1).replace('两', '二')) : 0;
  }

  private static int number(String n) {
    if (n.matches("[0-9]{1,2}")) return Integer.parseInt(n);
    if (!n.matches("[一二三四五六七八九]?十?[一二三四五六七八九]?")) return -1;
    String digits = "零一二三四五六七八九";
    int ten = n.indexOf('十');
    if (ten < 0) return digits.indexOf(n);
    return (ten == 0 ? 1 : digits.indexOf(n.charAt(0))) * 10
        + (ten == n.length() - 1 ? 0 : digits.indexOf(n.charAt(ten + 1)));
  }

  private static final Pattern DISH = Pattern.compile(
      ".*(?:[炒煎蒸煮炖焖烤炸烧拌煲卤炝烩煨涮焗腌].+|白灼.+|.+菜心|[汤羹粥面饭粉饼糕包饺卷丸酥挞派堡奶茶汁露冻煲肉鱼虾蟹贝鸡鸭鹅排翅腿蛋肝肚腩蹄肠笋藕菇瓜茄]|豆腐|土豆|沙拉|排骨|肉丝|肉片|鸡丁|丸子|饺子|包子|馄饨|抄手|面包|甜品|冰淇淋)$");
  private static final Pattern NOISE = Pattern.compile(
      ".*(?:正值|肥美季|终于|吃上了|网友|配方|真的|原来|好吃|好了|太香|下饭了|安排|舒服|浓郁|鲜香|分享|教程|收藏|秘诀|学会|这样|怎么|厨房|日常|挑战|推荐|图文菜谱|食材|步骤|准备|加入|放入|切成|洗净|适量|出锅|分钟|即可|跟着.*学做|小红书|不变色|不发黑|[了呀啊吧吗呢哦]$).*"
          + "|(?:家常|快手|下饭|懒人|减脂|宝宝|一人食)?(?:菜谱|食谱|美食|早餐|午餐|晚餐|家常菜|快手菜|下饭菜|做饭|做菜|美食教程|减脂餐|一日三餐|一人食|吃饭|甜品|菜|饭)");
  private static final Pattern BODY_NAME = Pattern.compile(
      "(?:菜名|菜品|今日菜单|今天做的是|今天做|今天吃|分享(?:这道|一道)?(?:[\\p{IsHan}]{0,6}的)?)\\s*[：:]?\\s*【?([\\p{IsHan}a-zA-Z0-9]{2,16})|【([^】\\n]{2,16})】");

  private static String cleanName(String part) {
    return part.replaceFirst("^(?:.{0,8}(?:这[道锅碗盘份款个]|就馋|最爱吃|教你做)|[\\p{IsHan}]{2,4}版|(?:(?:零失败|超简单|巨简单|两人份?|好吃又好看的?|超好吃的?)(?:家常)?)+)", "")
        .replaceFirst("(?:一煎就破|一煮就烂|不破皮|必须|赶紧|快来|安排|荤素搭配|软嫩|鲜掉|超级|真的|太好吃|巨好吃|好吃到|简单又|做法分享|的做法|的家常做法|教程).*$", "")
        .replaceFirst("(?:的)?(?:做法|食谱)$", "");
  }

  // 标题先挑有烹饪方式或食物特征的片段；正文只认明确标注、独立菜名和话题。
  static String shortName(String title, String text) {
    String fallback = "";
    for (String part : title.split("[^\\p{IsHan}a-zA-Z0-9]+")) {
      int n = dishCount(part);
      if (n > 1) {
        String topic = COUNT.matcher(part).replaceFirst("").replaceFirst("的?(?:吃法|做法|合集|大全|系列|推荐|安排).*$", "");
        topic = cleanName(topic).replaceFirst("的$", "");
        return (topic.length() > 12 ? "" : topic) + "合集（" + n + "道）";
      }
      String s = cleanName(part);
      if (s.length() < 2 || s.length() > 16 || NOISE.matcher(s).matches()) continue;
      if (DISH.matcher(s).matches()) return s;
      if (fallback.isEmpty() && s.length() <= 10 && !s.matches(".*(?:不知道|吃什么|这么|这个|早餐|午餐|晚餐|[我你他]|[0-9]+).*")) fallback = s;
    }
    Matcher m = BODY_NAME.matcher(text);
    while (m.find()) {
      String s = cleanName(m.group(1) == null ? m.group(2) : m.group(1));
      if (s.length() >= 2 && !NOISE.matcher(s).matches() && (m.group(1) != null || DISH.matcher(s).matches())) return s;
    }
    Matcher names = Pattern.compile("(?m)(?:^[ \\t]*|[#＃])([\\p{IsHan}a-zA-Z]{2,16})(?=[ \\t]*$|[：:#＃\\[]|\\s+#)").matcher(text);
    while (names.find()) {
      String s = cleanName(names.group(1));
      if (s.length() >= 2 && !NOISE.matcher(s).matches() && DISH.matcher(s).matches()) return s;
    }
    return fallback;
  }

  private static final Pattern STAPLE = Pattern.compile("(?:(?<!下)饭|面|面条|米粉|炒粉|河粉|粥|饺子?|馄饨|包子|馒头|饼|面包)$");
  private static final Pattern COLD = Pattern.compile("凉菜|冷盘|沙拉|拍黄瓜|拌");
  private static final Pattern BRAISE = Pattern.compile("[烧炖焖煨煲卤]");
  private static final Pattern FRY = Pattern.compile("炒|煸|干锅|葱爆|酱爆");
  private static final Pattern SOUP_STEP = Pattern.compile("煲汤|煮汤|炖汤|熬汤");
  private static final Pattern STEAM_STEP = Pattern.compile("上锅蒸|放入蒸锅|蒸至|蒸熟|蒸制|蒸\\s*[0-9一二三四五六七八九十]");
  private static final Pattern BRAISE_STEP = Pattern.compile("[焖炖煨]\\s*(?:煮|熟|至|软|烂|[0-9一二三四五六七八九十])|红烧");
  private static final Pattern FRY_STEP = Pattern.compile("翻炒|爆炒|煸炒|炒[熟匀至软散变]");
  private static final Pattern COLD_STEP = Pattern.compile("凉拌|拌匀即可|拌匀[。！!\\s]*$");

  static String type(String name, String body) {
    String s = name.replace("蒸鱼豉油", "").replace("高汤", "").trim();
    if (multiple(s)) return s.matches(".*汤(?:合集|大全|系列).*") ? "汤" : "其他";
    if (STAPLE.matcher(s).find()) return "主食";
    if (s.endsWith("汤") || s.endsWith("羹")) return "汤";
    if (s.contains("白灼") || COLD.matcher(s).find()) return "凉菜";
    if (s.contains("蒸")) return "蒸菜";
    if (s.contains("酸菜鱼") || BRAISE.matcher(s).find()) return "烧炖";
    if (FRY.matcher(s).find()) return "小炒";
    String steps = body.split("[#＃]", 2)[0].replace("蒸鱼豉油", "");
    if (SOUP_STEP.matcher(steps).find()) return "汤";
    if (STEAM_STEP.matcher(steps).find()) return "蒸菜";
    if (BRAISE_STEP.matcher(steps).find()) return "烧炖";
    if (FRY_STEP.matcher(steps).find()) return "小炒";
    if (COLD_STEP.matcher(steps).find()) return "凉菜";
    return "其他";
  }

  private static String photoSoupName(String page) {
    String[] lines = page.trim().split("[\\r\\n]+", 4);
    for (int j = 0; j < Math.min(3, lines.length); j++) {
      String line = lines[j];
      if (METHOD.matcher(line).matches()) break;
      Matcher m = SOUP_NAME.matcher(line);
      if (m.find() && soupTitle(m.group(4))) return m.group(4);
      if (line.contains("配餐量") || FOOD.matcher(line).matches() || STEP.matcher(line).matches()) break;
    }
    return "";
  }

  private static String photoDishName(String page, boolean soup) {
    if (page == null || page.trim().isEmpty()) return "";
    if (soup) return photoSoupName(page);
    if (multiple(page)) return "";
    String first = stripDecor(page.trim().split("[\\r\\n]", 2)[0])
        .replaceFirst("^(?:[①-⑳]|[0-9一二三四五六七八九十]+[、.．：:])\\s*", "");
    if (first.isEmpty() || METHOD.matcher(first).matches() || FOOD.matcher(first).matches()
        || STEP.matcher(first).matches() || END.matcher(first).matches()
        || TIP.matcher(first).matches() || TAIL_CHAT.matcher(first).matches()
        || OPERATION.matcher(first).find()) return "";
    String name = shortName("", first);
    return !name.isEmpty() ? name : (first.matches("[\\p{IsHan}a-zA-Z]{2,10}") ? shortName(first, "") : "");
  }

  private static boolean isDishContinuation(String page) {
    if (page == null || page.trim().isEmpty() || multiple(page)) return false;
    String first = stripDecor(page.trim().split("[\\r\\n]", 2)[0]);
    if (first.isEmpty() || END.matcher(first).matches() || TAIL_CHAT.matcher(first).matches()
        || first.matches("(?:[#＃]|关注我|记得关注|点赞收藏).*")) return false;
    return STEP.matcher(first).matches() || METHOD.matcher(first).matches()
        || FOOD.matcher(first).matches() || page.contains("配餐量") || OPERATION.matcher(page).find();
  }

  // 一张封面加每道菜一张图；允许额外汇总/结尾图或某道菜跨图续页。
  static List<String[]> photoDishes(String title, String text, List<String> images, Map<String, String> readings) {
    int count = dishCount(title);
    if (count < 2 || images == null || images.size() < count + 1 || images.size() > count * 2 + 2)
      return Collections.emptyList();
    boolean soup = title.contains("汤");
    String[] names = soup ? new String[count + 1] : null;
    if (soup) { soupNames(text, names); soupNames(readings.get(images.get(0)), names); }
    List<String[]> out = new ArrayList<>();
    boolean named = false;
    if (images.size() == count + 1) {
      for (int i = 1; i <= count; i++) {
        String page = readings.getOrDefault(images.get(i), "");
        if (page == null) page = "";
        String name;
        if (soup) {
          name = photoSoupName(page);
          if (name.isEmpty() && names[i] != null) name = names[i];
          if (name.isEmpty()) name = soupIngredients(page);
          if (name.isEmpty()) name = "第" + i + "道汤";
        } else {
          String first = page.trim().split("[\\r\\n]", 2)[0].replaceFirst("^(?:[①-⑳]|[0-9一二三四五六七八九十]+[、.．：:])\\s*", "");
          name = shortName("", first);
          if (name.isEmpty()) name = "第" + i + "道菜";
          else named = true;
        }
        out.add(new String[] {name, page, String.valueOf(i)});
      }
      return (soup || named) ? out : Collections.emptyList();
    }
    for (int i = 1; i < images.size(); i++) {
      String page = readings.getOrDefault(images.get(i), "");
      if (page == null) page = "";
      String name = photoDishName(page, soup);
      int remain = images.size() - 1 - i, need = count - out.size();
      if (need == 0 || (name.isEmpty() && remain >= need)) {
        if (name.isEmpty() && !out.isEmpty() && isDishContinuation(page)) {
          String[] last = out.get(out.size() - 1);
          last[1] = last[1].isEmpty() ? page : last[1] + "\n" + page;
        }
        continue;
      }
      if (!name.isEmpty()) { named = true; out.add(new String[] {name, page, String.valueOf(i)}); }
      else if (isDishContinuation(page) || (soup && !soupIngredients(page).isEmpty())) {
        int idx = out.size() + 1;
        String fb = soup ? (names[idx] != null ? names[idx] : soupIngredients(page)) : "";
        if (fb.isEmpty()) fb = "第" + idx + (soup ? "道汤" : "道菜"); else named = true;
        out.add(new String[] {fb, page, String.valueOf(i)});
      }
    }
    return (soup || named) && !out.isEmpty() ? out : Collections.emptyList();
  }

  private static final Pattern SOUP_NAME = Pattern.compile(
      "(?:^|[^\\p{IsHan}0-9])(?:(图|第)?([0-9]{1,2}|[一二三四五六七八九十]{1,3}(?=[道款、.．:：)） \\t]))[道款、.．:：)） \\t]*|([①-⑳]))?"
          + "[【 \\t]*([\\p{IsHan}]{2,12}汤)(?![\\p{IsHan}])");

  private static boolean soupTitle(String name) {
    return !NOISE.matcher(name).matches() && dishCount(name) == 0
        && !name.matches(".*(?:合集|暖胃|秋冬|喝|做法|煮汤|煲汤|炖汤|熬汤|的汤|道汤|款汤).*");
  }

  // 有编号直接定位；无编号的名单必须完整，避免少一个名字导致后面全部错位。
  private static void soupNames(String source, String[] names) {
    if (source == null) return;
    List<String> list = new ArrayList<>();
    Matcher m = SOUP_NAME.matcher(source);
    boolean numbered = false;
    while (m.find()) {
      String name = m.group(4);
      if (!soupTitle(name)) continue;
      list.add(name);
      if (m.group(2) == null && m.group(3) == null) continue;
      numbered = true;
      int i = m.group(2) == null ? m.group(3).charAt(0) - '①' + 1 : number(m.group(2));
      if ("图".equals(m.group(1))) i--;
      if (i > 0 && i < names.length && names[i] == null) names[i] = name;
    }
    if (!numbered && list.size() == names.length - 1)
      for (int i = 1; i < names.length; i++) if (names[i] == null) names[i] = list.get(i - 1);
  }

  private static String soupIngredients(String page) {
    List<String> main = new ArrayList<>();
    for (String line : page.split("[\\r\\n]+")) {
      if (METHOD.matcher(line).matches() || STEP.matcher(line).matches()) break;
      for (String item : line.split("[、，,；;。|｜：:]")) {
        item = item.trim();
        if (item.length() > 24) continue;
        Matcher amount = AMOUNT.matcher(item);
        if (!amount.matches()) continue;
        String food = amount.group(1).trim().replaceFirst("约$", "").replaceFirst("^[嫩老南北]豆腐$", "豆腐");
        if (!food.matches("[\\p{IsHan}]{2,5}") || NOISE.matcher(food).matches()
            || food.matches(".*(?:水|油|盐|糖|葱|姜|蒜|胡椒|料酒|鸡精|淀粉|味精|生抽|蚝油|高汤|适量|倒入|加热|小火|大火).*")) continue;
        if (!main.contains(food)) main.add(food);
        if (main.size() == 2) return main.get(0) + main.get(1) + "汤";
      }
    }
    return "";
  }

  // 编号连续、标题和菜名都有合集特征时才按菜拆，避免把一道菜的步骤误判为多道菜。
  static List<String[]> dishes(String title, String text) {
    List<String[]> out = new ArrayList<>();
    int count = dishCount(title);
    if (count < 2) return out;
    Pattern ordinal = Pattern.compile("^(?:([①-⑳])|([0-9]{1,2}|[一二三四五六七八九十]{1,3})(?:[.．](?![0-9])|[、:：)）]|\\uFE0F?\\u20E3|(?=\\s*[|｜])))\\s*[|｜:：]?\\s*(.*)$");
    Pattern heading = Pattern.compile("^【?([^\\s，。；：:｜|】]{2,16})】?(?:[\\s：:｜|]+(.*))?$");
    String name = "";
    StringBuilder body = new StringBuilder();
    for (String raw : text.replace('\u00a0', ' ').replace('\u3000', ' ').replace("\u200b", "").split("[\\r\\n]+")) {
      String line = raw.trim();
      if (line.isEmpty()) continue;
      String stripped = stripDecor(line);
      if (out.size() == count && body.length() > 0
          && (END.matcher(stripped).matches() || TIP.matcher(stripped).matches() || line.startsWith("💡")
              || stripped.matches("(?:[#＃]|关注我|喜欢的|记得关注|更多美食|.*(?:多吃[一二两半]碗饭|今晚配饭|想喝点热乎|你更爱|你最爱|评论区)).*$"))) break;
      Matcher m = ordinal.matcher(line);
      if (m.matches()) {
        int k = m.group(1) == null ? number(m.group(2)) : m.group(1).charAt(0) - '①' + 1;
        if (k != out.size() + 1) return Collections.emptyList();
        if (!name.isEmpty()) out.get(out.size() - 1)[1] = body.toString().trim();
        Matcher h = heading.matcher(m.group(3));
        if (!h.matches()) return Collections.emptyList();
        name = h.group(1);
        if (NOISE.matcher(name).matches() || name.matches("(?:备料|调汁|热锅|起锅|倒入|翻炒|装盘|收汁|切菜|处理食材).*"))
          return Collections.emptyList();
        out.add(new String[] {name, ""});
        body.setLength(0);
        if (h.group(2) != null) body.append(h.group(2));
      } else if (!name.isEmpty()) {
        if (body.length() > 0) body.append('\n');
        body.append(line);
      }
    }
    if (out.size() != count) return Collections.emptyList();
    out.get(out.size() - 1)[1] = body.toString().trim();
    for (String[] dish : out) if (dish[1].isEmpty()) return Collections.emptyList();
    return out;
  }

  static String formatRecipeText(String title, Detail detail, String fallbackText, String note) {
    StringBuilder out = new StringBuilder("【").append(title == null ? "" : title.trim()).append("】");
    if (detail != null && !detail.empty()) {
      if (!detail.portion.isEmpty()) out.append("（").append(detail.portion).append("）");
      if (!detail.foods.isEmpty()) {
        out.append("\n\n食材：");
        for (String[] f : detail.foods) out.append("\n- ").append(f[1]).append(f[2].isEmpty() ? "" : " " + f[2]);
      }
      if (!detail.steps.isEmpty()) {
        out.append("\n\n做法：");
        for (int i = 0; i < detail.steps.size(); i++) {
          String[] s = detail.steps.get(i);
          out.append("\n").append(i + 1).append(". ").append(s[0].isEmpty() ? "" : s[0] + (s[1].isEmpty() ? "" : "：")).append(s[1]);
        }
      }
      if (!detail.tips.isEmpty()) out.append("\n\n小贴士：\n").append(detail.tips.trim());
    } else if (fallbackText != null && !fallbackText.trim().isEmpty()) {
      out.append("\n\n").append(fallbackText.trim().replaceAll("(?:\\r?\\n[ \\t　]*)+", "\n"));
    }
    if (note != null && !note.trim().isEmpty()) out.append("\n\n我的复盘：\n").append(note.trim());
    return out.toString();
  }

  static final class ParsedText {
    final String title, category, text; final int foodCount, stepCount;
    ParsedText(String title, String category, String text, int foodCount, int stepCount) {
      this.title = title; this.category = category; this.text = text; this.foodCount = foodCount; this.stepCount = stepCount;
    }
  }

  static ParsedText parsePlainText(String raw) {
    if (raw == null || raw.trim().isEmpty()) return new ParsedText("", "其他", "", 0, 0);
    String norm = raw.replace("\r\n", "\n").replace('\r', '\n')
        .replace('\u00a0', ' ').replace('\u3000', ' ').replace("\u200b", "").trim();
    StringBuilder cleaned = new StringBuilder();
    String first = "";
    int blanks = 0;
    for (String line : norm.split("\n", -1)) {
      String t = line.replace("[话题]", "").trim();
      if (t.matches("(?:[#＃][^#＃\\s]+[#＃]?\\s*)+")) continue;
      t = t.replaceAll("(?:\\s*[#＃][^#＃\\s]+[#＃]?)+$", "").trim();
      if (t.isEmpty()) { if (cleaned.length() > 0 && ++blanks == 1) cleaned.append('\n'); continue; }
      blanks = 0;
      if (first.isEmpty() && !FOOD.matcher(stripDecor(t)).matches()
          && !METHOD.matcher(stripDecor(t)).matches() && !STEP.matcher(stripDecor(t)).matches()
          && !PORTION.matcher(stripDecor(t)).matches() && !END.matcher(stripDecor(t)).matches())
        first = t;
      if (cleaned.length() > 0) cleaned.append('\n');
      cleaned.append(t);
    }
    String body = cleaned.toString().trim();
    if (body.isEmpty()) body = norm;
    String name = shortName(first, norm);
    if (name.isEmpty() && !first.isEmpty()) {
      String f = stripDecor(first).replaceAll("[《》【】「」]", "").trim();
      if (f.length() >= 2 && f.length() <= 20 && !NOISE.matcher(f).matches()) name = f;
    }
    Detail d = detail(name, body, Collections.emptyList());
    String cat = type(name, body);
    return new ParsedText(name, cat, body, d.foods.size(), d.steps.size());
  }

  private static final Pattern TIP_STRONG = Pattern.compile(
      "技巧|秘诀|秘密|窍门|讲究|放调料.{0,4}时机|调料.{0,4}时机|避坑|口诀|原理|保鲜|去腥|腌制方法|万能公式|指南|常识|怎么选|怎么挑|刀工|火候|开锅|养锅|焯水|焯烫|飞水|解冻|泡发|切配|小妙招|妙招");
  private static final Pattern TIP_TAG = Pattern.compile(
      "[#＃]\\s*(?:厨房技巧|做饭技巧|做菜技巧|烹饪技巧|生活小妙招|厨房小妙招|小妙招|厨房干货|烹饪干货|科普|生活常识|厨房常识)(?:\\s|[#＃\\[]|$)");
  private static final Pattern TIP_BULLET = Pattern.compile(
      "^(?:[✅✔☑🔹🔸👉▪▸•]|\\u2705|\\u2714|\\u2611)\\s*(.+)$");
  private static final Pattern TIP_GROUP_HEAD = Pattern.compile(
      "^(?:[\\p{So}\\p{Sk}]|\\uD83C[\\uDC00-\\uDFFF]|\\uD83D[\\uDC00-\\uDFFF]|\\uD83E[\\uDC00-\\uDFFF]|[\\u2600-\\u27BF])+\\s*(.+)$");
  private static final Pattern TIP_ZERO_WIDTH = Pattern.compile("[\\u200b\\u200c\\u200d\\uFEFF\\uFE0F\\uFE0E]");
  private static final Pattern TIP_INTRO = Pattern.compile(
      "(?:——|—–|--|今天一次说清|一次说清|一篇看懂|看完就懂)[—–\\-。！!～~]*$");
  private static final Pattern TIP_PRINCIPLE = Pattern.compile("^(?:总原则|核心原则|基本原则|原则|口诀)[：:].+");
  private static final Pattern TIP_COOK_SEQ = Pattern.compile("翻炒|爆香|炒匀|炒熟|出锅|装盘|盛出|焖煮|炖煮|收汁|上锅蒸");
  private static final Pattern TIP_INLINE_QTY = Pattern.compile(
      "[0-9一二三四五六七八九十两半]+\\s*(?:kg|g|ml|l|克|公斤|千克|毫升|斤|两|[大小汤茶]?勺|瓣|根|块|片|颗|条|朵|把|碗|杯)(?![\\p{IsHan}a-zA-Z])",
      Pattern.CASE_INSENSITIVE);
  private static final Pattern TIP_NON_SEASONING = Pattern.compile("亚硝酸盐|硝酸盐|草酸盐|无机盐|矿物盐|碳酸盐|磷酸盐");
  private static final Pattern TIP_HASH_TOKEN = Pattern.compile("[#＃]([^#＃\\s]+)");
  private static final Pattern TIP_HASH_PARENS = Pattern.compile("（\\s*(?:[#＃][^#＃\\s（）]+\\s*)+）$");
  private static final Pattern TIP_NEGATED = Pattern.compile("(?:无|没|零|不需要|不用|无需|不讲|不靠)\\s*技巧");
  private static final Pattern TIP_WATERMARK = Pattern.compile(
      "^(?:小\\s*红\\s*书(?:号.*)?|rednote|已收录到.*合集)$", Pattern.CASE_INSENSITIVE);
  private static final Pattern TIP_SHARE = Pattern.compile(
      "(?:存下链接[,，]?\\s*去【?(?:小红书|抖音)】?阅读全文.*|复制.{0,8}打开(?:小红书|抖音).*|去【?(?:小红书|抖音)】?(?:看|阅读)全文.*|\\s*[-—–]\\s*(?:小红书|rednote))$", Pattern.CASE_INSENSITIVE);
  private static final Pattern TIP_INTERACT = Pattern.compile(
      ".*(?:点赞收藏|点赞关注|记得点赞|关注我|记得关注|评论区|欢迎留言|觉得有用|希望对你有帮助|快收藏|赶紧收藏|收藏起来|分享给|别忘了点赞).*");
  private static final Pattern TIP_ORDINAL = Pattern.compile(
      "^(?:([①-⑳])|([0-9]{1,2})(?:[.．](?![0-9])|[、:：)）]|\\uFE0F?\\u20E3))\\s*(.*)$");
  private static final Pattern TIP_SPLIT_SEP = Pattern.compile(
      "^([^—–\\-:：]{1,12}?)\\s*(?:——|—一|一—|-一|一-|—|–|--|[：:])\\s*(.+)$");
  private static final Pattern TIP_BAD_LEAD_ONE = Pattern.compile(
      "^([|lI])([0-9](?:[.．](?![0-9])|[、:：)）]|\\uFE0F?\\u20E3))");
  private static final Pattern TIP_INLINE_ORD = Pattern.compile(
      "(?<=[。！？!])\\s*(?=(?:[①-⑳]|(?:[0-9]{1,2}|[|lI][0-9])(?:[.．](?![0-9])|[、:：)）]|\\uFE0F?\\u20E3)))");
  private static final Pattern TIP_SENT_END = Pattern.compile("[。！？!]$");
  private static final Pattern TIP_GARBAGE_ASCII = Pattern.compile("(?<!\\d)[A-Za-z]{2,}");
  private static final Pattern TIP_OCR_DASH = Pattern.compile("^([\\p{IsHan}A-Za-z]{1,6})\\s*一\\s*(.+)$");
  private static final String TIP_MEASURE_HEAD = "勺克个半碗滴片块斤份些点会下起次步边锅杯把根瓣小两三四五六七八九十百千万定直样般共并同切味旁角侧头尾层圈面身口眼秒分天年月周晚早倍成度升毫致";
  private static final String TIP_BAD_LEFT_TAIL = "统第唯单逐进上下前后另再又做煎煮放加炒等这那哪每任多少好像如不只仅才就先把它给让在是有和与或也还都很更最太挺真可能要会想去来到从对向被用按跟比为因虽但而则即若当之了着过看说听吃喝";
  private static final String TIP_SINGLE_OK = "盐糖醋酒姜蒜葱油酱椒";
  private static final String[][] TIP_ALIASES = {
      {"酒", "料酒", "黄酒", "米酒", "花雕"},
      {"油", "食用油", "热油", "热锅凉油", "凉油", "冷油", "底油", "炒油"},
      {"酱油", "生抽", "老抽", "豉油"},
      {"葱", "葱花", "葱段", "小葱", "大葱", "香葱"},
      {"姜", "姜片", "姜丝", "姜末", "生姜", "老姜"},
      {"蒜", "蒜末", "蒜片", "蒜蓉", "大蒜", "蒜粒"},
      {"醋", "香醋", "陈醋", "米醋", "白醋"},
      {"糖", "白糖", "冰糖", "红糖", "白砂糖"},
      {"盐", "食盐", "细盐", "海盐"},
      {"胡椒", "胡椒粉", "白胡椒", "黑胡椒"},
      {"辣椒", "干辣椒", "小米辣", "小米椒", "辣椒面", "辣椒粉"},
      {"淀粉", "生粉", "玉米淀粉", "红薯淀粉", "土豆淀粉", "水淀粉"},
      {"鸡精", "味精", "鸡粉", "松茸鲜"}
  };
  private static final String[] TIP_ACTIONS = {
      "焯水", "去腥", "腌制", "勾芡", "爆香", "收汁", "热锅凉油", "过凉", "拍碎", "切片", "切丝", "控水", "擦干", "开锅", "养锅"
  };

  private static String cleanTipText(String raw) {
    if (raw == null) return "";
    String t = TIP_ZERO_WIDTH.matcher(raw.replace('\u00a0', ' ').replace('\u3000', ' '))
        .replaceAll("").replace("[话题]", "").trim();
    t = TIP_SHARE.matcher(t).replaceAll("").trim();
    t = TIP_HASH_PARENS.matcher(t).replaceAll("").trim();
    t = t.replaceAll("(?:\\s*[#＃][^#＃\\s]+[#＃]?)+$", "").trim();
    return t.replaceAll("\\s+", " ").trim();
  }

  private static String unwrapTipParens(String line) {
    if (line.length() < 3 || line.charAt(0) != '（' || line.charAt(line.length() - 1) != '）') return line;
    int depth = 0;
    for (int i = 0; i < line.length(); i++) {
      char c = line.charAt(i);
      if (c == '（') depth++;
      else if (c == '）') {
        depth--;
        if (depth == 0 && i < line.length() - 1) return line;
      }
    }
    if (depth != 0) return line;
    String inner = line.substring(1, line.length() - 1).trim();
    if (inner.isEmpty() || isTipNoiseLine(inner) || TIP_SHARE.matcher(inner).find()) return line;
    return inner;
  }

  private static boolean isTipNoiseLine(String line) {
    if (line.isEmpty()) return true;
    if (line.matches("(?:[#＃][^#＃\\s]+[#＃]?\\s*)+")) return true;
    if (TIP_WATERMARK.matcher(line.replaceAll("[·•.,，。:：]+", "")).matches()) return true;
    if (TIP_WATERMARK.matcher(line).matches()) return true;
    if (TIP_INTERACT.matcher(line).matches()) return true;
    if (EMOJI_LINE.matcher(line).matches()) return true;
    return false;
  }

  static String tipTitle(String title, String text) {
    String clean = cleanTipText(title).replaceFirst("^[^\\p{IsHan}0-9A-Za-z《【（「]+", "").trim();
    if (!clean.isEmpty() && !TIP_WATERMARK.matcher(clean).matches() && !"图文菜谱".equals(clean))
      return clean;
    if (text != null) {
      for (String raw : text.split("[\\r\\n]+")) {
        String line = cleanTipText(raw);
        if (isTipNoiseLine(line) || line.matches(".*[？?]$")) continue;
        if (line.length() >= 2) return line;
      }
    }
    return clean.isEmpty() ? "" : clean;
  }

  static boolean looksLikeTip(String title, String text) {
    return looksLikeTip(title, text, Collections.emptyList());
  }

  private static boolean hasRecipeSignature(String cleanTitle, String body) {
    int qtyHits = 0, cookHits = 0;
    boolean hasDishTitle = !cleanTitle.isEmpty() && cleanTitle.length() <= 16
        && !TIP_STRONG.matcher(TIP_NEGATED.matcher(cleanTitle).replaceAll("")).find()
        && DISH.matcher(cleanName(cleanTitle)).matches();
    for (String raw : body.split("[\\r\\n]+")) {
      String line = cleanTipText(raw);
      if (line.isEmpty() || isTipNoiseLine(line) || TIP_BULLET.matcher(line).matches()) continue;
      Matcher qm = TIP_INLINE_QTY.matcher(line);
      while (qm.find()) qtyHits++;
      if (TIP_COOK_SEQ.matcher(line).find()) cookHits++;
    }
    return (hasDishTitle && qtyHits >= 2 && cookHits >= 1) || (qtyHits >= 3 && cookHits >= 2);
  }

  static boolean looksLikeTip(String title, String text, List<String> photos) {
    String body = text == null ? "" : text;
    if (!ingredients(body).isEmpty()) return false;
    String cleanTitle = tipTitle(title, "");
    String sanitizedTitle = TIP_NEGATED.matcher(cleanTitle).replaceAll("");
    boolean titleTip = TIP_STRONG.matcher(sanitizedTitle).find();
    if ((dishCount(cleanTitle) > 1 || cleanTitle.contains("合集")) && !titleTip) return false;
    if (hasRecipeSignature(cleanTitle, body)) return false;
    String head = "";
    int bulletCount = 0, groupCount = 0;
    boolean hasPrinciple = false;
    for (String raw : body.split("[\\r\\n]+")) {
      String line = unwrapTipParens(cleanTipText(raw));
      if (isTipNoiseLine(line)) continue;
      if (head.isEmpty() && !END.matcher(stripDecor(line)).matches() && !TIP.matcher(stripDecor(line)).matches()) {
        head = line;
      }
      if (TIP_PRINCIPLE.matcher(line).matches()) hasPrinciple = true;
      if (TIP_BULLET.matcher(line).matches()) bulletCount++;
      else if (TIP_GROUP_HEAD.matcher(line).matches()) groupCount++;
    }
    boolean tagTip = TIP_TAG.matcher(body).find() || TIP_TAG.matcher(title == null ? "" : title).find();
    boolean structTip = bulletCount >= 3 || (hasPrinciple && (groupCount >= 2 || bulletCount >= 2));
    if (titleTip || TIP_STRONG.matcher(TIP_NEGATED.matcher(head).replaceAll("")).find() || tagTip || structTip) return true;
    if (photos != null && !photos.isEmpty()) {
      StringBuilder joined = new StringBuilder();
      for (String p : photos) if (p != null && !p.trim().isEmpty()) joined.append(p).append('\n');
      if (joined.length() > 0 && !ingredients(joined.toString()).isEmpty()) return false;
      String compactBody = cleanTipText(body).replaceAll("\\s+", "");
      if (compactBody.length() < 120) {
        int rules = 0;
        for (String raw : joined.toString().split("[\\r\\n]+")) {
          String line = cleanTipText(raw);
          Matcher m = TIP_ORDINAL.matcher(line);
          if (m.matches()) {
            String[] split = splitTipPoint(m.group(3), true);
            if (!split[0].isEmpty() && !split[1].isEmpty()) rules++;
          }
        }
        if (rules >= 3) return true;
      }
    }
    return false;
  }

  private static final String[][] TIP_CAT_KEYS = {
      {"保鲜", "保鲜|冷藏|冷冻|保存|存放|囤菜|防变质|防发黑|防发芽|回软|解冻|冰冻|密封|冰箱|放多久|能放"},
      {"备菜", "备菜|焯水|焯烫|飞水|去血水|血沫|切配|洗菜|切菜|切丝|切片|切丁|刀工|去腥|腌制|腌肉|清洗|洗净|去皮|去核|泡发|怎么选|怎么挑|挑.{0,3}技巧|食材处理|处理食材|上浆|挂糊|剥壳|刮鳞"},
      {"火候", "火候|油温|大火|小火|中火|焖煮|炖煮|煎炸|炸制|不粘锅|粘锅|糊锅|收汁|开锅|养锅|铁锅|砂锅|蒸多久|煮多久|几成热|热锅凉油"},
      {"调味", "调味|调料|佐料|酱料|料汁|万能汁|放调料|放盐|放糖|放醋|放酱|生抽|老抽|蚝油|料酒|味精|鸡精|盐|糖|醋|香料|五香|八角|桂皮|勾芡|底味|增香|提鲜|解腻"}
  };

  private static int hitCount(String src, String regex) {
    if (src == null || src.isEmpty()) return 0;
    Matcher m = Pattern.compile(regex).matcher(src);
    Set<String> hits = new HashSet<>();
    while (m.find()) hits.add(m.group());
    return hits.size();
  }

  private static String pickTipCat(String src) {
    if (src == null || src.isEmpty()) return null;
    String clean = TIP_NON_SEASONING.matcher(src).replaceAll("");
    String best = null;
    int bestScore = 0;
    for (String[] pair : TIP_CAT_KEYS) {
      int score = hitCount(clean, pair[1]);
      if (score > bestScore) { bestScore = score; best = pair[0]; }
    }
    return best;
  }

  static String tipType(String title, String body) {
    String tCat = pickTipCat(cleanTipText(title));
    if (tCat != null) return tCat;
    String rawBody = body == null ? "" : body;
    StringBuilder struct = new StringBuilder();
    for (String raw : rawBody.split("[\\r\\n]+")) {
      String line = unwrapTipParens(cleanTipText(raw));
      if (TIP_PRINCIPLE.matcher(line).matches() || (!TIP_BULLET.matcher(line).matches() && TIP_GROUP_HEAD.matcher(line).matches())) {
        struct.append(line).append('\n');
      }
      Matcher hm = TIP_HASH_TOKEN.matcher(raw);
      while (hm.find()) struct.append(hm.group(1)).append(' ');
    }
    String sCat = pickTipCat(struct.toString());
    if (sCat != null) return sCat;
    String bCat = pickTipCat(rawBody);
    return bCat == null ? "其他" : bCat;
  }

  private static String[] splitTipPoint(String raw, boolean numbered) {
    String s = raw == null ? "" : raw.trim();
    if (s.isEmpty()) return new String[] {"", ""};
    Matcher sep = TIP_SPLIT_SEP.matcher(s);
    if (sep.matches()) {
      String left = sep.group(1).trim(), right = sep.group(2).trim();
      if (!left.isEmpty() && !right.isEmpty()) return new String[] {left, right};
    }
    if (numbered) {
      Matcher ocr = TIP_OCR_DASH.matcher(s);
      if (ocr.matches()) {
        String left = ocr.group(1).trim(), right = ocr.group(2).trim();
        char rightHead = right.isEmpty() ? 0 : right.charAt(0);
        char leftTail = left.isEmpty() ? 0 : left.charAt(left.length() - 1);
        if (!left.isEmpty() && !right.isEmpty()
            && TIP_MEASURE_HEAD.indexOf(rightHead) < 0
            && TIP_BAD_LEFT_TAIL.indexOf(leftTail) < 0)
          return new String[] {left, right};
      }
    }
    return new String[] {"", s};
  }

  private static int hanCount(String s) {
    int n = 0;
    if (s != null) for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c >= '\u4e00' && c <= '\u9fa5') n++;
    }
    return n;
  }

  private static boolean isTipGarbageLine(String line) {
    if (line.indexOf('|') >= 0 || TIP_GARBAGE_ASCII.matcher(line).find()) return true;
    String compact = line.replaceAll("\\s+", "");
    int han = hanCount(compact);
    return !compact.isEmpty() && (han < 2 || han * 2 < compact.length());
  }

  private static void addTipEntry(List<String[]> out, Set<String> seen, String subj, String det, String imgIdx) {
    String s = subj == null ? "" : subj.trim();
    String d = det == null ? "" : det.trim();
    if (s.isEmpty() && d.isEmpty()) return;
    String key = (s + "\0" + d).replaceAll("[\\s，,。；;！!、:：—–\\-]+", "");
    if (seen.add(key)) out.add(new String[] {s, d, imgIdx});
  }

  private static String formatGroupLines(String line) {
    if (line.indexOf('｜') < 0 && line.indexOf('|') < 0) return line;
    StringBuilder sb = new StringBuilder();
    for (String part : line.split("[｜|]")) {
      String p = part.trim();
      if (p.isEmpty()) continue;
      if (sb.length() > 0) sb.append('\n');
      sb.append(p);
    }
    return sb.length() > 0 ? sb.toString() : line;
  }

  private static void flushBulletEntry(List<String[]> out, Set<String> seen, String subj, String detail, String groupCtx, String imgIdx) {
    String s = subj.trim();
    String d = detail.trim();
    if (s.isEmpty() && d.isEmpty()) return;
    String prefix = groupCtx.isEmpty() ? "" : "【" + groupCtx + "】";
    if (d.isEmpty()) {
      if (s.matches(".*[，,。；;！!].*") || s.length() > 14) addTipEntry(out, seen, "", prefix + s, imgIdx);
      else addTipEntry(out, seen, s, prefix, imgIdx);
    } else {
      addTipEntry(out, seen, s, prefix + d, imgIdx);
    }
  }

  private static void flushTipEntry(List<String[]> out, Set<String> seen, String body, boolean numbered, String imgIdx) {
    String clean = body.trim();
    if (clean.isEmpty() || isTipNoiseLine(clean)) return;
    if (!numbered && clean.matches(".*[？?]$")) return;
    String[] pair = splitTipPoint(clean, numbered);
    if (pair[0].isEmpty() && pair[1].isEmpty()) return;
    if (!numbered && pair[0].isEmpty() && hanCount(pair[1]) < 4) return;
    addTipEntry(out, seen, pair[0], pair[1], imgIdx);
  }

  private static void parseTipSource(String src, String imgIdx, List<String[]> out, Set<String> seen) {
    if (src == null || src.trim().isEmpty()) return;
    StringBuilder cur = new StringBuilder();
    StringBuilder groupLines = new StringBuilder();
    String curGroup = "", curBulletSubj = "", curBulletGroup = "";
    String[] groupFallback = {"", ""};
    boolean curNumbered = false, curBullet = false, groupHasChild = false, hasStructured = false;
    List<String> skippedIntros = new ArrayList<>();
    for (String raw : src.split("[\\r\\n]+")) {
      String cleaned = unwrapTipParens(cleanTipText(raw));
      if (cleaned.isEmpty()) continue;
      for (String piece : TIP_INLINE_ORD.split(cleaned)) {
        String line = TIP_BAD_LEAD_ONE.matcher(piece.trim()).replaceFirst("1$2");
        if (isTipNoiseLine(line)) continue;
        Matcher bm = TIP_BULLET.matcher(line);
        Matcher gm = bm.matches() ? null : TIP_GROUP_HEAD.matcher(line);
        Matcher m = (bm.matches() || gm.matches()) ? null : TIP_ORDINAL.matcher(line);
        if (bm.matches()) {
          if (curBullet) flushBulletEntry(out, seen, curBulletSubj, cur.toString(), curBulletGroup, imgIdx);
          else if (cur.length() > 0) flushTipEntry(out, seen, cur.toString(), curNumbered, imgIdx);
          cur.setLength(0);
          curNumbered = false;
          curBullet = true;
          hasStructured = true;
          if (!curGroup.isEmpty()) groupHasChild = true;
          curBulletGroup = curGroup;
          String bText = bm.group(1).trim();
          String[] pair = splitTipPoint(bText, false);
          if (!pair[0].isEmpty() && !pair[1].isEmpty()) {
            curBulletSubj = pair[0];
            cur.append(pair[1]);
          } else {
            curBulletSubj = bText;
          }
        } else if (gm.matches()) {
          if (curBullet) flushBulletEntry(out, seen, curBulletSubj, cur.toString(), curBulletGroup, imgIdx);
          else if (cur.length() > 0) flushTipEntry(out, seen, cur.toString(), curNumbered, imgIdx);
          cur.setLength(0);
          curBullet = false;
          curNumbered = false;
          if (!curGroup.isEmpty() && !groupHasChild) {
            String gd = groupLines.toString().trim();
            if (!gd.isEmpty()) addTipEntry(out, seen, curGroup, gd, imgIdx);
            else if (!groupFallback[1].isEmpty()) addTipEntry(out, seen, groupFallback[0], groupFallback[1], imgIdx);
            else addTipEntry(out, seen, "", curGroup, imgIdx);
          }
          groupLines.setLength(0);
          groupHasChild = false;
          hasStructured = true;
          String gRaw = gm.group(1).trim().replaceFirst("[：:]+$", "");
          groupFallback = splitTipPoint(gRaw, false);
          curGroup = (!groupFallback[0].isEmpty() && !groupFallback[1].isEmpty())
              ? groupFallback[0] + " · " + groupFallback[1] : gRaw;
        } else if (m.matches()) {
          if (curBullet) flushBulletEntry(out, seen, curBulletSubj, cur.toString(), curBulletGroup, imgIdx);
          else if (cur.length() > 0) flushTipEntry(out, seen, cur.toString(), curNumbered, imgIdx);
          if (!curGroup.isEmpty() && !groupHasChild) {
            String gd = groupLines.toString().trim();
            if (!gd.isEmpty()) addTipEntry(out, seen, curGroup, gd, imgIdx);
            groupLines.setLength(0);
            groupHasChild = true;
          }
          cur.setLength(0);
          curBullet = false;
          curNumbered = true;
          hasStructured = true;
          cur.append(m.group(3).trim());
        } else if (curBullet) {
          if (line.matches(".*[？?]$") && line.length() <= 18) continue;
          if (cur.length() > 0 && line.startsWith("注意")) cur.append('\n');
          cur.append(line);
        } else if (curNumbered) {
          if (line.matches(".*[？?]$") && line.length() <= 18) continue;
          if (TIP_SENT_END.matcher(cur).find() && isTipGarbageLine(line)) continue;
          cur.append(line);
        } else if (!curGroup.isEmpty()) {
          if (line.matches(".*[？?]$")) continue;
          if (groupLines.length() > 0) groupLines.append('\n');
          groupLines.append(formatGroupLines(line));
        } else {
          if (line.matches(".*[？?]$")) continue;
          if (TIP_INTRO.matcher(line).find()) {
            skippedIntros.add(line);
            continue;
          }
          flushTipEntry(out, seen, line, false, imgIdx);
        }
      }
    }
    if (curBullet) flushBulletEntry(out, seen, curBulletSubj, cur.toString(), curBulletGroup, imgIdx);
    else if (cur.length() > 0) flushTipEntry(out, seen, cur.toString(), curNumbered, imgIdx);
    if (!curGroup.isEmpty() && !groupHasChild) {
      String gd = groupLines.toString().trim();
      if (!gd.isEmpty()) addTipEntry(out, seen, curGroup, gd, imgIdx);
      else if (!groupFallback[1].isEmpty()) addTipEntry(out, seen, groupFallback[0], groupFallback[1], imgIdx);
      else addTipEntry(out, seen, "", curGroup, imgIdx);
    }
    if (!hasStructured && out.isEmpty()) {
      for (String intro : skippedIntros) flushTipEntry(out, seen, intro, false, imgIdx);
    }
  }

  static List<String[]> tipPoints(String text, List<String> images, Map<String, String> readings) {
    return tipPoints("", text, images, readings);
  }

  static List<String[]> tipPoints(String title, String text, List<String> images, Map<String, String> readings) {
    List<String[]> out = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    parseTipSource(text, "-1", out, seen);
    if (images != null && readings != null) {
      for (int i = 0; i < images.size(); i++) {
        String img = images.get(i);
        parseTipSource(readings.get(img), String.valueOf(i), out, seen);
      }
    }
    String normTitle = tipTitle(title, text).replaceAll("[\\s，,。；;！!、:：—–\\-《》【】「」]+", "");
    if (!normTitle.isEmpty() && out.size() > 1) {
      List<String[]> kept = new ArrayList<>(out.size());
      for (String[] p : out) {
        String normDetail = p[1].replaceAll("[\\s，,。；;！!、:：—–\\-《》【】「」]+", "");
        if (p[0].isEmpty() && normDetail.equals(normTitle)) continue;
        kept.add(p);
      }
      if (!kept.isEmpty()) return kept;
    }
    return out;
  }

  static String formatTipText(String title, String category, List<String[]> points, String fallbackText, String note) {
    StringBuilder out = new StringBuilder("【").append(title == null ? "" : title.trim()).append("】");
    if (category != null && !category.trim().isEmpty()) out.append("（").append(category.trim()).append("）");
    if (points != null && !points.isEmpty()) {
      out.append("\n\n要点：");
      for (int i = 0; i < points.size(); i++) {
        String[] p = points.get(i);
        String subj = p != null && p.length > 0 && p[0] != null ? p[0].trim() : "";
        String det = p != null && p.length > 1 && p[1] != null ? p[1].trim() : "";
        out.append("\n").append(i + 1).append(". ");
        if (!subj.isEmpty()) out.append(subj).append(det.isEmpty() ? "" : "：" + det);
        else out.append(det);
      }
    } else if (fallbackText != null && !fallbackText.trim().isEmpty()) {
      out.append("\n\n").append(fallbackText.trim().replaceAll("(?:\\r?\\n[ \\t　]*)+", "\n"));
    }
    if (note != null && !note.trim().isEmpty()) out.append("\n\n我的备注：\n").append(note.trim());
    return out.toString();
  }

  private static String tipQueryFor(String term, String query) {
    if ("油".equals(term))
      return query.replaceAll("蚝油|酱油|香油|麻油|辣油|辣椒油|花椒油|藤椒油|葱油|猪油|牛油|黄油|橄榄油|红油|酥油|奶油", "");
    return query;
  }

  private static int tipMatchScore(String subject, String detail, String query) {
    if (!subject.isEmpty()) {
      if (subject.length() == 1 && TIP_SINGLE_OK.indexOf(subject.charAt(0)) < 0) return 0;
      String q = tipQueryFor(subject, query);
      if (q.contains(subject)) return 100 + Math.min(20, subject.length() * 2);
      for (String[] group : TIP_ALIASES) {
        boolean inGroup = false;
        for (String w : group) if (subject.equals(w)) { inGroup = true; break; }
        if (!inGroup) continue;
        for (String w : group) {
          if (w.equals(subject)) continue;
          if (tipQueryFor(w, query).contains(w)) return group[0].equals(subject) ? 90 : 85;
        }
      }
      return 0;
    }
    if (detail.isEmpty()) return 0;
    int best = 0;
    for (String[] group : TIP_ALIASES) {
      for (String w : group) {
        if (w.length() < 2) continue;
        if (detail.contains(w) && tipQueryFor(w, query).contains(w)) best = Math.max(best, 60 + w.length());
      }
    }
    for (String act : TIP_ACTIONS) {
      if (detail.contains(act) && query.contains(act)) best = Math.max(best, 60 + act.length());
    }
    return best;
  }

  static List<String[]> matchTips(Collection<Recipe> book, String queryText, int limit) {
    if (book == null || queryText == null || queryText.trim().isEmpty() || limit <= 0)
      return Collections.emptyList();
    String query = queryText.trim();
    List<Object[]> hits = new ArrayList<>();
    for (Recipe r : book) {
      if (r == null || !r.isTip()) continue;
      String tipName = r.name();
      String dirName = r.dir == null ? "" : r.dir.getName();
      for (String[] pt : r.tipPoints()) {
        if (pt == null || pt.length < 2) continue;
        String subj = pt[0] == null ? "" : pt[0].trim();
        String det = pt[1] == null ? "" : pt[1].trim();
        String imgIdx = pt.length >= 3 && pt[2] != null ? pt[2] : "-1";
        int score = tipMatchScore(subj, det, query);
        if (score > 0) hits.add(new Object[] {score, new String[] {dirName, tipName, subj, det, imgIdx}});
      }
    }
    hits.sort((a, b) -> Integer.compare((Integer) b[0], (Integer) a[0]));
    List<String[]> out = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    for (Object[] h : hits) {
      String[] row = (String[]) h[1];
      String key = row[0] + "\0" + row[2] + "\0" + row[3];
      if (seen.add(key)) {
        out.add(row);
        if (out.size() >= limit) break;
      }
    }
    return out;
  }
}
