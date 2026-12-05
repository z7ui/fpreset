package com.z7ui.fpreset;

import android.app.Application;
import android.app.NotificationManager;

public class App extends Application {

    @Override
    public void onCreate() {
        super.onCreate();
        Crashes.install(this);
        cleanLegacyNotifications();
    }

    /** 旧版本用前台服务保活，会留下常驻通知；升级后顺手清掉。 */
    private void cleanLegacyNotifications() {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm == null) {
                return;
            }
            nm.cancel(1001);
            nm.cancel(1002);
            nm.deleteNotificationChannel("keepalive");
            nm.deleteNotificationChannel("keepalive_alert");
        } catch (Exception ignored) {
        }
    }
}
