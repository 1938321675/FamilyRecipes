# 内置正式模型说明

安装包支持手动发布的正式模型（`recipe-official-manual-v1`）和通过独立验证的正式模型（`recipe-official-v1`），可同时内置上一版供回退。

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
2. **发布为本机正式版**：在正式版卡片（「正式版模型（简洁模式生效）」）点主按钮「将当前模型发布为正式版」，直接读取当前已开启的本机训练版，核对摘要后确认发布（不弹文件选择器，取消无改动）；如需做独立验证，可在卡片「管理」菜单选「选择验证集测试并发布（可选）」。
3. **导出正式包**：在正式版卡片菜单点「导出正式包（供打包）」，导出当前正式版对应的 JSON 文件。
4. **手工复核隐私（必做）**：放置与发布前逐项打开导出文件，确认食材权重、规则（`heading`、`from`、`toHeading`、`to`）不含个人菜谱、备注、账号、令牌、链接或本地路径等敏感信息。
5. **放置文件**：将复核通过的正式包保存为项目根目录 `models/official-model.json`。
6. **递增版本号并打包**：按 `docs/versions.json` 最新版本把 `AndroidManifest.xml` 的 `versionName` 补丁号与 `versionCode` 各加 1，再运行 `build.ps1` 打包（不会自动拉取私库或自动发布）。

## 替换与留存上一版

- 升级正式模型时，先将现有 `models/official-model.json` 改名留存为 `models/official-previous.json`，再放入新版本 `models/official-model.json`。
- 确保新版 `version` 严格大于 `official-previous.json` 的 `version`，否则打包校验会拒绝通过。
- 若无需保留上一版，删除 `models/official-previous.json` 即可。

## 手动发布正式版（主入口，未独立验证）

在学习中心正式版卡片点击「将当前模型发布为正式版」后，应用直接读取正在使用的本机训练版，不弹文件选择器，生成 `recipe-official-manual-v1` 正式包并弹出简短摘要确认（取消无改动）。训练版缺失、已关闭或无可发布策略时明确提示并阻止发布。
- **保护规则**：手动发布未经过独立验证集验证；食材误提仅拦截评分 `≥ 0.99` 的项目并保护明确用量；替换规则仅启用多来源且无冲突的项；技巧规则不自动应用。
- **生效范围**：仅本机简洁模式离线生效，不会网络上传或自动发给家人；家人需经导出、复核隐私、放入 `models/official-model.json` 并随安装包更新。原有导出与回退上一正式版入口保持不变。

## 独立验证集格式与放行门槛（可选）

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
