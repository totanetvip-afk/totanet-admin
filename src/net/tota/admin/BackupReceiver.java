package net.tota.admin;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BackupReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        final PendingResult result = goAsync();
        new Thread(() -> {
            try {
                if (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
                    Store.scheduleDaily(context);
                } else if (Store.prefs(context).getBoolean("daily_backup", false)) {
                    Store.writeDailyBackup(context);
                    Store.scheduleDaily(context);
                }
            } catch (Exception e) {
                Store.prefs(context).edit()
                        .putString("last_backup_error", String.valueOf(e.getMessage()))
                        .apply();
            } finally {
                result.finish();
            }
        }).start();
    }
}
