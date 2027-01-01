// Node 22+：node tools/check-catalog.mjs
// 校验内置菜谱 catalog/recipes.json 的结构完整性、阶段分组规范、文本洁净度与核心主料覆盖。
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const target = resolve(process.argv[2] || 'catalog/recipes.json');
const raw = readFileSync(target, 'utf8');
const errors = [];
const err = (title, msg) => errors.push(`[${title}] ${msg}`);

let data;
try {
  data = JSON.parse(raw);
} catch (e) {
  console.error(`JSON 解析失败: ${e.message}`);
  process.exit(1);
}

if (!Array.isArray(data)) {
  console.error('根节点必须是数组');
  process.exit(1);
}
if (data.length !== 250) {
  errors.push(`[全局] 菜谱总数应为 250，实际为 ${data.length}`);
}

const lines = raw.replace(/\r/g, '').trimEnd().split('\n');
if (lines.length !== data.length + 2 || lines[0] !== '[' || lines[lines.length - 1] !== ']') {
  errors.push(`[全局] 文件格式应保持每道菜占一行的紧凑 JSON（共 ${data.length + 2} 行，实际 ${lines.length} 行）`);
}

const seenIds = new Set();
const requiredFields = ['id', 'title', 'category', 'foods', 'steps', 'tips', 'url'];
const shellHeaderRe = /^(原材料准备|最终步骤|开始制作|准备工作|准备原料|准备食材|备菜阶段|炒制阶段|烤制过程|煎制过程|炒制过程|烘烤：?|调味：|煮制|炸制|切花|泡水|裹粉|油炸|装盘|制作饺子皮|拌馅|包饺子|煮饺子|第一次蒸|第二次蒸|盐水调配|芝麻酱调配|烧煮过程|冷藏后加热|蒸煮步骤（二选一）|如何判断已经熟了？?|成品。?|配菜处理|牛肉的预处理|鸡肉的预处理|火腿肠预处理|面的处理|酱料处理|鸡蛋的预处理|食材处理：?|食材预处理：?|排骨焯水：?|翻炒排骨：?|炖煮过程：?|调味与出锅：?|鸡爪处理|去骨|调配腌料|腌制鸡翅|裹粉准备|主料|配料|酱料|烹饪过程|葱姜水制作|猪肉处理|猪肉裹粉|初炸定形状|复炸出成品|方法一 - 平底锅|制作腌料和香碗汁|处理原料|炒熟各种材料|切配准备|烹制过程.*)$/;
const notePrefixRe = /^(注：|注:|注意：|注意:|可选：|可选:|小贴士：|提示：)/;
const branchRe = /^([a-zA-Z][\.、\)]|方法\s*[12一二][：: ]|使用.*(汤锅|电压力锅|高压锅)进行烹饪)|(二选一)/;
const fillerTailRe = /^(出锅|起锅|完成|盛盘|装盘|装盘即可|出锅装盘|出锅摆盘|出锅上菜|享用美食|关火|开吃|关火出锅|关火盛盘|关火装盘|端盘|起锅摆盘|装盘上桌|拌均匀后开吃|起锅开吃|盛出米|成品)[。！!~]*$/;
const emojiRe = /[\u{1F300}-\u{1FAFF}\u{2600}-\u{27BF}✅❌⭐🔥]/u;
const badFormulaRe = /(乘以\s*n|×\s*鱼的条数|份数\s*[×\*]|[×\*]\s*份数|\d+cm\d+cm)/;
const badFragmentRe = /^(\d+(?:\.\d+)?\s*(?:ml|mL|ML|g|克|毫升|两小碗)\s*[\u4e00-\u9fa5]{1,4}|[\u4e00-\u9fa5]{1,4}\s+\d+(?:\.\d+)?\s*(?:ml|mL|ML|g|克|毫升)|中火|小火|大火|小米辣|水两小碗)$/;

