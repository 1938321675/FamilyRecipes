// Node 22+：node tools/make-catalog.mjs <HowToCook 根目录> <proj.kitchen 根目录>，版本见 NOTICE。
import { readFileSync, writeFileSync, mkdirSync, readdirSync } from 'node:fs';
import { join, basename, sep } from 'node:path';
import { createHash } from 'node:crypto';

const [cook, kitchen] = process.argv.slice(2);
const how = 'https://github.com/Anduin2017/HowToCook/blob/7263e6ed9a0defd0227151532afbd09a5cffa458/';
const ref = 'https://github.com/chenranj/proj.kitchen/blob/faa89fa8008a87b45c264078a3c960deb5470f05/';
const read = path => readFileSync(path, 'utf8').replaceAll('\r', '');
const index = JSON.parse(read(join(kitchen,'public/api/all-recipes.json')));
const excluded = new Set(`微波葱姜黑鳕鱼 清蒸生蚝 葱烧海参 太阳蛋 微波炉荷包蛋 微波炉蒸蛋 温泉蛋 溏心蛋 美式炒蛋 苏格兰蛋 韩国麻药鸡蛋 意式香肠北非蛋 吐司果酱 提拉米苏 魔芋蛋糕 奥利奥冰淇淋 红柚蛋糕 芋泥雪媚娘 商芝肉 尖叫牛蛙 巴基斯坦牛肉咖喱 桂林十八酿 淄博烧烤 牛排 田螺酿 湘祁米夫鸭 血浆鸭 豉汁蒸白鱔 牛油火锅底料 懒人蛋挞 利提巧卡 印度烤饼 印度焖饭 可乐炒饭 微波炉腊肠煲仔饭 红芸豆拌饭 鲣鱼海苔玉米饭 印度葫芦丸子 微波炉鸡蛋羹 蒸箱鸡蛋羹 鸡蛋花 炒滑蛋 油醋爆蛋 糖醋鲤鱼 香煎翘嘴鱼 完美水煮蛋 微波炉蛋糕 牛奶燕麦 咖啡椰奶冻 戚风蛋糕 无厨师机蜂蜜面包 烤箱版巴斯克芝士蛋糕 胡萝卜甜糕 草莓冰淇淋 速冻汤圆 冬瓜酿肉 冷吃兔 咕噜肉 小炒鸡肝 杀猪菜 澳门湿版免治牛肉饭 猪皮冻 番茄红酱 南派红烧肉 羊排焖面 老妈蹄花 老式锅包肉 虎皮肘子 西红柿牛腩 贵州辣子鸡 黄油鸡 黄瓜炒肉 空气炸锅鸡翅中 朱雀汤 生汆丸子汤 米粥 西红柿鸡蛋汤 陈皮排骨汤 基础牛奶面包 披萨饼皮 汤面 空气炸锅照烧鸡饭 煮锅蒸米饭 韩式拌饭 鲜肉烧卖 鹰嘴豆炸饼 麻油拌面 印度土豆花菜 炒土豆和胡萝卜蒸菜 红烧茄子 炸薯条`.split(' '));

function category(title, group) {
  if (/凉粉|酸辣蕨根粉/.test(title)) return '凉菜';
  if (/汤|羹/.test(title) && !/汤圆|汤面|鸡蛋羹/.test(title)) return '汤';
  if (group === 'staple' || /粥|饭|馍|饺|饼$|面包|通心粉|馄饨|花卷|焖面|半成品意面|三明治|燕麦|凉皮/.test(title)) return '主食';
  if (/无骨鸡爪|姜葱捞鸡|凉拌|皮冻|皮蛋豆腐|雷椒|乾隆白菜|口水鸡|糖拌|拌茶/.test(title)) return '凉菜';
  if (/蒸|鸡蛋羹|豉汁排骨|扣肉|酿肉|桑拿鸡|肉饼炖蛋/.test(title)) return '蒸菜';
  if (/咖喱肥牛|啤酒鸭|酱炖|炖|焖|烩|烧|煲|牛腩|肘子|啤酒|卤|可乐|酱牛肉|煮肉|水煮鱼|蹄花|鸡爪煲|腐乳肉|大盘鸡|煮牛|熬豆角|蚂蚁上树|麻婆|酱排骨/.test(title)) return '烧炖';
  if (/农家一碗香|松仁玉米|瘦肉土豆片|豆豉鲮鱼|榄菜肉末|炒|煸|干锅|回锅肉|小炒|宫保|地三鲜|手撕|酸辣土|鱼香|黑椒|蒜蓉空|蒜蓉西|孜然|香干肉|鳝丝|香锅|虎皮青椒|过油肉|辣子鸡|蚝油三/.test(title)) return '小炒';
  return '其他';
}

