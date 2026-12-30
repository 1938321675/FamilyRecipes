package cn.family.cookbook;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

public final class CookTimerReceiver extends BroadcastReceiver {
  static final String CHANNEL = "cook_timer", ACTION = "cn.family.cookbook.TIMER_DONE",
      ACTION_OPEN_TIMER = "cn.family.cookbook.OPEN_TIMER",
      EXTRA_PLAN_KEY = "plan_key", EXTRA_DISH_INDEX = "dish_index", EXTRA_STEP_TEXT = "step_text";
  private static final String EXTRA_ID = "id", EXTRA_TITLE = "title", EXTRA_BODY = "body";
  static final int REQ_NOTIFY = 9001;
  private static boolean askedNotify;

  @Override public void onReceive(Context ctx, Intent intent) {
    if ((Main.inForeground && CookAssistant.isTimerVisible()) || intent == null || !ACTION.equals(intent.getAction())) return;
    int id = intent.getIntExtra(EXTRA_ID, 0);
    String title = intent.getStringExtra(EXTRA_TITLE), body = intent.getStringExtra(EXTRA_BODY);
    if (title == null || title.isEmpty()) title = "炖煮计时时间到";
    try {
      NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
      if (nm == null) return;
      NotificationChannel ch = new NotificationChannel(CHANNEL, "炖煮计时提醒", NotificationManager.IMPORTANCE_HIGH);
      ch.enableVibration(true);
      nm.createNotificationChannel(ch);
      Intent open = new Intent(ctx, Main.class).setAction(ACTION_OPEN_TIMER).putExtra(EXTRA_ID, id)
          .putExtra(EXTRA_PLAN_KEY, intent.getStringExtra(EXTRA_PLAN_KEY))
          .putExtra(EXTRA_DISH_INDEX, intent.getIntExtra(EXTRA_DISH_INDEX, -1))
          .putExtra(EXTRA_STEP_TEXT, intent.getStringExtra(EXTRA_STEP_TEXT))
          .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
      PendingIntent pi = PendingIntent.getActivity(ctx, id, open,
          PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      int icon = ctx.getResources().getIdentifier("ic_timer_notify", "drawable", ctx.getPackageName());
      nm.notify(id, new Notification.Builder(ctx, CHANNEL).setSmallIcon(icon != 0 ? icon : ctx.getApplicationInfo().icon)
          .setContentTitle(title).setContentText(body == null ? "" : body).setContentIntent(pi)
          .setAutoCancel(true).setCategory(Notification.CATEGORY_ALARM).build());
    } catch (Exception ignored) {}
  }

  static boolean canScheduleExact(Context ctx) {
    if (Build.VERSION.SDK_INT < 31) return true;
    try { AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE); return am != null && am.canScheduleExactAlarms(); }
    catch (Exception ignored) { return false; }
  }

  static boolean hasNotifyPermission(Context ctx) {
    try {
      if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) return false;
      NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
      return nm == null || nm.areNotificationsEnabled();
    } catch (Exception ignored) { return true; }
  }

  static boolean requestPermissionOnce(Activity act) {
    if (Build.VERSION.SDK_INT < 33 || askedNotify) return false;
    try {
      if (act.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED) return false;
      askedNotify = true; act.requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIFY); return true;
    } catch (Exception ignored) { return false; }
  }

  static void openSettings(Context ctx, boolean notify) {
    try {
      Intent i = notify
          ? new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.getPackageName())
          : Build.VERSION.SDK_INT >= 31
              ? new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.getPackageName()))
              : new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.getPackageName()));
      ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    } catch (Exception ignored) {
      try { ctx.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
          Uri.parse("package:" + ctx.getPackageName())).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored2) {}
    }
  }

  static boolean schedule(Context ctx, int id, long atMs, String title, String body,
      String planKey, int dishIdx, String stepText) {
    if (atMs <= System.currentTimeMillis()) return true;
    try {
      AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
      if (am == null) return false;
      Intent i = new Intent(ctx, CookTimerReceiver.class).setAction(ACTION)
          .putExtra(EXTRA_ID, id).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_BODY, body)
          .putExtra(EXTRA_PLAN_KEY, planKey).putExtra(EXTRA_DISH_INDEX, dishIdx).putExtra(EXTRA_STEP_TEXT, stepText);
      PendingIntent pi = PendingIntent.getBroadcast(ctx, id, i,
          PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
        try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi); return true; }
        catch (SecurityException ignored) {}
      }
      am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi);
      return false;
    } catch (Exception ignored) { return false; }
  }

  static void cancel(Context ctx, int id) {
    try {
      AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
      PendingIntent pi = PendingIntent.getBroadcast(ctx, id, new Intent(ctx, CookTimerReceiver.class).setAction(ACTION),
          PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
      if (am != null && pi != null) { am.cancel(pi); pi.cancel(); }
    } catch (Exception ignored) {}
    try {
      NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
      if (nm != null) nm.cancel(id);
    } catch (Exception ignored) {}
  }
}
