package ru.tbox.lite;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Док поднимается сразу после загрузки и после обновления HSCar (иначе — только при нажатии «Домой»), ещё до появления лаунчера; применяются сохранённые пороги троттлинга. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        if (CrashGuard.isSafeMode(c)) return;      // аварийный режим: работает штатный лаунчер
        DockService.ensureRunning(c);
        if (Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) ThermalCtl.applyOnBoot(c);
    }
}
