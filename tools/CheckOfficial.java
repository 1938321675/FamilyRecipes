package cn.family.cookbook;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.json.JSONObject;
import org.json.JSONTokener;

/** 打包期校验内置正式模型及可选上一版模型包。 */
public final class CheckOfficial {
  private static OfficialModel load(String path) throws Exception {
    Path p = Paths.get(path);
    if (!Files.isRegularFile(p)) throw new IllegalArgumentException("不是有效文件：" + path);
    long size = Files.size(p);
    if (size <= 0 || size > FoodModel.MAX_PKG) throw new IllegalArgumentException("文件为空或超过 4 MB：" + path);
    String text;
    try {
      text = StandardCharsets.UTF_8.newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(Files.readAllBytes(p))).toString();
    } catch (CharacterCodingException e) {
      throw new IllegalArgumentException("不是有效的 UTF-8 文本：" + path);
    }
    JSONTokener tok = new JSONTokener(text);
    JSONObject pkg = new JSONObject(tok);
    if (tok.nextClean() != 0) throw new IllegalArgumentException("JSON 末尾存在多余内容：" + path);
    OfficialModel model = OfficialModel.parse(pkg);
    if (!model.usable()) {
      throw new IllegalArgumentException("正式模型包不包含已放行的有效策略：" + path);
    }
    return model;
  }

  public static void main(String[] args) {
    if (args.length < 1 || args.length > 2) {
      System.err.println("用法：CheckOfficial <official-model.json> [official-previous.json]");
      System.exit(1);
    }
    try {
      OfficialModel cur = load(args[0]);
      if (args.length == 2) {
        OfficialModel prev = load(args[1]);
        if (prev.version >= cur.version) {
          throw new IllegalArgumentException(
              "版本顺序错误：official-previous.json (" + prev.version
                  + ") 必须小于 official-model.json (" + cur.version + ")");
        }
        System.out.println("OFFICIAL MODEL OK: current=" + cur.version + " previous=" + prev.version);
      } else {
        System.out.println("OFFICIAL MODEL OK: current=" + cur.version);
      }
    } catch (Exception | StackOverflowError e) {
      String msg = e.getMessage();
      System.err.println("OFFICIAL MODEL INVALID: " + (msg == null || msg.trim().isEmpty() ? e.toString() : msg));
      System.exit(1);
    }
  }
}
