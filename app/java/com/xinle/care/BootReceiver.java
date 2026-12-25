package com.xinle.care;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机、覆盖安装、时间变更后重新登记提醒（闹钟在部分系统上会被清掉）。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null) return;
        String a = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a)
            || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)
            || Intent.ACTION_TIME_CHANGED.equals(a)
            || Intent.ACTION_TIMEZONE_CHANGED.equals(a)) {
            RemindReceiver.schedule(ctx);
        }
    }
}
