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

    static String prop(String k) {
        try { return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, k); }
        catch (Throwable t) { return ""; }
    }

    static void setProp(String k, String v) {
        try { Class.forName("android.os.SystemProperties").getMethod("set", String.class, String.class).invoke(null, k, v); }
        catch (Throwable t) { Log.w(Hidden.TAG, "setprop " + k, t); }
    }
}
