package cn.family.cookbook;

import android.content.*;
import android.security.keystore.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Base64;
import java.util.function.Consumer;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;

// GitHub App Device Flow 与 Keystore 加密授权存储；不保存 secret / refresh_token，不跟随重定向，无明文降级。
final class GitHubAuth {
  static final String DEVICE_CODE_URL = "https://github.com/login/device/code";
  static final String TOKEN_URL = "https://github.com/login/oauth/access_token";
  static final String VERIFY_URL = "https://github.com/login/device";
  static final String APPS_URL = "https://github.com/settings/applications";
  static final String USER_URL = "https://api.github.com/user";
  private static final String PREFS = "github_auth", KEY_ALIAS = "fr_github_oauth_v1";
  private static final String K_CLIENT = "client_id", K_USER = "account", K_IV = "token_iv", K_CT = "token_ct";
  private static final int MAX_RESP = 64 * 1024, MAX_REPO = 256 * 1024;

  private GitHubAuth() {}
  static final class DeviceCode {
    final String deviceCode, userCode, verifyUri; final int intervalSec; final long expiresAtMs;
    DeviceCode(String d, String u, String v, int i, long e) { deviceCode = d; userCode = u; verifyUri = v; intervalSec = i; expiresAtMs = e; }
  }
  static final class AuthResult { final String token, login; AuthResult(String t, String l) { token = t; login = l; } }
  static final class PollOutcome {
    final String token, error; final boolean pending, slowDown; final int intervalSec;
    PollOutcome(String t, boolean p, boolean s, int i, String e) { token = t; pending = p; slowDown = s; intervalSec = i; error = e; }
  }
  static String cleanClientId(String raw) throws IOException {
    String id = raw == null ? "" : raw.trim();
    if (!id.matches("Iv1\\.[0-9A-Fa-f]{16}|Iv[2-9][0-9A-Za-z]{10,48}"))
      throw new IOException("请填写 GitHub App 公开 Client ID（以 Iv1. 或 Iv2 开头，非 App ID 或密钥）");
    return id;
  }
  static String loadClientId(Context ctx) { return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(K_CLIENT, ""); }
  static void saveClientId(Context ctx, String clientId) throws IOException {
    if (!ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(K_CLIENT, cleanClientId(clientId)).commit())
      throw new IOException("保存 Client ID 失败");
  }
  static void clearBinding(Context ctx) { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(K_USER).remove(K_IV).remove(K_CT).commit(); }
  private static SecretKey secretKey(boolean create) throws Exception {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore"); ks.load(null);
    if (ks.containsAlias(KEY_ALIAS)) return (SecretKey) ks.getKey(KEY_ALIAS, null);
    if (!create) return null;
    KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
    kg.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build());
    return kg.generateKey();
  }
  static void saveEncrypted(Context ctx, String clientId, String login, String token) throws IOException {
    String cleanId = cleanClientId(clientId), cleanTok = LearningCloud.cleanToken(token);
    if (login == null || !login.matches("[A-Za-z0-9-]+")) throw new IOException("账号格式无效");
    byte[] iv, ct;
    try {
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, secretKey(true));
      iv = cipher.getIV(); ct = cipher.doFinal(cleanTok.getBytes(StandardCharsets.UTF_8));
    } catch (Exception e) { throw new IOException("系统安全存储不可用，未保存授权（无明文降级）"); }
    Base64.Encoder enc = Base64.getEncoder();
    if (!ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(K_CLIENT, cleanId).putString(K_USER, login)
        .putString(K_IV, enc.encodeToString(iv)).putString(K_CT, enc.encodeToString(ct)).commit())
      throw new IOException("写入本地加密授权失败");
  }
  static AuthResult loadEncrypted(Context ctx) {
    SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    String user = sp.getString(K_USER, ""), iv = sp.getString(K_IV, ""), ct = sp.getString(K_CT, "");
    if (user.isEmpty() || iv.isEmpty() || ct.isEmpty()) return null;
    if (!user.matches("[A-Za-z0-9-]+")) { clearBinding(ctx); return null; }
    try {
      SecretKey key = secretKey(false); if (key == null) { clearBinding(ctx); return null; }
      Base64.Decoder dec = Base64.getDecoder();
      Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, dec.decode(iv)));
      String tok = LearningCloud.cleanToken(new String(cipher.doFinal(dec.decode(ct)), StandardCharsets.UTF_8));
      return new AuthResult(tok, user);
    } catch (BadPaddingException | IllegalBlockSizeException | java.security.UnrecoverableKeyException
        | KeyPermanentlyInvalidatedException | IllegalArgumentException | IOException e) {
      // 仅在密文损坏（含 AEADBadTagException）、密钥永久失效或内容损坏时清除绑定；瞬时 Keystore/TEE 异常保留凭据。
      clearBinding(ctx); return null;
    } catch (Exception e) { return null; }
  }

  static DeviceCode parseDeviceCode(String json, long nowMs) throws IOException {
    try {
      JSONObject o = new JSONObject(json);
      if (o.has("error")) throw new IOException(mapOAuthError(o.optString("error", "")));
      String dc = o.optString("device_code", "").trim(), uc = o.optString("user_code", "").trim();
      String vu = o.optString("verification_uri", VERIFY_URL).trim();
      if (dc.isEmpty() || uc.isEmpty() || !VERIFY_URL.equals(vu)) throw new IOException("授权服务返回内容无效");
      int interval = Math.max(5, Math.min(60, o.optInt("interval", 5)));
      int expiresIn = Math.max(60, Math.min(1800, o.optInt("expires_in", 900)));
      return new DeviceCode(dc, uc, vu, interval, nowMs + expiresIn * 1000L);
    } catch (JSONException e) { throw new IOException("授权服务响应格式无效"); }
  }

  static PollOutcome parsePollJson(String json, int curInterval) {
    try {
      JSONObject o = new JSONObject(json);
      String tok = o.optString("access_token", "").trim();
      if (!tok.isEmpty()) {
        try { return new PollOutcome(LearningCloud.cleanToken(tok), false, false, curInterval, null); }
        catch (IOException e) { return new PollOutcome(null, false, false, curInterval, "授权令牌格式无效"); }
      }
      String err = o.optString("error", "").trim();
      if ("authorization_pending".equals(err)) return new PollOutcome(null, true, false, curInterval, null);
      if ("slow_down".equals(err)) {
        int next = Math.min(60, Math.max(curInterval + 5, o.optInt("interval", curInterval + 5)));
        return new PollOutcome(null, true, true, next, null);
      }
      return new PollOutcome(null, false, false, curInterval, mapOAuthError(err));
    } catch (JSONException e) { return new PollOutcome(null, false, false, curInterval, "授权响应格式无效"); }
  }

  private static String mapOAuthError(String err) {
    if ("access_denied".equals(err)) return "你已拒绝授权";
    if ("expired_token".equals(err)) return "授权码已过期，请重新发起授权";
    if ("incorrect_client_credentials".equals(err)) return "Client ID 无效，请核对公开 Client ID";
    if ("device_flow_disabled".equals(err)) return "该 GitHub App 未启用设备授权";
    return "授权未完成，请稍后重试";
  }

  static String verifyRepoPermissions(String repoJson) throws IOException {
    LearningCloud.verifyRepo(repoJson);
    try {
      JSONObject perms = new JSONObject(repoJson).optJSONObject("permissions");
      if (perms != null && !perms.optBoolean("pull", false)) throw new IOException("当前账号无目标私有仓库读取权限");
      if (perms != null && !perms.optBoolean("push", false)) throw new IOException("当前账号无目标私有仓库写入权限");
      return perms == null ? "probe" : "ok";
    } catch (JSONException e) { throw new IOException("仓库元数据格式无效"); }
  }

  static String parseUserLogin(String userJson) throws IOException {
    try {
      String login = new JSONObject(userJson).optString("login", "").trim();
      if (!login.matches("[A-Za-z0-9-]+")) throw new IOException("无法识别 GitHub 账号");
      return login;
    } catch (JSONException e) { throw new IOException("账号信息格式无效"); }
  }

  private static String postForm(String urlStr, String form, Consumer<HttpURLConnection> sink) throws IOException {
    if (!DEVICE_CODE_URL.equals(urlStr) && !TOKEN_URL.equals(urlStr)) throw new IOException("拒绝访问非授权地址");
    HttpURLConnection c = (HttpURLConnection) new URL(urlStr).openConnection();
    if (sink != null) sink.accept(c);
    try {
      byte[] body = form.getBytes(StandardCharsets.UTF_8);
      c.setRequestMethod("POST"); c.setInstanceFollowRedirects(false); c.setUseCaches(false);
      c.setConnectTimeout(10000); c.setReadTimeout(20000);
      c.setDoOutput(true); c.setFixedLengthStreamingMode(body.length);
      c.setRequestProperty("Accept", "application/json");
      c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8");
      c.setRequestProperty("User-Agent", "FamilyRecipes/1.0 (Android)");
      try (OutputStream out = c.getOutputStream()) { out.write(body); }
      int code = c.getResponseCode();
      if (code >= 300 && code < 400) throw new IOException("服务器返回重定向，已中止授权");
      if (code != 200 && code != 400) throw new IOException("GitHub 授权服务异常（HTTP " + code + "）");
      InputStream in = code == 200 ? c.getInputStream() : c.getErrorStream();
      if (in == null) throw new IOException("授权服务返回为空");
      return new String(Import.read(in, MAX_RESP), StandardCharsets.UTF_8);
    } finally { if (sink != null) sink.accept(null); c.disconnect(); }
  }

  static DeviceCode requestDeviceCode(String clientId, Consumer<HttpURLConnection> sink) throws IOException {
    String id = cleanClientId(clientId);
    return parseDeviceCode(postForm(DEVICE_CODE_URL, "client_id=" + URLEncoder.encode(id, "UTF-8"), sink), System.currentTimeMillis());
  }

  static PollOutcome pollTokenOnce(String clientId, String deviceCode, int intervalSec, Consumer<HttpURLConnection> sink) throws IOException {
    String form = "client_id=" + URLEncoder.encode(cleanClientId(clientId), "UTF-8")
        + "&device_code=" + URLEncoder.encode(deviceCode, "UTF-8")
        + "&grant_type=urn:ietf:params:oauth:grant-type:device_code";
    return parsePollJson(postForm(TOKEN_URL, form, sink), intervalSec);
  }

  static String verifyBinding(String token, Consumer<HttpURLConnection> sink) throws IOException {
    String clean = LearningCloud.cleanToken(token);
    HttpURLConnection c = (HttpURLConnection) new URL(USER_URL).openConnection();
    if (sink != null) sink.accept(c);
    String userBody;
    try {
      c.setRequestMethod("GET"); c.setInstanceFollowRedirects(false); c.setUseCaches(false);
      c.setConnectTimeout(10000); c.setReadTimeout(20000);
      c.setRequestProperty("Accept", "application/vnd.github+json");
      c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
      c.setRequestProperty("User-Agent", "FamilyRecipes/1.0 (Android)");
      c.setRequestProperty("Authorization", "Bearer " + clean);
      int code = c.getResponseCode();
      if (code >= 300 && code < 400) throw new IOException("服务器返回重定向，已中止授权");
      if (code != 200) throw new IOException(code == 401 ? "授权令牌无效或已过期" : "获取 GitHub 账号失败（HTTP " + code + "）");
      userBody = new String(Import.read(c.getInputStream(), MAX_RESP), StandardCharsets.UTF_8);
    } finally { if (sink != null) sink.accept(null); c.disconnect(); }
    String login = parseUserLogin(userBody);
    LearningCloud.Response repo = LearningCloud.request("GET", "", null, "application/vnd.github+json", clean, MAX_REPO, sink);
    if (repo.code != 200) throw new IOException(LearningCloud.isRateLimited(repo) ? LearningCloud.errorMessage(repo)
        : repo.code == 403 || repo.code == 404 ? "未授权访问目标私有仓库，请确认已安装该 App 并授予 Contents 读写权限"
        : LearningCloud.errorMessage(repo));
    if ("probe".equals(verifyRepoPermissions(repo.body))) {
      LearningCloud.Response probe = LearningCloud.request("GET", "/contents/datasets?ref=" + LearningCloud.BRANCH,
          null, "application/vnd.github+json", clean, MAX_REPO, sink);
      if (probe.code != 200 && probe.code != 404) throw new IOException("未授予目标仓库 Contents 读取权限");
    }
    return login;
  }
}
