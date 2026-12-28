package cn.family.cookbook;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;

public final class CookTimerReceiver extends BroadcastReceiver {
  static final String CHANNEL = "cook_timer", ACTION = "cn.family.cookbook.TIMER_DONE";
  private static final String EXTRA_ID = "id", EXTRA_TITLE = "title", EXTRA_BODY = "body";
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
      Intent open = new Intent(ctx, Main.class).addFlags(
          Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
      PendingIntent pi = PendingIntent.getActivity(ctx, id, open,
          PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      nm.notify(id, new Notification.Builder(ctx, CHANNEL).setSmallIcon(ctx.getApplicationInfo().icon)
          .setContentTitle(title).setContentText(body == null ? "" : body).setContentIntent(pi)
          .setAutoCancel(true).setCategory(Notification.CATEGORY_ALARM).build());
    } catch (Exception ignored) {}
  }

  static void requestPermissionOnce(Activity act) {
    if (Build.VERSION.SDK_INT < 33 || askedNotify) return;
    askedNotify = true;
    try {
      if (act.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
        act.requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 9001);
    } catch (Exception ignored) {}
  }

  static void schedule(Context ctx, int id, long atMs, String title, String body) {
    if (atMs <= System.currentTimeMillis()) return;
    try {
      AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
      if (am == null) return;
      Intent i = new Intent(ctx, CookTimerReceiver.class).setAction(ACTION)
          .putExtra(EXTRA_ID, id).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_BODY, body);
      PendingIntent pi = PendingIntent.getBroadcast(ctx, id, i,
          PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
        try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi); return; }
        catch (SecurityException ignored) {}
      }
      am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi);
    } catch (Exception ignored) {}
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
