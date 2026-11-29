package ru.tbox.lite;

import android.content.Context;
import android.os.PowerManager;
import android.util.Log;

/**
 * Режим USB бокса — переключатель прошивки persist.sdcarplay.reverse.disable, который читает при загрузке
 * скрипт производителя /system/bin/sd-reverse.sh:
 * <ul>
 * <li>0 — «Машина»: бокс представляется магнитоле как iPhone (USB-функции Apple, sdCarplaySvc), экран идёт через CarPlay.
 *     adb по USB не работает. Скрипт закрепляет частоты процессора (1612 / 1804 МГц).</li>
 * <li>1 — «Отладка»: обычное Android-устройство с adb по USB (установщик HSCar, scrcpy); магнитола бокс не видит.</li>
 * </ul>
 * Применяется только после перезагрузки. Режим, который работает сейчас, — persist.carplay.auto, его выставляет тот же
 * скрипт при загрузке (0 — отладка, 1/2 — CarPlay/Android Auto).
 */
final class BoxMode {
    static final String P_DISABLE = "persist.sdcarplay.reverse.disable", P_RUNNING = "persist.carplay.auto";

    private BoxMode() { }

    /** Выбранный режим (действует со следующей загрузки): true — машина. */
    static boolean carSelected() { return !"1".equals(PerfCtl.prop(P_DISABLE)); }

    /** Режим, в котором бокс загрузился: true — машина, false — отладка, null — неизвестно. */
    static Boolean carRunning() {
        String v = PerfCtl.prop(P_RUNNING);
        if (v == null || v.isEmpty()) return null;
        return !"0".equals(v);
    }

    /** @return null — записано, иначе текст ошибки. */
    static String select(boolean car) {
        String want = car ? "0" : "1";
        PerfCtl.setProp(P_DISABLE, want);
        String now = PerfCtl.prop(P_DISABLE);
        Log.i(Hidden.TAG, "режим бокса: " + (car ? "машина" : "отладка") + " (" + P_DISABLE + "=" + now + ")");
        return want.equals(now) ? null : "прошивка не дала изменить " + P_DISABLE;
    }

    static void reboot(Context c) {
        try { c.getSystemService(PowerManager.class).reboot(null); }
        catch (RuntimeException e) { Log.w(Hidden.TAG, "перезагрузка", e); }
    }
}
