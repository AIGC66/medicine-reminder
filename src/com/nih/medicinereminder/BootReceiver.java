package com.nih.medicinereminder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机 / 改时间后重新排全部吃药闹钟。 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Scheduler.scheduleAll(context);
        AutoUpdateReceiver.scheduleNext(context);
    }
}
