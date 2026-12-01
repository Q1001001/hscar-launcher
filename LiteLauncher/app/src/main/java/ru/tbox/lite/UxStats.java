package ru.tbox.lite;

import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Отклик интерфейса для журнала: раз в минуту — статистика кадров всех приложений из dumpsys gfxinfo
 * (HSCar работает как uid system, право DUMP у него есть). Счётчики там накопительные с запуска процесса,
 * поэтому считаем разницу с прошлым разом (по pid), а перцентили — по разнице гистограмм. Статистику не сбрасываем,
 * чтобы не мешать другим, кто её читает.
 *
 * Строка в журнале: «отклик: Навигатор 1650 кадров, медленных 12 %, кадр 22/45/120 мс (p50/p90/p99),
 * задержка ввода 3, медленный UI 40». «Задержка ввода» — кадры, где касание ждало обработки дольше нормы:
 * это и есть ощутимые «подвисания» при нажатиях.
 */
final class UxStats {
    private static final int MIN_FRAMES = 20;      // меньше — приложение почти не рисовало, шум

    private static final class Proc {
        String pkg;
        long frames, janky, input, slowUi;
        final TreeMap<Integer, Long> hist = new TreeMap<>();
    }

    private static Map<Integer, Proc> prev = new HashMap<>();

    private UxStats() { }

    /** Строка «отклик: …» за время с прошлого вызова или null (нечего показать). Вызывать в фоне. */
    static String minute(Map<String, String> labels) {
        Map<Integer, Proc> now = read();
        if (now == null) return null;
        if (prev.isEmpty()) { prev = now; return null; }     // первый раз — только точка отсчёта
        List<String> parts = new ArrayList<>();
        for (Map.Entry<Integer, Proc> e : now.entrySet()) {
            Proc c = e.getValue(), p = prev.get(e.getKey());
            // Счётчики окна сбрасываются при его пересоздании (тот же pid) — тогда разница отрицательна: берём как с нуля.
            if (p != null && (!p.pkg.equals(c.pkg) || c.frames < p.frames || c.janky < p.janky || c.input < p.input || c.slowUi < p.slowUi)) p = null;
            long frames = c.frames - (p != null ? p.frames : 0);
            if (frames < MIN_FRAMES) continue;
            long janky = c.janky - (p != null ? p.janky : 0);
            long input = c.input - (p != null ? p.input : 0);
            long slowUi = c.slowUi - (p != null ? p.slowUi : 0);
            TreeMap<Integer, Long> h = new TreeMap<>();
            for (Map.Entry<Integer, Long> b : c.hist.entrySet()) {
                long v = b.getValue() - (p != null && p.hist.containsKey(b.getKey()) ? p.hist.get(b.getKey()) : 0);
                if (v > 0) h.put(b.getKey(), v);
            }
            String name = labels.containsKey(c.pkg) ? labels.get(c.pkg) : c.pkg;
            parts.add(String.format(Locale.ROOT, "%s %d кадров, медленных %d %%, кадр %d/%d/%d мс, задержка ввода %d, медленный UI %d",
                    name, frames, Math.round(100.0 * janky / frames), pct(h, 0.5), pct(h, 0.9), pct(h, 0.99), input, slowUi));
        }
        prev = now;
        String gl = glLayers(labels);
        if (parts.isEmpty() && gl == null) return null;
        return "отклик: " + (parts.isEmpty() ? "—" : String.join("; ", parts)) + (gl != null ? "; GL-слои: " + gl : "");
    }

