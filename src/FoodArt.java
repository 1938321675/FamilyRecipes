package cn.family.cookbook;

final class FoodArt {
  static int icon(Main m, String food) {
    if (food == null) return 0;
    switch (food.trim()) {
      case "排骨": case "猪排骨": case "猪肋排": case "肋排": case "小排":
        return drawable(m, "food_ribs");
      case "里脊肉": case "里脊": case "猪里脊肉": case "猪里脊":
        return drawable(m, "food_loin");
      case "鸡蛋": case "土鸡蛋": case "鸡蛋液": case "蛋液":
        return drawable(m, "food_egg");
      case "苦瓜": case "凉瓜":
        return drawable(m, "food_bitter_melon");
      case "包菜": case "卷心菜": case "圆白菜": case "洋白菜": case "甘蓝": case "莲花白":
        return drawable(m, "food_cabbage");
      case "玉米": case "甜玉米": case "玉米棒": case "糯玉米": case "苞米":
        return drawable(m, "food_corn");
      case "胡萝卜": case "胡罗卜": case "红萝卜":
        return drawable(m, "food_carrot");
      case "大葱": case "葱": case "葱白": case "葱段": case "葱花": case "小葱":
        return drawable(m, "food_scallion");
      case "生姜": case "姜": case "老姜": case "姜片": case "姜丝": case "姜末":
        return drawable(m, "food_ginger");
      case "大蒜": case "蒜": case "蒜头": case "蒜瓣": case "蒜末": case "蒜片": case "蒜蓉": case "蒜粒":
        return drawable(m, "food_garlic");
      case "干辣椒": case "干红辣椒": case "干辣椒段": case "辣椒干":
        return drawable(m, "food_chili");
      case "花椒": case "花椒粒": case "红花椒": case "干花椒":
        return drawable(m, "food_peppercorn");
      case "土豆": case "马铃薯": case "洋芋": case "土豆块": case "土豆丝": case "土豆片":
        return drawable(m, "food_potato");
      case "番茄": case "西红柿": case "圣女果": case "番茄丁":
        return drawable(m, "food_tomato");
      case "牛肉": case "肥牛": case "牛腩": case "牛里脊": case "牛肉片": case "牛肉丝":
        return drawable(m, "food_beef");
      case "鸡肉": case "鸡腿": case "鸡腿肉": case "鸡翅": case "鸡翅中": case "鸡胸肉": case "三黄鸡": case "土鸡": case "鸡块":
        return drawable(m, "food_chicken");
      case "大虾": case "鲜虾": case "虾": case "虾仁": case "鲜虾仁": case "基围虾": case "对虾": case "明虾": case "小龙虾":
        return drawable(m, "food_shrimp");
      case "豆腐": case "老豆腐": case "嫩豆腐": case "北豆腐": case "南豆腐": case "水豆腐": case "冻豆腐":
        return drawable(m, "food_tofu");
      case "青椒": case "红椒": case "彩椒": case "甜椒": case "青红椒": case "青红辣椒": case "尖椒": case "线椒": case "杭椒": case "小米椒": case "小米辣": case "朝天椒": case "辣椒":
        return drawable(m, "food_pepper");
      case "香菇": case "鲜香菇": case "干香菇": case "金针菇": case "平菇": case "白玉菇": case "蟹味菇": case "杏鲍菇": case "口蘑": case "菌菇": case "蘑菇":
        return drawable(m, "food_mushroom");
      case "鱼": case "罗非鱼": case "黑鱼": case "黑鱼片": case "鱼片": case "草鱼": case "鲈鱼": case "鲫鱼": case "带鱼": case "黄花鱼":
        return drawable(m, "food_fish");
      case "鱿鱼": case "鱿鱼条": case "鱿鱼圈": case "鱿鱼丁": case "鱿鱼须": case "墨鱼":
        return drawable(m, "food_squid");
      default: return 0;
    }
  }

  static int banner(Main m) {
    return drawable(m, "food_banner");
  }

  private static int drawable(Main m, String name) {
    return m.getResources().getIdentifier(name, "drawable", m.getPackageName());
  }
}
