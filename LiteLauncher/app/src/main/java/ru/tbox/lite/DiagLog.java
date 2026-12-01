package ru.tbox.lite;

import android.content.Context;
import android.provider.Settings;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Журнал диагностики HSCar в файле — для поездок в режиме «Машина», где adb недоступен, а savelog выключен.
 * Пишет события лаунчера, раз в минуту — снимок состояния (температуры, частоты, нагрузка, тема), и забирает
 * из системного журнала нужные строки: записи HSCar, сигналы ночного режима магнитолы, ANR, падения.
 * Файл: /sdcard/Android/data/ru.tbox.lite/files/hscar-log.txt (+ .1 — предыдущий, по 1 МБ).
 * Забрать дома: adb pull /sdcard/Android/data/ru.tbox.lite/files/
 */
final class DiagLog {
    static final String TAG = "TboxDiag";
    private static final long MAX = 1024 * 1024;
    private static final ExecutorService io = Executors.newSingleThreadExecutor();
    private static final SimpleDateFormat TS = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT);
    /** Что забираем из системного журнала (своё — по тегам TboxLite/TboxThermal/TboxPerf, TboxDiag — не дублируем). */
    private static final Pattern KEEP = Pattern.compile(
            " (TboxLite|TboxThermal|TboxPerf|sd-reverse|AndroidRuntime)\\b| E TboxDiag|NightMode|ANR in|FATAL EXCEPTION"
            + "|Process ru\\.tbox\\.lite|lowmemorykiller|am_crash|(?<!Package)Watchdog:|thermal-engine.*(LEVEL|mitigat)"
            // навигация для CarPlay/приборной панели: строки службы CarPlay и штатного приложения про маршрут
            + "|(?i:route ?guid|AUTONAVI|NaviBinder|naviturn|turningdirection|nextroadname|intersectiondistance"
            + "|remaindistance|CarplayReverseSession\\w*(navi|route))"
            // Android Auto (sdAutoReverse): навигация для приборки и переключение протокола
            + "|(?i:sdAutoReverse|NavigationStatus|NextTurn|NAV_FOCUS|instrument.?cluster)|ATWrite|AT#CS|TboxProto|CERT_EXPIRED|AUTHENTICATION_FAILURE|(?i:certificate (has )?expired)");
    private static volatile File file;
    private static volatile String lastLogcat;      // время последней забранной строки системного журнала

    private DiagLog() { }

    static void init(Context c) {
        File dir = c.getExternalFilesDir(null);
        if (dir == null) dir = c.getFilesDir();
        file = new File(dir, "hscar-log.txt");
        lastLogcat = TS.format(new Date(System.currentTimeMillis() - 5 * 60_000L));   // захватить и загрузку
        String ver = "?";
        try { ver = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception ignored) { }
        i("==== HSCar " + ver + ", запуск процесса; с загрузки " + android.os.SystemClock.elapsedRealtime() / 1000 + " с");
    }

    static File file() { return file; }

    static long size() { File f = file; return f == null ? 0 : f.length() + new File(f.getPath() + ".1").length(); }

    /** Событие: в файл и в logcat (тег TboxDiag). */
    static void i(String msg) {
        Log.i(TAG, msg);
        final String line = TS.format(new Date()) + "  " + msg + "\n";
        io.execute(() -> append(line, false));
    }

    static void w(String msg, Throwable t) {
        Log.w(TAG, msg, t);
        final String line = TS.format(new Date()) + "  ! " + msg + (t != null ? ": " + t : "") + "\n";
        io.execute(() -> append(line, false));
    }

    /** Падение: пишем сразу в вызывающем потоке — процесс вот-вот завершится. */
    static void crash(Throwable e) {
        StringBuilder sb = new StringBuilder(TS.format(new Date())).append("  !!! ПАДЕНИЕ: ").append(e).append('\n');
        for (StackTraceElement el : e.getStackTrace()) { sb.append("      at ").append(el).append('\n'); if (sb.length() > 4000) break; }
        append(sb.toString(), true);
    }

    static void clear() {
        io.execute(() -> {
            File f = file;
            if (f == null) return;
            f.delete();
            new File(f.getPath() + ".1").delete();
        });
        i("журнал очищен");
    }

    private static synchronized void append(String s, boolean sync) {
        File f = file;
        if (f == null) return;
        try {
            if (f.length() > MAX) {
                File old = new File(f.getPath() + ".1");
                old.delete();
                f.renameTo(old);
            }
            try (FileOutputStream o = new FileOutputStream(f, true)) {
                o.write(s.getBytes(StandardCharsets.UTF_8));
                o.getFD().sync();               // питание выключают вместе с зажиганием
            }
        } catch (Exception e) {
            Log.w(TAG, "запись журнала", e);
        }
    }

    private static String prop(String k, String def) {
        String v = PerfCtl.prop(k);
        return v == null || v.isEmpty() ? def : v;
    }

    // ---------------------------------------------------------------- раз в минуту

    /** Снимок состояния + новые строки системного журнала. Вызывается по TIME_TICK из панели; работа — в фоне. */
    private static volatile long lastTick;

    static void tick(final Context c, final String media) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastTick < 30_000) return;      // после загрузки система шлёт TIME_TICK пачкой
        lastTick = now;
        // Подписи приложений для строки отклика — снимаем на UI-потоке (список меняется только там).
        final java.util.Map<String, String> labels = new java.util.HashMap<>();
        for (AppRepo.App a : AppRepo.get(c).sorted) labels.put(a.pkg, a.label);
        labels.put(c.getPackageName(), "HSCar");
        io.execute(() -> {
            try {
                StringBuilder sb = new StringBuilder("· ");
                sb.append("плата ").append(deg(ThermalCtl.boardTemp())).append(", CPU ").append(deg(ThermalCtl.cpuTemp()));
                int[] b = ThermalCtl.coolingState("thermal-cpufreq-4"), l = ThermalCtl.coolingState("thermal-cpufreq-0");
                sb.append("; частоты: малые ").append(PerfCtl.freq(0, "scaling_cur_freq") / 1000).append('/').append(PerfCtl.freq(0, "scaling_max_freq") / 1000)
                  .append(", большие ").append(PerfCtl.freq(4, "scaling_cur_freq") / 1000).append('/').append(PerfCtl.freq(4, "scaling_max_freq") / 1000)
                  .append(" МГц, троттлинг ").append(b[0]).append('/').append(l[0]);
                if (ThermalCtl.gpuLevels().length > 0)
                    sb.append("; видеоядро ").append(ThermalCtl.gpuLong("devfreq/cur_freq") / 1_000_000).append(" МГц, загрузка ")
                      .append(ThermalCtl.gpuLong("gpu_busy_percentage")).append(" %, ").append(deg(ThermalCtl.gpuTemp()))
                      .append(", ограничение ").append(ThermalCtl.gpuLong("thermal_pwrlevel"));
                sb.append("; нагрузка ").append(first(read("/proc/loadavg"), 3)).append(", PSI ").append(psi());
                Boolean car = BoxMode.carRunning();
                sb.append("; режим ").append(car == null ? "?" : car ? "машина" : "отладка");
                sb.append("; тема ").append(Theme.dark ? "тёмная" : "светлая").append(" (daynight=")
                  .append(Settings.System.getInt(c.getContentResolver(), Theme.SYS_KEY, -1)).append(", источник ")
                  .append(Theme.carSource(c) ? "магнитола" : "HSCar").append(')');
                if (media != null) sb.append("; плеер ").append(media);
                android.content.SharedPreferences lp = AppRepo.get(c).prefs;
                Boolean aaP = BoxMode.aaSelected();
                sb.append("; протокол ").append(aaP == null ? "?" : aaP ? "Android Auto" : "CarPlay");
                sb.append("; живые окна ").append(lp.getInt(MainActivity.K_LIVE_SCALE, 100)).append('%');
                if (Boolean.TRUE.equals(car)) sb.append("; CarPlay-навигация: магнитола ")
                        .append(prop("suding.carplay.reverse.has.routeguidance", "?"));
                append(TS.format(new Date()) + "  " + sb + "\n", false);
                String ux = UxStats.minute(labels);
                if (ux != null) append(TS.format(new Date()) + "  · " + ux + "\n", false);
                harvest();
            } catch (Throwable t) {
                Log.w(TAG, "снимок состояния", t);
            }
        });
    }

    /** Новые нужные строки системного журнала с прошлого раза. */
    private static void harvest() {
        String since = lastLogcat;
        StringBuilder out = new StringBuilder();
        String last = null;
        Process p = null;
        try {
            p = new ProcessBuilder("logcat", "-d", "-v", "threadtime", "-T", since).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String s; (s = r.readLine()) != null; ) {
                    if (s.length() > 18 && Character.isDigit(s.charAt(0))) last = s.substring(0, 18);
                    if (KEEP.matcher(s).find()) out.append("  > ").append(s.length() > 300 ? s.substring(0, 300) : s).append('\n');
                    if (out.length() > 200_000) break;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "logcat", e);
        } finally {
            if (p != null) p.destroy();
        }
        if (last != null) lastLogcat = last.trim();
        if (out.length() > 0) append(out.toString(), false);
    }

    /** Один раз после загрузки: вехи загрузки из журнала событий (мс с момента включения). */
    static void bootTimeline() {
        io.execute(() -> {
            Process p = null;
            StringBuilder sb = new StringBuilder("загрузка:");
            try {
                p = new ProcessBuilder("logcat", "-b", "events", "-d", "-v", "brief").redirectErrorStream(true).start();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    for (String s; (s = r.readLine()) != null; ) {
                        int k = s.indexOf("boot_progress_");
                        if (k < 0) k = s.indexOf("sf_stop_bootanim");
                        if (k >= 0) sb.append(' ').append(s.substring(k).replace(": ", "=").replace("boot_progress_", ""));
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "вехи загрузки", e);
            } finally {
                if (p != null) p.destroy();
            }
            append(TS.format(new Date()) + "  " + sb + "\n", false);
        });
    }

    private static String deg(int milli) { return milli < 0 ? "—" : String.format(Locale.ROOT, "%.1f°", milli / 1000f); }

    private static String read(String path) {
        try (BufferedReader r = new BufferedReader(new java.io.FileReader(path))) { String s = r.readLine(); return s == null ? "" : s; }
        catch (Exception e) { return ""; }
    }

    private static String first(String s, int n) {
        String[] a = s.trim().split("\\s+");
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(n, a.length); i++) b.append(i > 0 ? " " : "").append(a[i]);
        return b.toString();
    }

    /** /proc/pressure/cpu: some avg10. */
    private static String psi() {
        String s = read("/proc/pressure/cpu");
        int k = s.indexOf("avg10=");
        return k < 0 ? "—" : s.substring(k + 6, s.indexOf(' ', k) > 0 ? s.indexOf(' ', k) : s.length()) + "%";
    }
}