// 定点回归防串菜/防漏主料
const mustHaveInSteps = {
  家常日本豆腐: ['豆腐', '回锅', '倒入煎好的日本豆腐'], // 至少命中其一：用下面逻辑细查
  肉蟹煲: ['虾'],
  奶酪培根通心粉: ['培根'],
  炒方便面: ['火腿肠', '面条', '料汁', '鸡蛋'],
  台式卤肉饭: ['红葱头', '大蒜'],
};
const mustNotHaveInSteps = {
  炒河粉: ['凉皮'],
  奶酪培根通心粉: ['加入肉类'],
  炒方便面: ['第一步处理的', '第二步的面', '第三步的调料碗', '第四步的煎鸡蛋'],
  凉皮: ['乘以 n', '出炉'],
  红烧鱼头: ['出炉'],
  土豆炖排骨: ['UI 点缀', '高并发阶段', '酱汁碗（）'],
  肉蛋盖饭: ['安全检查'],
  小酥肉: ['感受倒', '将温加热'],
  葱油桂鱼: ['帖骨血'],
  蒸卤面: ['无情铁手', '整屉'],
  清蒸鳜鱼: ['另起一个过', '用到在表皮', '在倒入生抽'],
  豆角焖面: ['不着急饭锅', '淋如准备好的'],
  玉米排骨汤: ['胡箩卜'],
  菌菇炖乳鸽: ['高压缩'],
  手撕包菜: ['香醋、料酒、鸡精、料酒'],
  英式司康: ['混合物种', '搅拌均接近'],
  白菜猪肉炖粉条: ['浸泡泡'],
  广式萝卜牛腩: ['滚到切块'],
  金针菇汤: ['段段切'],
  简易红烧肉: ['大葱大葱'],
};

let sectionedCount = 0;
let totalSections = 0;

