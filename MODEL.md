# 内置正式模型说明

本仓库打包支持自动内置人工选定并已导出为正式格式（`recipe-official-v1`）的模型包，以及可选的上一版正式包。**请勿直接把训练包（`recipe-model-v1`）或旧版食材模型（`recipe-food-v1`）放入 `models/`，否则构建会拒绝打包。**

## 文件位置与 Git 忽略

- 当前正式模型：`models/official-model.json`（打包后复制到 APK `assets/official-model.json`）
- 上一版正式模型（可选）：`models/official-previous.json`（打包后复制到 APK `assets/official-previous.json`）
- `.gitignore` 已忽略 `models/` 目录，防止模型文件误提交到仓库。

打包脚本 `build.ps1` 的行为：
- 两个文件都不存在时，正常执行无模型构建。
- 只有 `models/official-previous.json` 而缺少 `models/official-model.json` 时，拒绝打包。
- 存在正式模型时，复用 `json-20240303.jar` 调用 `tools/CheckOfficial.java`（底层调用 `OfficialModel.parse` 与 `model.usable()`）校验文件非空、不超过 4 MB、严格 UTF-8、无尾随字符、正式包结构及至少含有一项已放行有效策略；同时存在上一版时额外要求 `official-previous.json` 的 `version` 严格小于 `official-model.json`。校验不通过时拒绝打包。

## 导出、评测、复核与放置流程

1. **进入训练版准备模型**：在应用内切到「完整模式 → 学习中心」，在训练版卡片导入训练模型包（`recipe-model-v1` / `recipe-food-v1`），或执行本机训练。
2. **用独立验证集测试并发布**：在正式版卡片（「正式版模型（简洁模式生效）」）点「选择验证集测试 / 发布」（也可在卡片菜单查看「验证集格式示例」），选择外部独立标注的验证集 JSON；确认同集对比结果后点「发布为本机正式版」。
3. **导出正式包**：在正式版卡片菜单点「导出正式包（供打包）」，导出 `recipe-official-v1` 格式 JSON。
4. **手工复核隐私（必做）**：放置与发布前逐项打开导出文件，确认食材权重、规则（`heading`、`from`、`toHeading`、`to`）不含个人菜谱、备注、账号、令牌、链接或本地路径等敏感信息。
5. **放置文件**：将复核通过的正式包保存为项目根目录 `models/official-model.json`。
6. **递增版本号并打包**：按 `docs/versions.json` 最新版本把 `AndroidManifest.xml` 的 `versionName` 补丁号与 `versionCode` 各加 1，再运行 `build.ps1` 打包（不会自动拉取私库或自动发布）。

## 替换与留存上一版

- 升级正式模型时，先将现有 `models/official-model.json` 改名留存为 `models/official-previous.json`，再放入新版本 `models/official-model.json`。
- 确保新版 `version` 严格大于 `official-previous.json` 的 `version`，否则打包校验会拒绝通过。
- 若无需保留上一版，删除 `models/official-previous.json` 即可。

## 独立验证集格式与放行门槛

验证集格式为 `recipe-eval-v1`，须声明 `independent: true`，`items` 为 1..5000 条。以下仅为格式示例，实际评测须由人工从独立于训练的菜谱留出，不得复用训练样本或直接使用示例：

```json
{
  "format": "recipe-eval-v1",
  "independent": true,
  "items": [
    {"kind": "food_label", "name": "点击关注", "bad": true},
    {"kind": "food_label", "name": "五花肉", "bad": false},
    {"kind": "food_label", "name": "番茄", "bad": false},
    {"kind": "food_label", "name": "鸡蛋", "bad": false},
    {"kind": "food_label", "name": "土豆", "bad": false},
    {"kind": "food_label", "name": "大蒜", "bad": false},
    {"kind": "food_replace", "from": "生抽酱", "to": "生抽"},
    {"kind": "food_replace", "from": "老豆腐", "to": "老豆腐"},
    {"kind": "step_replace", "heading": "腌制", "from": "翻少均匀", "to": "翻拌均匀"},
    {"kind": "step_replace", "heading": "炒制", "from": "翻炒均匀", "to": "翻炒均匀"}
  ]
}
```

字段说明：
- `food_label`：`bad: true` 为确系误提，`bad: false` 为真食材（`name` 不可重复）。
- `food_replace` / `step_replace`：不得包含用量、时间或火候；`to == from` 表示不应替换的保护项。

放行门槛与安全规则：
- **食材误提模型（`food`）**：判定阈值 `≥ 0.95`（训练版为 `≥ 0.80`），命中覆盖 `≥ 5`、精度 `≥ 95%`，且验证集至少包含 **5 个真食材保护样本**（`food_label` 且 `bad: false`）。未通过时不得导出食材模型权重。
- **替换规则（`foodRule` / `stepRule`）**：候选规则须独立来源 `≥ 2` 且无冲突；同类验证命中 `≥ 2`、精度 `100%`。**只有直接命中正确且同类通过的替换规则才放行**（`active: true`）。
- **技巧规则（`tip`）**：不得自动放行（`active: false`），简洁模式不自动应用，需人工审核。
- **空策略拦截**：打包时要求正式包 `model.usable()` 为 `true`（至少存在一项已放行有效策略），防止空策略替换有效版本。
