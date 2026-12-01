package ru.tbox.lite;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/**
 * Правило троттлинга «температура корпуса» (ядро, thermal_zone с типом quiet-therm-step, step_wise):
 * порог 1 ограничивает большие ядра (thermal-cpufreq-4), порог 2 — малые (thermal-cpufreq-0).
 * Прошивка рассчитана на телефон в руке: 50/53 °C. Защиты самого процессора (95–125 °C) не затрагиваются.
 *
 * Файлы порогов принадлежат root. Лаунчер (uid system) пишет их, если у него есть доступ, и всегда
 * сохраняет значения в persist.tbox.thermal.trip0/1 — их может применять обработчик с правами root при загрузке.
 */
final class ThermalCtl {
    static final int DEF0 = 50000, DEF1 = 53000;     // прошивка
    static final int REC0 = 65000, REC1 = 70000;     // рекомендуемые для машины
    static final int MIN = 45000, MAX = 80000, GAP = 2000;

    static final String K_T0 = "thermal_trip0", K_T1 = "thermal_trip1", K_BOOT = "thermal_on_boot";
    static final String PROP0 = "persist.tbox.thermal.trip0", PROP1 = "persist.tbox.thermal.trip1";

    private static File sZone;

    private ThermalCtl() { }

    static File zone() {
        if (sZone != null) return sZone;
        File[] zs = new File("/sys/class/thermal").listFiles((d, n) -> n.startsWith("thermal_zone"));
        if (zs != null) for (File z : zs) if ("quiet-therm-step".equals(read(new File(z, "type")))) { sZone = z; break; }
        return sZone;
    }

    static String read(File f) {
        try { return new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII).trim(); }
        catch (IOException | RuntimeException e) { return null; }
    }

    static int readInt(File f) {
        String s = read(f);
        try { return s == null ? -1 : Integer.parseInt(s); } catch (NumberFormatException e) { return -1; }
    }

    /** Текущие пороги {t0, t1} в милли-°C, -1 — не прочитать. */
    static int[] current() {
        File z = zone();
        if (z == null) return new int[]{ -1, -1 };
        return new int[]{ readInt(new File(z, "trip_point_0_temp")), readInt(new File(z, "trip_point_1_temp")) };
    }

    static int boardTemp() { File z = zone(); return z == null ? -1 : readInt(new File(z, "temp")); }

    /** Максимум по датчикам больших ядер. */
    static int cpuTemp() {
        int max = -1;
        File[] zs = new File("/sys/class/thermal").listFiles((d, n) -> n.startsWith("thermal_zone"));
        if (zs != null) for (File z : zs) {
            String t = read(new File(z, "type"));
            if (t != null && t.startsWith("cpu-1-") && t.endsWith("-usr")) max = Math.max(max, readInt(new File(z, "temp")));
        }
        return max;
    }

    /** Ступень ограничения устройства охлаждения ("thermal-cpufreq-4") — {cur, max}. */
    static int[] coolingState(String type) {
        File[] ds = new File("/sys/class/thermal").listFiles((d, n) -> n.startsWith("cooling_device"));
        if (ds != null) for (File d : ds) if (type.equals(read(new File(d, "type"))))
            return new int[]{ readInt(new File(d, "cur_state")), readInt(new File(d, "max_state")) };
        return new int[]{ -1, -1 };
    }

    // ---------------------------------------------------------------- видеоядро (Adreno, kgsl)

    static final File GPU = new File("/sys/class/kgsl/kgsl-3d0");

    /** Ступени частот видеоядра, Гц, от высшей (уровень 0) к низшей; пусто — нет kgsl. */
    static long[] gpuLevels() {
        String s = read(new File(GPU, "devfreq/available_frequencies"));
        if (s == null || s.isEmpty()) return new long[0];
        String[] f = s.split("\\s+");
        long[] out = new long[f.length];
        for (int i = 0; i < f.length; i++) try { out[i] = Long.parseLong(f[i]); } catch (NumberFormatException e) { out[i] = -1; }
        return out;
    }

    static long gpuLong(String name) {
        String s = read(new File(GPU, name));
        if (s == null) return -1;
        int j = 0;
        while (j < s.length() && Character.isDigit(s.charAt(j))) j++;
        try { return Long.parseLong(s.substring(0, j)); } catch (NumberFormatException e) { return -1; }
    }

    /** Температура видеоядра (датчик gpu-usr), милли-°C. */
    static int gpuTemp() {
        File[] zs = new File("/sys/class/thermal").listFiles((d, n) -> n.startsWith("thermal_zone"));
        if (zs != null) for (File z : zs) if ("gpu-usr".equals(read(new File(z, "type")))) return readInt(new File(z, "temp"));
        return -1;
    }

    static int freq(int cpu, String what) { return readInt(new File("/sys/devices/system/cpu/cpu" + cpu + "/cpufreq/" + what)); }

    // ---------------------------------------------------------------- сохранённые значения

    static int[] saved(Context c) {
        SharedPreferences p = AppRepo.get(c).prefs;
        return new int[]{ p.getInt(K_T0, REC0), p.getInt(K_T1, REC1) };
    }

    static boolean onBoot(Context c) { return AppRepo.get(c).prefs.getBoolean(K_BOOT, false); }

    /** Запомнить значения и режим «после перезагрузки» (prefs + persist-свойства для root-обработчика). */
    static void save(Context c, int t0, int t1, boolean boot) {
        AppRepo.get(c).save(AppRepo.get(c).prefs.edit().putInt(K_T0, t0).putInt(K_T1, t1).putBoolean(K_BOOT, boot));
        setProp(PROP0, boot ? String.valueOf(t0) : "");
        setProp(PROP1, boot ? String.valueOf(t1) : "");
    }

    /** Записать пороги в ядро. @return null — успешно, иначе текст ошибки. */
    static String apply(int t0, int t1) {
        File z = zone();
        if (z == null) return "Правило quiet-therm-step не найдено";
        if (t1 < t0 + GAP) t1 = t0 + GAP;
        File f0 = new File(z, "trip_point_0_temp"), f1 = new File(z, "trip_point_1_temp");
        int cur0 = readInt(f0);
        try {
            // Порядок: порог 2 не должен оказаться ниже порога 1 даже на мгновение.
            if (t0 >= cur0) { write(f1, t1); write(f0, t0); } else { write(f0, t0); write(f1, t1); }
        } catch (IOException e) {
            Log.w(Hidden.TAG, "Пороги троттлинга не записаны", e);
            return "Нет доступа к " + z.getName() + " (файлы принадлежат root)";
        }
        int[] now = current();
        if (now[0] != t0 || now[1] != t1) return "Ядро не приняло значения (сейчас " + now[0] / 1000 + "/" + now[1] / 1000 + " °C)";
        Log.i(Hidden.TAG, "Пороги троттлинга: " + t0 + "/" + t1);
        return null;
    }

    private static void write(File f, int v) throws IOException {
        try (FileWriter w = new FileWriter(f)) { w.write(String.valueOf(v)); }
    }

    /** При загрузке: применить сохранённые пороги, если пользователь это включил. */
    static void applyOnBoot(Context c) {
        if (!onBoot(c)) return;
        int[] s = saved(c);
        String err = apply(s[0], s[1]);
        if (err != null) Log.w(Hidden.TAG, "Автоприменение порогов: " + err);
    }

    private static void setProp(String k, String v) {
        try { Class.forName("android.os.SystemProperties").getMethod("set", String.class, String.class).invoke(null, k, v); }
        catch (Throwable t) { Log.w(Hidden.TAG, "setprop " + k + " не удался", t); }
    }
}