    /**
     * Частота кадров GL-поверхностей приложений (карта Навигатора, видеоплеер) — их нет в gfxinfo, а именно они
     * грузят видеоядро. По последним 128 кадрам слоя из dumpsys SurfaceFlinger --latency, за последние 10 с.
     */
    private static String glLayers(Map<String, String> labels) {
        List<String> out = new ArrayList<>();
        for (String layer : run("dumpsys", "SurfaceFlinger", "--list")) {
            if (!layer.startsWith("SurfaceView[") || !layer.contains("(BLAST)")) continue;
            int sl = layer.indexOf('/');
            if (sl < 0) continue;
            String pkg = layer.substring(12, sl);
            long since = System.nanoTime() - 10_000_000_000L;
            int n = 0;
            for (String s : run("dumpsys", "SurfaceFlinger", "--latency", layer)) {
                String[] f = s.trim().split("\\s+");
                if (f.length != 3) continue;
                try {
                    long t = Long.parseLong(f[1]);
                    if (t > since && t < Long.MAX_VALUE) n++;
                } catch (NumberFormatException ignored) { }
            }
            if (n == 0) continue;
            // Поверхности зон HSCar в режиме «копия» — это кадры приложений из живых окон, пришедшие через копию.
            String name = "ru.tbox.lite".equals(pkg) ? "окно зоны (копия)" : labels.containsKey(pkg) ? labels.get(pkg) : pkg;
            out.add(String.format(Locale.ROOT, "%s %.0f к/с", name, n / 10f));
        }
        return out.isEmpty() ? null : String.join(", ", out);
    }

    private static List<String> run(String... cmd) {
        List<String> lines = new ArrayList<>();
        Process pr = null;
        try {
            pr = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream(), StandardCharsets.UTF_8))) {
                for (String s; (s = r.readLine()) != null && lines.size() < 2000; ) lines.add(s);
            }
        } catch (Exception e) {
            Log.w(DiagLog.TAG, String.join(" ", cmd), e);
        } finally {
            if (pr != null) pr.destroy();
        }
        return lines;
    }

    private static int pct(TreeMap<Integer, Long> h, double q) {
        long total = 0;
        for (long v : h.values()) total += v;
        if (total == 0) return 0;
        long need = (long) Math.ceil(total * q), acc = 0;
        for (Map.Entry<Integer, Long> b : h.entrySet()) {
            acc += b.getValue();
            if (acc >= need) return b.getKey();
        }
        return h.lastKey();
    }

    /** Разбор dumpsys gfxinfo: по каждому процессу — первый (общий для процесса) блок статистики. */
    private static Map<Integer, Proc> read() {
        Map<Integer, Proc> out = new HashMap<>();
        Process pr = null;
        try {
            pr = new ProcessBuilder("dumpsys", "gfxinfo").redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream(), StandardCharsets.UTF_8))) {
                Proc cur = null;
                boolean hist = false;      // общая гистограмма процесса уже прочитана
                for (String s; (s = r.readLine()) != null; ) {
                    if (s.startsWith("** Graphics info for pid ")) {
                        int sp = s.indexOf(' ', 25), lb = s.indexOf('['), rb = s.indexOf(']');
                        if (sp < 0 || lb < 0 || rb < lb) { cur = null; continue; }
                        cur = new Proc();
                        cur.pkg = s.substring(lb + 1, rb);
                        out.put(Integer.parseInt(s.substring(25, sp).trim()), cur);
                        hist = false;
                        continue;
                    }
                    if (cur == null || hist) continue;
                    if (s.startsWith("Total frames rendered: ")) cur.frames = num(s);
                    else if (s.startsWith("Janky frames: ")) cur.janky = num(s);
                    else if (s.startsWith("Number High input latency: ")) cur.input = num(s);
                    else if (s.startsWith("Number Slow UI thread: ")) cur.slowUi = num(s);
                    else if (s.startsWith("HISTOGRAM: ")) {
                        for (String b : s.substring(11).trim().split(" ")) {
                            int eq = b.indexOf("ms=");
                            if (eq > 0) cur.hist.put(Integer.parseInt(b.substring(0, eq)), Long.parseLong(b.substring(eq + 3)));
                        }
                        hist = true;       // дальше — блоки отдельных окон, они уже вошли в общий
                    }
                }
            }
            return out;
        } catch (Exception e) {
            Log.w(DiagLog.TAG, "gfxinfo", e);
            return null;
        } finally {
            if (pr != null) pr.destroy();
        }
    }

    private static long num(String s) {
        int i = s.indexOf(": ") + 2, j = i;
        while (j < s.length() && Character.isDigit(s.charAt(j))) j++;
        try { return Long.parseLong(s.substring(i, j)); } catch (NumberFormatException e) { return 0; }
    }
}