// 原文中另列于必备原料、步骤或复杂公式中的条目。! 表示用核对后的整张表替换。
const fixes = {
  芥末黄油罗氏虾: '料酒30g',
  姜炒鸡: '料酒',
  枝竹羊腩煲: '香菜',
  凉皮: '面筋 豆芽 蒜瓣10g 盐 鸡精 生抽 老抽 香油 蚝油 香醋5g',
  炒年糕: '鸡蛋 青菜',
  蒸卤面: '料酒',
  包菜炒鸡蛋粉丝: '干辣椒 生抽15ml 老抽10ml 蚝油10ml',
  宫保鸡丁: '淀粉25g',

  龟苓膏: '!龟苓膏粉25克 冷水120毫升 开水500毫升 白砂糖100克',
  咖喱炒蟹: '生粉',
  烤鱼: '豆芽 生抽5ml 豆瓣酱15-20g 熟花生米 白芝麻 香菜',
  凉拌鸡丝: '料酒',
  奥尔良风味烤鸡腿: '盐5g 豉油调味汁',
  山西过油肉: '料酒 花椒粉 鸡精 醋10ml',
  萝卜炖羊排: '白芷',
  葱烧鸡腿: '花椒',
  豉汁排骨: '白芝麻',
  黄焖鸡: '味精',
  昂刺鱼豆腐汤: '料酒',
  皮蛋瘦肉粥: '生菜',
  中式馅饼: '胡萝卜',
  电饭煲三文鱼炊饭: '金针菇 冬菇',
  西红柿鸡蛋挂面: '青椒',
  皮蛋豆腐: '香菜',
  鸡蛋羹: '生抽 藤椒油',
  蒸水蛋: '温水1.5倍蛋液量',
  椒盐玉米: '食用油',
  茄子炖土豆: '食用油13毫升',

  水煮鱼: '蔬菜300-500g',
  红烧鱼: '鲫鱼1条 姜2-3片 小米椒1-2个 香菜 味精 料酒',
  红烧鱼头: '干辣椒5个 盐7g 生抽15g 料酒15g 鸡精3g 老抽3g 黑胡椒粉2g 陈醋3g 水500ml',
  红烧鲤鱼: '鲤鱼2斤 料酒50ml 陈醋50ml 味极鲜50ml 老抽20ml 蚝油5ml 盐5g',
  水煮玉米: '!玉米1个 水 盐2克 糖',
  煎饺: '食用油 水',
  空气炸锅面包片: '面包片2片',
  烤蛋挞: '蛋挞皮约30只',
  乡村啤酒鸭: '鸭肉半只 红椒1条 料酒20ml 花椒30颗 盐3克 生抽10ml 老抽5ml',
  农家一碗香: '鸡蛋 食用油 红椒',
  台式卤肉饭: '米酒35ml',
  小米辣炒肉: '猪肉200g',
  尖椒炒牛肉: '尖椒 蒜 食用油',
  带把肘子: '猪前肘1个',
  意式烤鸡: '鸡腿肉1-2个',
  新疆大盘鸡: '鸡腿肉1kg 菜椒1个 甜椒1个 花椒 香叶 香果 盐5g 生抽7ml 蚝油10g 料酒100g 水1升',
  蒜苔炒肉末: '蒜苔190g',
  西红柿土豆炖牛肉: '!牛肉500-700g 土豆2-3个 西红柿2-3个 洋葱1个 葱1根 姜4片 料酒35g 盐 番茄酱5-10g 花椒3g 八角1个 香叶2片 油15ml 白糖 生抽15ml 黑胡椒粉2g',
  辣椒炒肉: '油8ml',
  香煎五花肉: '酱油8g 盐1g 味精1g 料酒10g 姜2片 蒜2瓣 豆瓣酱',
  香辣鸡爪煲: '鸡爪1斤 料酒 生抽 老抽 辣椒面 五香粉 鸡精',
  鱼香肉丝: '!里脊肉200g 胡萝卜100g 青椒100g 干木耳5g 生抽10ml 料酒5ml 蛋清1个 淀粉10g 醋15ml 白糖10g 盐 姜20g 葱20g 蒜2瓣 豆瓣酱15g 油 水40ml',
  麻婆豆腐: '!内酯豆腐1盒 咸鸭蛋1枚 五花肉20-30g 大蒜2瓣 生姜2片 小米辣5根 蒜蓉辣酱5g 花椒20颗 食盐3g 酱油10g 食用油10-15ml',
  麻辣香锅: '麻辣香锅调料110克',
  黑椒牛柳: '黑椒腌料',
  半成品意面: '!半成品意大利面1袋 清水50ml',
  速冻水饺: '!速冻水饺1袋 水',
  速冻馄饨: '!速冻馄饨1袋 水 香菜1根 鸡精 胡椒粉 香油',
  紫菜蛋花汤: '!干紫菜10g 鸡蛋2个 盐2克 水',
  意式肉酱面: '洋葱150克',
  日式咖喱饭: '咖喱块115g 米饭',
  日式肥牛丼饭: '米160ml 味淋40g 酱油30g 蚝油20g 糖5g 老抽5g',
  炒意大利面: '番茄酱',
  炒河粉: '肉丝 淀粉 面筋块30g 绿豆芽30g 鸡蛋1个 小葱1根 生抽15ml 老抽10ml',
  炸酱面: '肉末150g 面条250g 配菜35g',
  芝麻烧饼: '!面粉330克 酵母粉3克 白糖3克 温水180克 食用油40克 盐2克 十三香4克 白芝麻',
  热干面: '酱油5ml 肉汤汁30ml',
  电饭煲蒸米饭: '!大米100-200ml 水',
  老友猪肉粉: '米粉250g 剁椒15g 白糖5g',
  蛋炒饭: '!冷饭500ml 鸡蛋1个 火腿2个 黄瓜30g 胡萝卜30g 油12ml 盐4-6g 胡椒粉8g 香葱1颗 生抽10ml',
  螺蛳粉: '袋装螺蛳粉1包',
  酸辣蕨根粉: '!蕨根粉 酱油3份 醋2份 油泼辣子2份 盐 糖 葱 蒜 小米辣',
  陕西油泼面: '面条3-4根 花椒 八角 桂皮 香叶',
  上汤娃娃菜: '葱3g 蒜10g 姜10g 清水300g 蚝油 糖 盐 味精 食用油',
  凉拌油麦菜: '!油麦菜200g 醋15ml 酱油5ml 芝麻酱10ml 香油5ml 糖5g 蚝油10ml 蒜2头',
  地三鲜: '葱5g 蒜15g 姜5g 生抽10ml 糖10g 水80ml 食用油150ml 豆瓣酱',
  榄菜肉末四季豆: '酱油2ml 盐2g 鸡精1g 胡椒粉1g 糖0.5g',
  水油焖蔬菜: '水150ml 盐3g 蚝油3ml 食用油2ml',
  炒茄子: '虾皮半把 食用油',
  白灼菜心: '盐 糖 大蒜4-5瓣 小米辣1-2根',
  素炒豆角: '葱 食用油10-15ml',
  葱煎豆腐: '!白豆腐1块 辣椒半只 葱 盐3g 鸡精1.5g 油9ml',
  蒲烧茄子: '!茄子1个 食用油 蜂蜜20ml 白糖15ml 生抽40ml 老抽10ml 料酒20ml 水100ml',
  西红柿炒鸡蛋: '鸡蛋2个 食用油8ml',
  陕北熬豆角: '香菜碎',
};
const compact = s => s.replace(/[\s`]/g, '');
function foods(title, calc) {
  const result = new Map();
  const lines = calc.split('\n').filter(s => /^\s*(?:[-*+]|\d+\.)\s/.test(s)).map(compact);
  // 参考库仅在同名原文计算条目中能逐字核对时采用，不拼接其他版本的步骤或配料。
  const candidates = index.find(r => r.name === title)?.ingredients ?? [];
  for (let line of lines) {
    line = line.replace(/^([-*+]|\d+\.)/, '').replaceAll('**','').replace(/的?用量为|挽成结|大概|🥛|🍳|🍚|≥/g,'').replace(/[（(](\d+(?:-\d+)?(?:g|ml|瓣|个|片))[）)]$/i,'$1').replace(/[（(][^）)]*[）)]/g,'').replace(/[：:=，,]/g,'');
    line = line.replace(/的?数量|份数\*|共需|喜欢的|拍碎的|可按|正常男子手抓|热干面特有的/g,'').replace(/(牛肉|肉|盐|洋葱|菜椒|酱油|蒜|辣椒|面)量/,'$1').replace('大葱小半','大葱半').replace('面量','面条').replace('耗油','蚝油');
    const match = line.match(/^([一-龥]{1,9}?)(约|大约)?((?:[\d.]+(?:\/\d+)?(?:[a-zA-Z克]*(?:-|~|～|至|到)[\d.]+)?|[一二三四五六七八九十两半])(?:[a-zA-Z]+|毫升|千克|厘米|小片|公斤|茶匙|汤匙|小勺|大勺|小块|小把|[毫斤两克个只颗瓣块根条片把棵勺匙张袋罐段碗粒朵撮滴杯头枚包盒份升支瓶斤扎])|少许|适量|少量|若干|足量)/);
    let name = match?.[1] ?? line.split('*')[0];
    let amount = match?.[3] ?? '适量';
    for (const item of candidates) {
      if (name === item.name && compact(item.amount) === amount) amount = item.amount.trim();
    }
    if (!/^[一-龥]{1,9}$/.test(name) || /其他调料|洋葱大|直径|正常老姜|两个火枪|青椒甜椒|菜椒甜椒|一斤鸡爪|小料|椭圆|根据口味|单人能|如果|^调$|大蒜四|锅(?!调料)|铲|碗|盘子|刀|准备|建议|份量|材料|辅料|可选|总量|需要|配料|工具|烤箱|人数|个人/.test(name)) continue;
    name = name.replace(/^手枪腿(鸡腿)?$/,'鸡腿').replace('培根或其他肉类','培根').replace('玉米粒和青豆总共','玉米粒和青豆').replace('肉沫','肉末').replace(/^面$/,'面条');
    if (name === '肉' && /辣椒炒肉|香干肉丝/.test(title)) name = '猪肉';
    if (title === '热干面') name = name.replace('肉末','熟肉末').replace('碱水面','熟碱水面');
    if (title === '蒸水蛋' && name === '热水') continue;
    if (!result.has(name)) result.set(name, amount);
  }
  if (title === '宫保鸡丁') for (const n of ['莴笋','油泼辣子','生抽酱油','豆瓣酱']) result.delete(n);
  const fix = fixes[title];
  if (fix?.startsWith('!')) result.clear();
  if (fix) for (const token of fix.replace(/^!/, '').split(' ')) {
    const [,name,amount] = token.match(/^(.+?)(约?\d.*|半只|半把|)$/);
    result.set(name, amount || '适量');
  }
  return [...result];
}
function cleanStepText(raw) {
  let s = raw.trim()
    .replace(/手枪腿鸡腿|手枪腿/g, '鸡腿').replace('酱油酱油', '酱油')
    .replace(/用筷子插入西红柿.*直到/, '用开水冲 30 秒，直到').replace('把西红柿的衣服脱光', '剥去西红柿皮').replace('再西红柿大卸八块', '将西红柿切成八块')
    .replace('自然冷却并浸泡一晚上（这样会更入味）', '待完全泄压后开盖，及时分装冷藏入味').replace('泡一晚上', '冷藏浸泡一晚').replace('浸泡在冷水中 3', '在冰箱冷藏室用冷水浸泡 3')
    .replace('加入碱水面', '加入已煮熟的碱水面').replace('萝卜干，肉末', '萝卜干，熟肉末').replace('油需要烧到冒烟', '油烧热即可').replace('油冒出一丝烟', '油热').replace('锅里冒烟', '锅热')
    .replace(/!\[.*?\]\(.*?\)/g, '').replace(/\[(.*?)\]\(.*?\)/g, '$1').replace(/[`_$]|\*\*/g, '')
    .replace(/\*([^*\s][^*]*?)\*/g, '$1')
    .replace(/\\times|\\×/g, '×').replace(/(?<=\d\s*(?:cm|mm|m)?)\s*\\\s*(?=\d|×)/gi, '×').replaceAll('\\', ' ')
    .replace(/份数\s*×|×\s*份数|一键调用|（）、?|封装|开启异步水程：|#2|\bzip\b|×另：|非邪修~|tips:|只是略影响程序员吃饭的效率而已|本程序员认为的灵魂操作/g, '')
    .replace(/，如果不太会切建议先百度.*|腌肉方法也可参考.*|，可以参考学习.*|根据(上面的)?计算公式|计算好的(数量的)?|计算中的对应数量的/g, '')
    .replace('放室温自然解冻 5 小时', '提前放入冰箱冷藏解冻').replace('常温静置至少', '冷藏静置至少').replace('室温(20°C - 25°C)静置腌制', '冷藏腌制')
    .replace('用手将五花肉', '用夹子将五花肉').replace('用钢丝球把皮刷干净', '将猪皮刮洗干净').replace('浸泡一夜', '冷藏浸泡一夜')
    .replace('不确定是否熟了，可以试吃下', '不确定是否熟透时，继续加热至肉丝完全熟透')
    .replace('取花生放入微波炉高火 5 分钟焙干备用', '取熟花生备用').replace('加入酒（料酒、啤酒可以放 30g，朗姆酒味道浓郁放 15g 即可。）', '离火加入 30g 料酒，再加热煮沸。')
    .replaceAll('自来水', '饮用水').replace('不要开盖保温，', '关闭加热，').replace('，静置 1-2 小时', '，冷藏静置 1-2 小时').replace('5g 匙盐', '5g 盐')
    .replace('等待锅热...', '等待油热。').replace('大先热锅到微微冒烟', '先热锅').replace('锅烧热至冒烟', '锅烧热').replace('油温升高至轻微冒烟', '把油烧热')
    .replace(/（刚刚开始冒烟）|（微微冒烟）|（手掌隔大概 10cm，能感觉到热）|芹菜看起来半生不熟、/g, '').replace('油轻微冒烟后', '油热后').replace('烧至微微冒烟', '烧热').replace('冒烟后', '油热后').replace('国内的热油', '锅内的热油')
    .replace('转最小的火继续蒸 4 分钟', '转最小火继续蒸约 4 分钟，确认蛋液完全凝固熟透后出锅').replace('过筛则口感更加', '过筛后口感更细腻')
    .replace('倒入适 300g', '倒入约 300g').replace('加入适 300g', '加入约 300g').replaceAll('耗油', '蚝油').replace('🔥', '火').replace('收汁到下图后', '略收汁后')
    .replace('将其假设为 BoxA，', '').replace(' BoxA ', '第一个簸箕里').replace(' BoxB，', '，').replace(' BoxB ', '第二个簸箕').replace('shaking shaking shaking! - ', '轻轻摇晃，')
    .replace('根据配比，', '按 3:2:2 的比例，').replace('味稍浓，加入准备好的盐', '味偏淡，可酌情加盐').replace('取出即可使用', '取出即可食用')
    .replace(/[\u{1F300}-\u{1FAFF}\u{2600}-\u{27BF}✅❌⭐]/gu, '')
    .replace(/、×|×、/g, '×').replace(/\s{2,}/g, ' ').trim();
  for (let i = 0; i < 4; i++) s = s.replace(/([\u4e00-\u9fa5]) +([\u4e00-\u9fa5])/g, '$1$2');
  s = s.replace(/ +([，。！？；：、）\)\]])/g, '$1').replace(/([（\(\[，。！？；：、]) +/g, '$1').replace(/[,，、]\s*$/, '。').trim();
  return s;
}

const sectionMap = new Map([['原材料准备', '备料'], ['准备原料', '备料'], ['准备食材', '备料'], ['准备工作', '备料'], ['备菜阶段', '备料'], ['炒制阶段', '炒制'], ['烤制过程', '烤制'], ['煎制过程', '煎制'], ['炒制过程', '炒制'], ['最终步骤', '烹制']]);
const shellSkipRe = /^(开始制作|准备|准备食材|原材料准备|准备原料|准备工作|简易版本)$/;
const fillerTailRe = /^(出锅|起锅|完成|盛盘|装盘|装盘即可|享用美食|关火|开吃|关火出锅|关火盛盘|关火装盘|端盘|起锅摆盘|出锅装盘|出锅摆盘|出锅上菜|装盘上桌|成品)[。！!~]*$/;
const dropLineRe = /^吃$|^简易版本$|如图|如上图|如下图|见图|见下图|图片|https|如下所示|搜索鱼头|查看炒糖色|异步任务|拍照|完成啦|椒盐玉米“就做好了/;

function steps(text, tipOut = []) {
  const main = text.replace(/^\s*### 简易版本/, '').split(/保存卤水|稍加复杂但是|虾滑 fork|\n### 简易版本|方法二 - 微波炉/)[0];
  const lines = main.split('\n');
  const out = [];
  let inReheat = false;
  let pendingColon = false;
  const reheatNotes = [];

  for (const rawLine of lines) {
    const trimmed = rawLine.trim();
    if (!trimmed || /^[-]+$/.test(trimmed)) { pendingColon = false; continue; }
    // Markdown 标题转结构化阶段对象
    const hMatch = trimmed.match(/^#{2,6}\s+(.+)$/);
    if (hMatch) {
      pendingColon = false;
      const rawTitle = cleanStepText(hMatch[1]).replace(/[:：]+$/, '');
      if (!rawTitle || dropLineRe.test(rawTitle)) continue;
      if (/冷藏后加热|保存/.test(rawTitle)) { inReheat = true; continue; }
      inReheat = false;
      const title = sectionMap.get(rawTitle) || rawTitle;
      if (out.length === 0 && shellSkipRe.test(rawTitle)) continue;
      out.push({ section: title });
      continue;
    }
    // 引用块与注/注意分流到 tips
    if (/^>/.test(trimmed)) {
      const note = cleanStepText(trimmed.replace(/^>\s*(ps：)?/i, ''));
      if (note && !dropLineRe.test(note)) tipOut.push(note);
      continue;
    }
    const isSubList = /^\s{2,}[-*+]\s+/.test(rawLine);
    const body = cleanStepText(trimmed.replace(/^([-*+]|\d+[.、](?!\d))\s*/, '').replace(/^\d+\.(?!\d)\s*/, ''));
    if (!body || dropLineRe.test(body)) continue;
    if (inReheat) { reheatNotes.push(body); continue; }
    if (/^(?:注|注意|提示|小贴士)[：:]/.test(body)) {
      tipOut.push(body.replace(/^(?:注|注意|提示|小贴士)[：:]\s*/, ''));
      continue;
    }
    // 冒号结尾后的子列表/短调料行合并回前一步
    if ((isSubList || pendingColon) && out.length && typeof out[out.length - 1] === 'string' && (isSubList || body.length <= 16)) {
      out[out.length - 1] = out[out.length - 1].replace(/[：:、，,。]+$/, '：') +
        (out[out.length - 1].endsWith('：') ? body : '、' + body);
      continue;
    }
    pendingColon = /[:：]$/.test(trimmed);
    out.push(body);
  }
  if (reheatNotes.length) tipOut.push('冷藏复热：' + reheatNotes.join('；'));

  // 去除连续阶段与末尾悬空阶段，且若无多阶段则移除孤立开头壳标题
  const clean = [];
  for (const x of out) {
    if (typeof x === 'object' && clean.length && typeof clean[clean.length - 1] === 'object') {
      clean[clean.length - 1] = x;
    } else clean.push(x);
  }
  while (clean.length && typeof clean[clean.length - 1] === 'object') clean.pop();
  const secCount = clean.filter(x => typeof x === 'object').length;
  if (secCount === 1 && typeof clean[0] === 'object' && shellSkipRe.test(clean[0].section)) clean.shift();

  // 合并末尾纯凑数收尾步
  const plainCount = () => clean.filter(x => typeof x === 'string').length;
  while (clean.length >= 2 && plainCount() > 3) {
    const last = clean[clean.length - 1], prev = clean[clean.length - 2];
    if (typeof last === 'string' && typeof prev === 'string' && fillerTailRe.test(last)) {
      const tail = last.replace(/[。！!~]+$/, '');
      const head = prev.replace(/[。！!~；;，,]+$/, '');
      if (!head.includes(tail)) clean[clean.length - 2] = head + '，' + tail.replace(/^完成$/, '即可出锅') + '。';
      clean.pop();
    } else break;
  }
  return clean;
}
// 仅选用已逐条核对的原文附加内容。
const notes = {
  干煎阿根廷红虾: '柠檬可提升虾的口感，但偏酸，可以根据喜好添加，也可以不用',
  水煮鱼: '红油豆瓣酱（辣度）以及盐的用量可根据个人口味调整。',
  白灼虾: '开始不能大火、防止糊底。',
  红烧鲤鱼: '五花肉煸炒的时候会出猪油，相比较于植物油，动物油脂更香。',
  肉蟹煲: '裹淀粉的螃蟹下锅前务必擦干，热油遇水容易飞溅',
  酱炖蟹: '出锅后再撒上一点葱花会更香也更好看',
  阳朔啤酒鱼: '鱼鳞是这道菜的关键特色，一定要保留，煎炸后会变得酥脆可口',
  鳊鱼炖豆腐: '最后出锅时，加入一些切碎的大蒜，味道会更好',
  黄油煎虾: '虾开背才更好入味，不过处理时切记切记小心用刀，新手容易伤到手',
  手抓饼: '可根据个人口味增减配料，建议配料总重控制在 100 克以内。',
  燕麦鸡蛋饼: '煎饼时使用小火，避免燕麦部分煎糊。',
  茶叶蛋: '食盐可根据个人口味选择不加',
  蛋煎糍粑: '放糍粑进去时候注意把糍粑间隔开来，防止粘在一起',
  炸鲜奶: '玉米淀粉容易沉底，倒入锅前必须再次搅匀。',
  烤蛋挞: '操作时 请务必小心烤箱高温 防止烫伤',
  玛格丽特饼干: '如果条件允许可以把蛋黄、低筋面粉等食材过筛，口感会更好。',
  冬瓜桑拿鸡: '冬瓜切薄片铺底更容易蒸熟入味，垫在底下还能吸满鸡汤的鲜味',
  咖喱肥牛: '操作时，需要注意搅拌食材，避免食材调味料不均匀。',
  回锅肉: '回锅肉擦干水是为了避免炒至的时候爆油溅伤',
  意式烤鸡: '烤制时可以将鸡肉淋上蜂蜜或其他烤肉酱提升口感',
  椒盐排条: '也可以用面包糠代替炸糊，但口感差距很大。',
  清蒸鳜鱼: '鳜鱼背部鱼鳍容易伤人，处理时候需要注意，最好用剪刀剪掉',
  烤鸡翅: '可以在腌制鸡翅时加入蜂蜜、酱油、姜蒜粉、五香粉等作为调味料，提升口感和香气',
  煎烤羊排: '炖煮时间不宜过长，羊排过于软烂则在煎制时容易碎裂。',
  瘦肉土豆片: '土豆片焯水注意不宜太久，防止土豆片变软',
  空气炸锅脆皮现腌炸鸡: '蒜粉、红甜椒粉和洋葱粉可以根据个人口味调整用量。',
  糖醋排骨: '炸排骨时可根据实际情况轻撒少量干淀粉于排骨表面，以提升酥脆口感。',
  腐乳肉: '大火收汁时要不断晃动锅体避免粘底',
  芥末罗氏虾: '黄油入锅后不宜炸制太久，融化翻拌均匀即可烹入碗汁',
  蒜苔炒肉末: '选用五花肉薄片是因为切肉简单且不用腌制即可入味',
  蚂蚁上树: '粉丝不建议煮太久，易断且口感变差；若时间过长汤汁应适当减少',
  西红柿土豆炖牛肉: '炖煮时时不时翻动避免糊底',
  豉汁排骨: '豆豉浸泡后稍微剁碎会更入味',
  酱牛肉: '用牙签或者叉子在牛肉表面扎孔可以破坏筋膜，便于入味。',
  青椒酿: '青椒选笔直的比弯的好塞馅料，肉厚的尖椒比薄皮的口感更好',
  麻婆豆腐: '期间一定要注意观察，防止糊锅',
  奶油蘑菇汤: '喜欢浓汤口感可适当增加面粉和淡奶油用量。',
  山药南瓜炖鸡汤: '山药去皮时建议戴手套，可避免手部发痒',
  番茄牛肉蛋花汤: '可以根据口味加入一定的醋或糖来调整口感',
  白萝卜丝清汤: '白萝卜冷水下锅能够更好地煮出萝卜自带的甘甜味，同时挥发掉生萝卜的辛辣气味。',
  羊肉汤: '加入开水时，注意要开大火，使油脂与汤汁更好的融合',
  银耳莲子粥: '当银耳呈现粘稠状态时，需要用勺子及时搅拌，防止银耳糊在锅底',
  黄瓜皮蛋汤: '黄瓜可以根据喜好决定是否去皮',
  滕州菜煎饼: '菜煎饼适合趁热食用；常温放置超过 30 分钟会变软，失去酥脆口感',
  火腿饭团: '沙拉酱的程度可以根据个人口味酌情删减。',
  炒年糕: '辅料的选择可以根据个人选择酌情添加，如加入瘦肉等',
  炒馍: '炒的过程中要注意控制火候，以防炒糊',
  照烧鸡腿饭: '如果使用白砂糖、淀粉组合代替一定让白砂糖和淀粉完全溶解再下锅，否则容易糊锅',
  陕西油泼面: '泼油的油温是成败关键，油温过低辣椒不香，油温过高容易糊',
  韭菜盒子: '制作时可根据个人口味添加豆腐干等配料。',
  凉拌豆腐: '制作凉拌豆腐时，建议选用质地较硬的北豆腐或老豆腐，不易碎裂，口感更佳。',
  清炒花菜: '提前将花菜焯水可以缩短炒制时间，并使花菜更容易熟透。',
  清蒸南瓜: '南瓜的品种不同，甜度和口感会有差异。老南瓜通常更甜更面。',
  皮蛋豆腐: '皮蛋切瓣时刀上可以抹点香油防止粘刀',
  蒜蓉西兰花: '焯水时间不宜超过推荐时长，以免影响西兰花的口感和营养。',
  酸辣土豆丝: '清洗土豆丝淀粉一定要去干净，不然会全黏在一起',
  金针菇日本豆腐煲: '豆腐尽量不要翻炒，容易碎',
  陕北熬豆角: '加入西红柿后开始继续熬制后，需要偶尔翻搅防止糊底',
  龟苓膏: '加热时应避免使用大火，防止结块或糊底。',
};
function tips(title, body, extra = []) {
  const parts = [];
  const push = s => { const t = (s || '').trim().replace(/[。！!]+$/, ''); if (t && !parts.some(p => p.includes(t))) parts.push(t); };
  push(notes[title]);
  for (const e of extra) push(e);
  if (body.includes('高压锅') || body.includes('加压烹饪')) push('按锅具说明控制装量，完全泄压后再开盖');
  if (/豆角|四季豆|毛豆/.test(title)) push('豆类须彻底煮熟，未熟时继续加热');
  return parts.length ? parts.join('。') + '。' : '';
}
const pack = [];
for (const file of readdirSync(join(cook,'dishes'),{recursive:true}).sort()) {
  const group = file.split(sep)[0], title = basename(file,'.md');
  if (!file.endsWith('.md') || ['drink','template','condiment'].includes(group) || excluded.has(title)) continue;
  const path = 'dishes/' + file.split(sep).join('/');
  const [,calc,body] = read(join(cook,path)).split(/## (?:计算|操作|附加内容)/);
  const id = createHash('sha256').update(path).digest('hex').slice(0,24);
  const tipList = [];
  const parsedSteps = steps(body, tipList);
  pack.push({id,title,category:category(title,group),foods:foods(title,calc),steps:parsedSteps,tips:tips(title,body,tipList),url:how+encodeURI(path)});
}
if (pack.length !== 250 || pack.some(r=>!r.foods.length || r.steps.filter(s=>typeof s==='string').length < 3)) throw Error('请核对原文版本及分段');
const out = new URL('../catalog/',import.meta.url);
mkdirSync(out,{recursive:true});
writeFileSync(new URL('recipes.json',out),'[\n'+pack.map(r=>JSON.stringify(r)).join(',\n')+'\n]\n');
writeFileSync(new URL('NOTICE.txt',out),`家常菜离线包 | 文字整理版

原文：HowToCook，Anduin2017 和 HowToCook 贡献者（The Unlicense）。
${how}LICENSE
各菜谱的 url 指向该版本的原文。节选操作步骤，整理配料、用量和分类，删除图片和标记。补充了安全提示，并调整了解冻、腌制和个别操作表述。

结构化食材参考：proj.kitchen，chenranj 和 Open Kitchen Contributors（MIT）。
${ref}public/api/all-recipes.json
${ref}LICENSE

HowToCook — LICENSE\n\n${read(join(cook,'LICENSE')).trim()}\n\nproj.kitchen — LICENSE\n\n${read(join(kitchen,'LICENSE')).trim()}\n`);
console.log(pack.length);
