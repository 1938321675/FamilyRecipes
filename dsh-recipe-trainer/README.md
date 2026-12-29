# 家常菜谱训练

1. 电脑端 DeepSeek Harness → 插件 → 添加插件，选择本地 `dsh-recipe-trainer` 文件夹。打开会话，在输入框下方点「菜谱训练」。
2. **离线导入**：点「选择训练 ZIP」，选择手机导出的家常菜谱训练包（v1 / v2）。浏览器本地处理，跳过原图，不上传。单份 JSON 上限 4 MiB，合计解压 32 MiB。
3. **GitHub App 设备授权（推荐）**：仅限本机受信会话发起，由插件主机侧直连 `github.com` 设备授权端点，避免跨域限制。首次输入公开 **Client ID**（`Iv1.` 或 `Iv23` 前缀，**不是**纯数字 App ID，记忆在浏览器本地且可随时更换），点击「开始设备授权」后复制短码并打开 `https://github.com/login/device` 完成确认。授权令牌经校验 `/user` 与私有仓库 `1938321675/FamilyRecipes-Learning` 后持久化到 DSH 凭据存储（`ctx.credentials`），**不会返回浏览器、配置或日志**。
4. **绑定管理与失效处理**：界面显示绑定账号、公开 Client ID 及状态，支持「换绑」（新授权校验通过后才覆盖旧凭据）与「解除本机授权」（删除本机凭据记录；如需彻底撤销授权，请前往 GitHub → Settings → Applications → Authorized GitHub Apps 手动撤销）。若授权返回 401 失效，界面会标记失效并提示重新授权；403/网络错误不会误删绑定。
5. **一键拉取与确认发布**：已绑定且有效时，「从 GitHub 拉取」和发布确认框默认直接走绑定账号，无需粘贴令牌。仍保留独立的「手动令牌」模式（拉取用细粒度只读令牌，发布用细粒度读写令牌；仅存内存，关闭即清空）。目标固定为 `1938321675/FamilyRecipes-Learning`（`main`）：拉取 `datasets/<32位小写hex>.zip`（单包 ≤ 12 MiB，总计 ≤ 64 MiB，最多 32 包）；发布前**保留确认摘要**，仅在点击「确认发布」后写入 `models/latest.json`（UTF-8 ≤ 4 MiB，校验私库、旧 `sha` 与版本号不倒退，首发不带 `sha`）。本地导入结果不可发布。
6. **合并、学习与对比**：云端按 `sourceId`（64 位小写 hex）合并多设备同来源并重编来源号，`tips/` 独立读取不混入食材；独立学习步骤与技巧精确替换规则并展示来源隔离验证。支持选择上一版 `recipe-model-v1` JSON 对比差异，单独下载 `recipe-food-v1.json` 或统一包 `recipe-model-v1.json`。

### 注册与配置 GitHub App
1. 打开 GitHub → Settings → Developer settings → GitHub Apps → **New GitHub App**。
2. 填写应用名称与 Homepage URL；**取消勾选 Webhook Active**（不需要回调服务或 Client Secret）。
3. **勾选 Enable Device Flow**（允许无密钥设备授权）。
4. Repository permissions 中仅将 **Contents** 设为 **Read and write**，其余权限保持默认 No access。
5. 创建后在 App 详情页复制 **Client ID**（`Iv1.` 或 `Iv23` 开头，勿复制纯数字 App ID 或生成 Client Secret）。
6. 在 **Install App** 中仅选择 **Only select repositories**，勾选私有仓库 `1938321675/FamilyRecipes-Learning` 并安装。

### 回退与开发
- 每次发布均为单文件覆盖提交，Git 提交历史完整保留旧版本；可在仓库历史中定位上一版 `models/latest.json` 恢复或重新提交更高版本号，或直接在手机端回退上一版模型。
- 手机端继续支持独立授权与上传 `datasets/<32位小写hex>.zip`、拉取 `models/latest.json`。
- 客户端已打包。开发时更新训练器后，在本目录执行 `node build.mjs` 同步客户端。
