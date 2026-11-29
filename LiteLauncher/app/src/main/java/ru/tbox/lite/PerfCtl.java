package ru.tbox.lite;

import android.util.Log;

import java.io.File;
import java.io.FileWriter;

/**
 * Производительность: большие ядра (core_ctl min_cpus) и вендорский savelog.
 * Запись в sysfs возможна, пока скрипт Magisk (/data/adb/service.d/tbox-thermal.sh) отдал файл uid system;
 * значения хранятся в persist.tbox.perf.* — скрипт применяет их при загрузке.
 */
final class PerfCtl {
    static final String P_BIG = "persist.tbox.perf.bigcores", P_NOLOG = "persist.tbox.perf.nosavelog";
    private static final File CC = new File("/sys/devices/system/cpu/cpu4/core_ctl/min_cpus");

    private PerfCtl() { }

    static boolean bigCores() { return "1".equals(prop(P_BIG)); }
    static boolean noSavelog() { return "1".equals(prop(P_NOLOG)); }

    static int bigMinCpus() { String s = ThermalCtl.read(CC); try { return Integer.parseInt(s); } catch (Exception e) { return -1; } }
    static int bigActive() { String s = ThermalCtl.read(new File("/sys/devices/system/cpu/cpu4/core_ctl/active_cpus")); try { return Integer.parseInt(s); } catch (Exception e) { return -1; } }
    static boolean savelogRunning() { return "running".equals(prop("init.svc.savelog")); }

    /** @return null — применено, иначе текст ошибки. */
    static String setBigCores(boolean on) {
        setProp(P_BIG, on ? "1" : "0");
        try (FileWriter w = new FileWriter(CC)) { w.write(on ? "4" : "2"); }
        catch (Exception e) { Log.w(Hidden.TAG, "core_ctl", e); return "нет доступа к core_ctl (нужен скрипт Magisk)"; }
        return null;
    }

    static void setNoSavelog(boolean on) {
        setProp(P_NOLOG, on ? "1" : "0");
        setProp(on ? "ctl.stop" : "ctl.start", "savelog");
    }

    // ---------------------------------------------------------------- частоты в режиме «Машина»

    /**
     * В режиме «Машина» скрипт прошивки sd-reverse.sh закрепляет частоты: min = max = 1612 МГц (малые ядра)
     * и 1804 МГц (большие). Файлы scaling_*_freq принадлежат uid system, поэтому HSCar возвращает пределы по железу
     * сам, без root. Настройка — в prefs лаунчера; по умолчанию включена.
     */
    static final String K_FULL_FREQ = "full_freq_car";
    static final int[] CLUSTERS = { 0, 4 };
    private static final int[] VENDOR_PIN = { 1612800, 1804800 };

    static boolean fullFreq(android.content.Context c) { return AppRepo.get(c).prefs.getBoolean(K_FULL_FREQ, true); }

    static int freq(int cpu, String name) {
        try { return Integer.parseInt(ThermalCtl.read(new File("/sys/devices/system/cpu/cpu" + cpu + "/cpufreq/" + name)).trim()); }
        catch (Exception e) { return -1; }
    }

    private static boolean write(int cpu, String name, int v) {
        try (FileWriter w = new FileWriter("/sys/devices/system/cpu/cpu" + cpu + "/cpufreq/" + name)) { w.write(String.valueOf(v)); return true; }
        catch (Exception e) { Log.w(Hidden.TAG, "cpu" + cpu + "/" + name + "=" + v, e); return false; }
    }

    /** Пределы кластера: сначала max, потом min (иначе ядро отклонит min выше текущего max). */
    private static boolean setLimits(int cpu, int min, int max) {
        boolean ok = write(cpu, "scaling_max_freq", max);
        ok &= write(cpu, "scaling_min_freq", min);
        return ok;
    }

    /**
     * Применить настройку. Включена — пределы по железу (в режиме «Отладка» они и так такие, запись безвредна).
     * Выключена — в режиме «Машина» вернуть закрепление прошивки, в «Отладке» ничего не трогать.
     * @return null — успешно, иначе текст ошибки.
     */
    static String applyCarFreq(android.content.Context c) {
        boolean full = fullFreq(c);
        Boolean car = BoxMode.carRunning();
        boolean ok = true;
        for (int i = 0; i < CLUSTERS.length; i++) {
            int cpu = CLUSTERS[i];
            if (full) ok &= setLimits(cpu, freq(cpu, "cpuinfo_min_freq"), freq(cpu, "cpuinfo_max_freq"));
            else if (Boolean.TRUE.equals(car)) ok &= setLimits(cpu, VENDOR_PIN[i], VENDOR_PIN[i]);
        }
        Log.i(Hidden.TAG, "частоты: " + (full ? "полные" : "как в прошивке") + ", режим " + (car == null ? "?" : car ? "машина" : "отладка")
                + " → " + freqSummary() + (ok ? "" : " (запись не удалась)"));
        return ok ? null : "нет доступа к scaling_*_freq";
    }

    static String freqSummary() {
        return "малые " + freq(0, "scaling_min_freq") / 1000 + "–" + freq(0, "scaling_max_freq") / 1000
                + ", большие " + freq(4, "scaling_min_freq") / 1000 + "–" + freq(4, "scaling_max_freq") / 1000 + " МГц";
    }

    static String prop(String k) {
        try { return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, k); }
        catch (Throwable t) { return ""; }
    }

    static void setProp(String k, String v) {
        try { Class.forName("android.os.SystemProperties").getMethod("set", String.class, String.class).invoke(null, k, v); }
        catch (Throwable t) { Log.w(Hidden.TAG, "setprop " + k, t); }
    }
}
