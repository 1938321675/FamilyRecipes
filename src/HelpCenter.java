package cn.family.cookbook;

import android.view.View;
import android.widget.LinearLayout;

final class HelpCenter {
  static void open(Main a, Runnable settings, Runnable replay, Runnable today, Runnable learning, Runnable backup) {
    a.screen(settings);
    a.bar("帮助与指引", settings);
    LinearLayout list = a.page;
    View scroll = (View) list.getParent();
    // 复用目录视图，返回时保留阅读位置。
    Runnable contents = () -> {
      a.page = list;
      a.show(scroll, settings);
    };
    a.action(list, "重播新手指引", true, replay);
    if (a.simple) {
      group(a, "日常使用");
      topic(a, contents, "怎样添加菜谱？", "导入菜谱", a::addPage,
          "点「导入」，粘贴公开链接或文字、选择图片，或手动输入菜名和做法。也可以从其他应用分享过来。",
          "图片在本机识别，请对照原图核对用量和时间。点菜谱右上角的编辑图标可补充正文。");
      topic(a, contents, "怎样查找和收藏？", "查看菜谱", a::home,
          "在搜索框下横滑选择分类，或点「♡收藏」只看收藏。可以同时搜索菜名或食材，点「清除筛选」查看全部。",
          "点图片右上角的爱心收藏，再点一次取消。导入时自动分类，也可以在编辑的「基本信息」中手选。");
      topic(a, contents, "怎样修改食材和做法？", "查看菜谱", a::home,
          "打开菜谱点编辑，选择「食材」或「做法」。合集先打开其中一道菜再编辑，只修改这道菜。",
          "点文字改名称、用量或步骤。点「添加」补充内容，用箭头调序，点 × 删除。修改步骤时点「设置计时」，时长会写入做法。",
          "点顶部「保存」后，买菜和做菜会使用新内容。点「取消」并放弃可保留原内容。");
      topic(a, contents, "怎样选菜和买菜？", "查看已选", today,
          "首页顶部切换「午餐」或「晚餐」，点「今天吃」选菜，只加入当前餐次。",
          "点「买菜」可切换「一起买 / 午餐 / 晚餐」，并按肉蛋、蔬菜、调料等分类勾选已买或撤销。",
          "点「添加食材」补充。点「分享未买」发给家人，家人复制后点「接收清单」。");
      topic(a, contents, "怎样跟着做菜？", "去选菜", a::home,
          "打开一道菜点「开始做菜」，或选好菜后点底部「做菜」。两餐都有菜时会先让你选午餐或晚餐。",
          "按步骤操作，需要时点计时按钮。完成当前步骤后继续下一步，午餐做完不影响晚餐。");
      topic(a, contents, "怎样备份和恢复？", "备份与恢复", backup,
          "导出全部菜谱后，把备份文件保存到安全的位置。换手机后选择备份文件恢复。切换模式不会删除菜谱。");
      return;
    }
    group(a, "基础使用");
    topic(a, contents, "导入第一道菜", "去收录菜谱", a::addPage,
        "在小红书或抖音复制公开内容的分享链接。回到首页，点右上角「＋」，选择「菜谱」。",
        "粘贴分享内容，点「识别链接并导入」。图文识别成功后自动保存，视频需要预览后点「保存」。",
        "手边只有照片或笔记？也可以选「从相册选择」或「手动新建」。");
    topic(a, contents, "查找和收藏菜谱", "去首页查找", a::home,
        "在首页切到「菜谱」，输入菜名或食材。多个关键词用空格隔开，例如「番茄 鸡蛋」。",
        "点菜谱上的爱心收藏。点首页顶部的爱心只看收藏，再点一次查看全部。");
    topic(a, contents, "安排今日菜单", "查看今日菜单", today,
        "首页顶栏切换「午餐」或「晚餐」，点「+」只加入当前餐次。点底部「今日」可切「全天 / 午餐 / 晚餐」。",
        "同道菜在午餐和晚餐可分别调整人数，互不影响。点菜品右侧「⋯」可移至或复制到另一餐。");
    topic(a, contents, "按清单买菜", "去今日菜单看买菜清单", today,
        "点底部「买菜」可切换「一起买 / 午餐 / 晚餐」。同食材会自动合并数量，单餐勾选后一起买只剩缺口。",
        "点一下食材标为已买。点错时，切到「已买」再点一下即可撤销。",
        "长按食材查看分餐分菜用量。还需要别的东西，点「添加食材」补上。");
    topic(a, contents, "跟着步骤做菜", "去今日菜单开始做饭", today,
        "在「今日」点某餐的「开始做饭」，或点底部「做菜」。两餐都有菜时会先选午餐或晚餐，进度与计时互不影响。",
        "按提示操作，做好后点「完成，下一步」。有计时按钮时，点「开始计时」，再根据实际火候确认是否完成。");

    group(a, "进阶使用");
    topic(a, contents, "从剪贴板收录", "打开设置", settings,
        "偶尔用一次：复制文字，点首页「＋」，再点「从剪贴板导入文字菜谱或技巧」。按钮名称会随收录类型变化。",
        "经常复制链接：在设置开启「自动识别剪贴板菜谱」。打开或切回首页、设置时，应用会读取剪贴板文字。",
        "自动识别到小红书或抖音分享链接后会联网解析，预览确认后才保存。");
    topic(a, contents, "设置视频导入", "打开视频导入设置", a::videoSettings,
        "想节省流量，可选「仅在 Wi-Fi 下下载视频」。想在应用内回看，可选「保留原视频」。",
        "按需开启「提取步骤截图」和「离线识别画面字幕」。导入后核对用量和步骤，再点「保存」。");
    topic(a, contents, "从合集中选一道菜", "去首页找合集", a::home,
        "打开「合集目录」，点菜名进入单道菜的详情。如果菜名旁标有图号，点菜名看原图，点右侧「详情」进入菜品详情。",
        "可以单独收藏或加入今日。要改这道菜的食材和步骤，也从这里点「编辑」。标题、正文和配图由整篇合集共用。");
    topic(a, contents, "收录做饭技巧", "去收录技巧", a::addPage,
        "在收录页选「做饭技巧」，粘贴链接或导入剪贴板文字。",
        "回到首页切到「技巧」，按标题、调料或关键词搜索。菜谱详情有匹配内容时，也能看到「相关做饭技巧」。");
    topic(a, contents, "在学习中心查看纠错", "打开学习中心", learning,
        "编辑时开启顶部「学习」，修改食材或步骤并保存。到「学习中心」点一条记录，查看具体改动。",
        "记录有误时点「撤销学习」，确认移除样本。菜谱修改和已采纳的结果都会保留。");
    topic(a, contents, "备份与恢复菜谱", "打开备份与恢复", backup,
        "点「导出全部菜谱」，生成包含图片、收藏和保留的本地视频等内容的备份文件。建议在手机以外再存一份。",
        "在「本机备份文件」中点「恢复」，核对新增和已有的数量。两者都有时，选「仅导入新增」可保留本机已有版本。",
        "选择覆盖会替换本机的重复菜谱。想保留当前内容，可先取消并导出一份备份。");

    group(a, "常见问题");
    topic(a, contents, "分享链接导入失败怎么办？", "重新收录", a::addPage,
        "检查网络和链接是否完整，确认原内容仍可公开访问。视频下载受限时，检查「视频导入设置」是否要求 Wi-Fi。",
        "可从原应用重新复制分享链接。仍无法导入时，选「手动新建」填写正文，或选「从相册选择」添加图片。");
    topic(a, contents, "食材或用量识别错了怎么办？", "去首页找菜谱", a::home,
        "进入单道菜的详情，点「编辑」，切到「食材」。合集需要先打开其中的具体菜品。",
        "点食材文字修改名称或用量，按菜谱原人数填写。核对后保存。只想临时补买一项，也可以直接在买菜清单添加食材。");
    topic(a, contents, "换手机怎么带走菜谱？", "打开备份与恢复", backup,
        "旧手机点「导出全部菜谱」，在本机备份列表点「分享」，把生成的 .zip 文件传到新手机。",
        "新手机打开「设置」里的「备份与恢复」，点「从其他位置选择备份文件」，选中收到的 .zip 文件，核对后导入。",
        "在新手机确认菜谱和配图都能打开后，再清理旧手机。");
  }

  private static void group(Main a, String title) {
    a.gap(a.page, 18);
    a.label(a.page, title, 19, a.theme.accent);
    a.gap(a.page, 10);
  }

  private static void topic(Main a, Runnable contents, String title, String button, Runnable go, String... steps) {
    LinearLayout row = a.box(a.page, true);
    row.setBackground(a.theme.ripple(a.theme.surface, a.dp(14), 0, 0));
    a.pad(row, 14, 12);
    a.grow(a.label(row, title, 16, a.theme.ink));
    a.label(row, "›", 19, a.theme.accent);
    row.setContentDescription(title);
    row.setOnClickListener(v -> {
      a.screen(contents);
      a.bar("帮助与指引", contents);
      a.label(a.page, title, 22, a.theme.ink);
      a.gap(a.page, 16);
      for (String step : steps) a.label(a.card(a.page), step, 16, a.theme.ink);
      a.gap(a.page, 8);
      a.action(a.page, button, true, go);
    });
    a.gap(a.page, 6);
  }
}
