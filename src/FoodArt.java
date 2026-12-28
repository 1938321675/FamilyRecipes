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