for (const r of data) {
  const t = r.title || '(无标题)';
  for (const k of requiredFields) {
    if (!(k in r)) err(t, `缺少必填字段 ${k}`);
  }
  if (typeof r.id !== 'string' || !/^[a-z0-9]{24}$/.test(r.id)) {
    err(t, `id 格式非法: ${r.id}`);
  } else if (seenIds.has(r.id)) {
    err(t, `id 重复: ${r.id}`);
  } else {
    seenIds.add(r.id);
  }
  if (typeof r.title !== 'string' || !r.title.trim()) err(t, 'title 必须为非空字符串');
  if (typeof r.category !== 'string' || !r.category.trim()) err(t, 'category 必须为非空字符串');
  if (typeof r.tips !== 'string') err(t, 'tips 必须为字符串');
  if (typeof r.url !== 'string' || !r.url.startsWith('https://')) err(t, `url 非法: ${r.url}`);
  if (!Array.isArray(r.foods) || !r.foods.length) {
    err(t, 'foods 必须为非空数组');
  } else {
    for (let i = 0; i < r.foods.length; i++) {
      const f = r.foods[i];
      if (!Array.isArray(f) || f.length !== 2 || typeof f[0] !== 'string' || !f[0].trim() || typeof f[1] !== 'string') {
        err(t, `foods[${i}] 结构非法`);
      }
    }
  }
  if (!Array.isArray(r.steps)) {
    err(t, 'steps 必须是数组');
    continue;
  }

  let plainCount = 0;
  let secCount = 0;
  let prevWasSection = false;
  const plainTexts = [];

  for (let i = 0; i < r.steps.length; i++) {
    const item = r.steps[i];
    const n = i + 1;
    if (typeof item === 'object' && item !== null) {
      const keys = Object.keys(item);
      if (keys.length !== 1 || keys[0] !== 'section' || typeof item.section !== 'string' || !item.section.trim()) {
        err(t, `steps[#${n}] 对象只允许 {"section": "非空阶段名"}，实际: ${JSON.stringify(item)}`);
        continue;
      }
      if (prevWasSection) err(t, `steps[#${n}] 出现连续两个阶段标题: ${item.section}`);
      if (i === r.steps.length - 1) err(t, `steps[#${n}] 末尾出现悬空阶段标题: ${item.section}`);
      if (item.section.length > 10) err(t, `steps[#${n}] 阶段名过长: ${item.section}`);
      prevWasSection = true;
      secCount++;
      continue;
    }
    if (typeof item !== 'string' || !item.trim()) {
      err(t, `steps[#${n}] 必须为非空字符串或 {"section": ...}`);
      continue;
    }
    prevWasSection = false;
    plainCount++;
    plainTexts.push(item);

    const s = item.trim();
    if (shellHeaderRe.test(s)) err(t, `steps[#${n}] 小节标题混入普通步骤: "${s}"`);
    if (badFragmentRe.test(s)) err(t, `steps[#${n}] 纯配料/参数碎片占步: "${s}"`);
    if (/[:：]\s*$/.test(s)) err(t, `steps[#${n}] 以冒号结尾悬空: "${s}"`);
    if (branchRe.test(s)) err(t, `steps[#${n}] 含二选一/多做法分支占步: "${s}"`);
    if (notePrefixRe.test(s)) err(t, `steps[#${n}] 注释/注意/可选独立占步: "${s}"`);
    if (i === r.steps.length - 1 && fillerTailRe.test(s)) err(t, `steps[#${n}] 末尾纯凑数收尾步: "${s}"`);
    if (emojiRe.test(s)) err(t, `steps[#${n}] 含 emoji: "${s}"`);
    if (/、×|×、/.test(s)) err(t, `steps[#${n}] 含异常乘号 "、×" 或 "×、": "${s}"`);
    if (/[,，、]\s*$/.test(s)) err(t, `steps[#${n}] 以逗号/顿号断句结尾: "${s}"`);
    if (/[\u4e00-\u9fa5] +[\u4e00-\u9fa5]/.test(s)) err(t, `steps[#${n}] 含多余中文字间空格: "${s}"`);
    if (badFormulaRe.test(s)) err(t, `steps[#${n}] 含公式变量或尺寸粘连: "${s}"`);
    if ((s.match(/（/g) || []).length !== (s.match(/）/g) || []).length ||
        (s.match(/\(/g) || []).length !== (s.match(/\)/g) || []).length) {
      err(t, `steps[#${n}] 括号不成对: "${s}"`);
    }
    if (s.includes('干饭')) err(t, `steps[#${n}] 含口语"干饭": "${s}"`);
  }

  if (plainCount < 3) err(t, `实际普通步骤少于 3 条（当前 ${plainCount} 条）`);
  if (secCount > 0) {
    sectionedCount++;
    totalSections += secCount;
  }

  const joined = plainTexts.join('\n');
  if (t === '家常日本豆腐' && !/倒入煎好的日本豆腐|放入日本豆腐|日本豆腐回锅/.test(joined)) {
    err(t, '煎好的日本豆腐未见回锅翻炒动作');
  } else if (mustHaveInSteps[t] && t !== '家常日本豆腐') {
    for (const kw of mustHaveInSteps[t]) {
      if (!joined.includes(kw)) err(t, `缺少关键主料/动作 "${kw}"`);
    }
  }
  if (mustNotHaveInSteps[t]) {
    for (const bad of mustNotHaveInSteps[t]) {
      if (joined.includes(bad)) err(t, `仍残留已禁止文案 "${bad}"`);
    }
  }
}

if (errors.length) {
  console.error(`校验失败，共 ${errors.length} 处问题：`);
  for (const e of errors.slice(0, 120)) console.error('  - ' + e);
  if (errors.length > 120) console.error(`  ...（其余 ${errors.length - 120} 处已省略）`);
  process.exit(1);
}

console.log(`校验通过：共 ${data.length} 道内置菜谱，0 错误。`);
console.log(`阶段分组统计：${sectionedCount} 道菜使用 {"section": ...} 分组，共 ${totalSections} 个阶段。`);
