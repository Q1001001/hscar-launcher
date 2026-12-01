package ru.tbox.lite;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputEvent;
import android.view.KeyEvent;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Клавиатура в живом окне, оставшаяся без поля ввода. Некоторые приложения (Яндекс Навигатор) после выбора
 * результата поиска убирают фокус с поля, но клавиатуру сами не скрывают: на телефоне её закрыл бы «Назад»,
 * а в машине его нет. После касания в живом окне (через 0,8 и 2,5 с) смотрим состояние ввода в dumpsys
 * input_method: клавиатура показана на этом дисплее, а последнее подключение ввода — без редактора
 * (inputType=0x0) → шлём на этот дисплей «Назад», его забирает клавиатура и прячется (до приложения он не доходит).
 */
final class ImeGuard {
    private static Handler bg;
    private static int pendingDisplay = -1;
    private static final Runnable CHECK = ImeGuard::check;

    private ImeGuard() { }

    /** Касание в живом окне закончилось. */
    static synchronized void tapped(int displayId) {
        if (bg == null) {
            HandlerThread t = new HandlerThread("ime-guard");
            t.start();
            bg = new Handler(t.getLooper());
        }
        pendingDisplay = displayId;
        bg.removeCallbacks(CHECK);
        bg.postDelayed(CHECK, 800);
        bg.postDelayed(CHECK, 2500);
    }

    private static void check() {
        int display;
        synchronized (ImeGuard.class) { display = pendingDisplay; }
        if (display < 0) return;
        boolean shown = false;
        int tokenDisplay = -1;
        long lastTs = -1;
        int lastDisplay = -1;
        String lastType = null;
        long ts = -1;
        Process pr = null;
        try {
            pr = new ProcessBuilder("dumpsys", "input_method").redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(pr.getInputStream(), StandardCharsets.UTF_8))) {
                int curDisplay = -1;
                for (String s; (s = r.readLine()) != null; ) {
                    String t = s.trim();
                    if (t.startsWith("mCurTokenDisplayId=")) tokenDisplay = intAfter(t, "mCurTokenDisplayId=");
                    else if (t.startsWith("mShowRequested=")) shown = t.contains("mInputShown=true");
                    else if (t.startsWith("time=") && t.contains("(timestamp=")) ts = longAfter(t, "(timestamp=");
                    else if (t.startsWith("targetWin=") && t.contains("targetDisplayId=")) curDisplay = intAfter(t, "targetDisplayId=");
                    else if (t.startsWith("inputType=") && ts >= 0) {
                        if (ts > lastTs) {
                            lastTs = ts;
                            lastDisplay = curDisplay;
                            int sp = t.indexOf(' ');
                            lastType = sp > 0 ? t.substring(10, sp) : t.substring(10);
                        }
                        ts = -1;
                    } else if (t.startsWith("mSoftInputShowHideHistory")) break;   // дальше история показов, не нужна
                }
            }
        } catch (Exception e) {
            Log.w(DiagLog.TAG, "ime-guard", e);
            return;
        } finally {
            if (pr != null) pr.destroy();
        }
        if (!shown || tokenDisplay != display || lastDisplay != display || !"0x0".equals(lastType)) return;
        long now = SystemClock.uptimeMillis();
        boolean ok = inject(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0), display)
                && inject(new KeyEvent(now, now + 30, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0), display);
        DiagLog.i("клавиатура без поля ввода на дисплее " + display + " — скрыта" + (ok ? "" : " (не удалось)"));
    }

    private static boolean inject(KeyEvent e, int displayId) {
        try {
            InputEvent.class.getMethod("setDisplayId", int.class).invoke(e, displayId);
            Class<?> im = Class.forName("android.hardware.input.InputManager");
            Object m = im.getMethod("getInstance").invoke(null);
            return (Boolean) im.getMethod("injectInputEvent", InputEvent.class, int.class).invoke(m, e, 0);
        } catch (Throwable t) {
            Log.w(DiagLog.TAG, "ime-guard inject", t);
            return false;
        }
    }

    private static int intAfter(String s, String key) {
        return (int) longAfter(s, key);
    }

    private static long longAfter(String s, String key) {
        int i = s.indexOf(key);
        if (i < 0) return -1;
        i += key.length();
        int j = i;
        while (j < s.length() && Character.isDigit(s.charAt(j))) j++;
        try { return Long.parseLong(s.substring(i, j)); } catch (NumberFormatException e) { return -1; }
    }
}
