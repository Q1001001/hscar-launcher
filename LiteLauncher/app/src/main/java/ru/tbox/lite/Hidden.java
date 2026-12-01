package ru.tbox.lite;

import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Insets;
import android.graphics.Rect;
import android.hardware.display.VirtualDisplay;
import android.view.SurfaceControl;
import android.util.Log;
import android.view.Display;
import android.view.InputEvent;
import android.view.MotionEvent;
import android.view.WindowManager;

import java.lang.reflect.Array;
import java.lang.reflect.Method;

/**
 * Скрытые API Android 13, доступные приложению с платформенной подписью.
 * Всё через рефлексию, с запасными вариантами и логированием (тег TboxLite).
 */
final class Hidden {
    static final String TAG = "TboxLite";

    private Hidden() { }

    /**
     * Окно дока резервирует место слева, как навигационная панель: приложения раскладываются правее.
     * Android 13: LayoutParams.providedInsets = InsetsFrameProvider[]; Android 12: providesInsetsTypes = int[].
     */
    static boolean provideLeftInsets(WindowManager.LayoutParams lp, int widthPx) {
        int type;
        try {
            type = Class.forName("android.view.InsetsState").getField("ITYPE_EXTRA_NAVIGATION_BAR").getInt(null);
        } catch (Throwable t) {
            Log.w(TAG, "ITYPE_EXTRA_NAVIGATION_BAR недоступен", t);
            return false;
        }
        Insets size = Insets.of(widthPx, 0, 0, 0);
        try {
            Class<?> fp = Class.forName("android.view.InsetsFrameProvider");
            Object p;
            try {
                p = fp.getConstructor(int.class, Insets.class).newInstance(type, size);
            } catch (NoSuchMethodException e) {
                p = fp.getConstructor(int.class).newInstance(type);
                fp.getField("insetsSize").set(p, size);
            }
            Object arr = Array.newInstance(fp, 1);
            Array.set(arr, 0, p);
            WindowManager.LayoutParams.class.getField("providedInsets").set(lp, arr);
            Log.i(TAG, "insets: providedInsets (Android 13)");
            return true;
        } catch (Throwable t) {
            try {
                WindowManager.LayoutParams.class.getField("providesInsetsTypes").set(lp, new int[]{type});
                Log.i(TAG, "insets: providesInsetsTypes (Android 12)");
                return true;
            } catch (Throwable t2) {
                Log.w(TAG, "Не удалось зарезервировать место под док", t2);
                return false;
            }
        }
    }

    private static Method sSetDisplayId, sInject;
    private static Object sInputManager;

    /** Переслать касание на виртуальный дисплей живого окна. */
    static boolean injectToDisplay(MotionEvent e, int displayId) {
        try {
            if (sSetDisplayId == null) sSetDisplayId = MotionEvent.class.getMethod("setDisplayId", int.class);
            if (sInject == null) {
                Class<?> im = Class.forName("android.hardware.input.InputManager");
                sInputManager = im.getMethod("getInstance").invoke(null);
                sInject = im.getMethod("injectInputEvent", InputEvent.class, int.class);
            }
            sSetDisplayId.invoke(e, displayId);
            return (Boolean) sInject.invoke(sInputManager, e, 0 /* INJECT_INPUT_EVENT_MODE_ASYNC */);
        } catch (Throwable t) {
            Log.w(TAG, "inject не удался", t);
            return false;
        }
    }

    /** Запуск на основном дисплее: если задача жила в живом окне, она переедет на весь экран. */
    static void startOnDefaultDisplay(Context c, Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ActivityOptions o = ActivityOptions.makeBasic();
        o.setLaunchDisplayId(Display.DEFAULT_DISPLAY);
        c.startActivity(i, o.toBundle());
    }

    // ---------------------------------------------------------------- живые окна без копирования кадров

    private static Object sWms;

    private static Object wms() throws Exception {
        if (sWms == null) sWms = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null);
        return sWms;
    }

    /** Включить/выключить виртуальный дисплей без поверхности (Android 13: VirtualDisplay.setDisplayState). */
    static boolean setDisplayState(VirtualDisplay vd, boolean on) {
        try {
            VirtualDisplay.class.getMethod("setDisplayState", boolean.class).invoke(vd, on);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "setDisplayState недоступен", t);
            return false;
        }
    }

    /**
     * Зеркало содержимого дисплея: слой, который SurfaceFlinger рисует прямо из окон приложения,
     * без промежуточного буфера. null — не удалось.
     */
    static SurfaceControl mirrorDisplay(int displayId) {
        try {
            java.lang.reflect.Constructor<SurfaceControl> c = SurfaceControl.class.getDeclaredConstructor();
            c.setAccessible(true);
            SurfaceControl out = c.newInstance();
            Object ok = wms().getClass().getMethod("mirrorDisplay", int.class, SurfaceControl.class).invoke(wms(), displayId, out);
            if (Boolean.TRUE.equals(ok) && out.isValid()) return out;
            Log.w(TAG, "mirrorDisplay вернул " + ok);
        } catch (Throwable t) {
            Log.w(TAG, "mirrorDisplay недоступен", t);
        }
        return null;
    }

    /** Клавиатура на дисплее не показывается и не подключается (DISPLAY_IME_POLICY_HIDE = 2). */
    /**
     * Клавиатура для приложения в живом окне — внутри самого окна (DISPLAY_IME_POLICY_LOCAL = 0): касания по ней
     * HSCar передаёт на виртуальный дисплей так же, как касания приложения. Раньше стояло HIDE (2): поле получало
     * курсор, но клавиатура не появлялась или оставалась привязанной к HSCar — набранное никуда не попадало.
     * FALLBACK_DISPLAY (1, на основном экране) в этой прошивке не работает: клавиатура ждёт SystemUI и не показывается.
     */
    static void imeInWindow(int displayId) {
        try {
            wms().getClass().getMethod("setDisplayImePolicy", int.class, int.class).invoke(wms(), displayId, 0);
        } catch (Throwable t) {
            Log.w(TAG, "setDisplayImePolicy недоступен", t);
        }
    }

    /** Уменьшенный снимок слоя (для определения первого кадра). Вызывать не с главного потока. */
    static Bitmap captureLayer(SurfaceControl sc, int w, int h, float scale) {
        try {
            Object shot = SurfaceControl.class.getMethod("captureLayers", SurfaceControl.class, Rect.class, float.class)
                    .invoke(null, sc, new Rect(0, 0, w, h), scale);
            if (shot == null) return null;
            Bitmap hw = (Bitmap) shot.getClass().getMethod("asBitmap").invoke(shot);
            if (hw == null) return null;
            Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
            hw.recycle();
            return sw;
        } catch (Throwable t) {
            return null;
        }
    }

    // ---------------------------------------------------------------- область приложений правее дока

    /**
     * Сдвигает все окна приложений (и полноэкранное видео) правее дока.
     * Используется штатный механизм Android «скрыть вырез экрана»: области FEATURE_HIDE_DISPLAY_CUTOUT (6)
     * получают границы [left, 0, W, H]. Док (TYPE_NAVIGATION_BAR_PANEL) в эти области не входит и остаётся слева.
     * Если процесс лаунчера умрёт, система снимет организатор сама.
     */
    static final class AppArea {
        private static final int FEATURE_HIDE_DISPLAY_CUTOUT = 6;
        private Object organizer;
        private final java.util.List<Object> tokens = new java.util.ArrayList<>();
        private final java.util.List<SurfaceControl> leashes = new java.util.ArrayList<>();

        boolean apply(Context c, int left) {
            try {
                Class<?> daoC = Class.forName("android.window.DisplayAreaOrganizer");
                organizer = daoC.getConstructor(java.util.concurrent.Executor.class).newInstance(c.getMainExecutor());
                java.util.List<?> infos = (java.util.List<?>) daoC.getMethod("registerOrganizer", int.class)
                        .invoke(organizer, FEATURE_HIDE_DISPLAY_CUTOUT);
                android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
                c.getSystemService(android.hardware.display.DisplayManager.class)
                        .getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm);
                Rect bounds = new Rect(left, 0, dm.widthPixels, dm.heightPixels);

                Class<?> wctC = Class.forName("android.window.WindowContainerTransaction");
                Class<?> tokC = Class.forName("android.window.WindowContainerToken");
                Object wct = wctC.getConstructor().newInstance();
                Method setBounds = wctC.getMethod("setBounds", tokC, Rect.class);
                SurfaceControl.Transaction t = new SurfaceControl.Transaction();
                for (Object ai : infos) {
                    Object di = ai.getClass().getMethod("getDisplayAreaInfo").invoke(ai);
                    int displayId = di.getClass().getField("displayId").getInt(di);
                    if (displayId != Display.DEFAULT_DISPLAY) continue;
                    Object token = di.getClass().getField("token").get(di);
                    SurfaceControl leash = (SurfaceControl) ai.getClass().getMethod("getLeash").invoke(ai);
                    setBounds.invoke(wct, token, bounds);
                    t.setPosition(leash, bounds.left, bounds.top);
                    t.setCrop(leash, new Rect(0, 0, bounds.width(), bounds.height()));
                    tokens.add(token);
                    leashes.add(leash);
                }
                if (tokens.isEmpty()) { Log.w(TAG, "Области HideDisplayCutout не найдены"); release(); return false; }
                Class.forName("android.window.WindowOrganizer").getMethod("applyTransaction", wctC).invoke(organizer, wct);
                t.apply();
                Log.i(TAG, "область приложений: " + bounds + ", областей " + tokens.size());
                return true;
            } catch (Throwable e) {
                Log.w(TAG, "Не удалось сдвинуть область приложений", e);
                release();
                return false;
            }
        }

        /** Вернуть полный экран и отпустить области. */
        void release() {
            try {
                if (!tokens.isEmpty()) {
                    Class<?> wctC = Class.forName("android.window.WindowContainerTransaction");
                    Class<?> tokC = Class.forName("android.window.WindowContainerToken");
                    Object wct = wctC.getConstructor().newInstance();
                    Method setBounds = wctC.getMethod("setBounds", tokC, Rect.class);
                    SurfaceControl.Transaction t = new SurfaceControl.Transaction();
                    for (int i = 0; i < tokens.size(); i++) {
                        setBounds.invoke(wct, tokens.get(i), new Rect());
                        t.setPosition(leashes.get(i), 0, 0);
                        t.setCrop(leashes.get(i), null);   // без обрезки
                    }
                    Class.forName("android.window.WindowOrganizer").getMethod("applyTransaction", wctC).invoke(organizer, wct);
                    t.apply();
                }
            } catch (Throwable e) {
                Log.w(TAG, "Сброс области приложений не удался", e);
            }
            try {
                if (organizer != null) organizer.getClass().getMethod("unregisterOrganizer").invoke(organizer);
            } catch (Throwable ignored) { }
            organizer = null;
            tokens.clear();
            leashes.clear();
        }
    }

    // ---------------------------------------------------------------- открытые приложения

    /** Не показываем: лаунчеры, проекцию CarPlay, системный интерфейс. */
    private static final java.util.Set<String> RECENTS_SKIP = new java.util.HashSet<>(java.util.Arrays.asList(
            "ru.tbox.lite", "com.android.launcher3", "com.carsyso.main", "com.android.systemui"));

    /** Запущенные задачи основного экрана (живые окна на своих дисплеях не трогаем), новые первыми. */
    static java.util.List<android.app.ActivityManager.RecentTaskInfo> runningTasks(Context c) {
        java.util.List<android.app.ActivityManager.RecentTaskInfo> out = new java.util.ArrayList<>();
        android.app.ActivityManager am = c.getSystemService(android.app.ActivityManager.class);
        java.util.List<android.app.ActivityManager.RecentTaskInfo> all;
        try { all = am.getRecentTasks(50, android.app.ActivityManager.RECENT_IGNORE_UNAVAILABLE); }
        catch (RuntimeException e) { Log.w(TAG, "getRecentTasks", e); return out; }
        for (android.app.ActivityManager.RecentTaskInfo t : all) {
            if (!t.isRunning || t.baseIntent == null) continue;
            if (t.baseIntent.hasCategory(Intent.CATEGORY_HOME)) continue;
            String pkg = taskPackage(t);
            if (pkg == null || RECENTS_SKIP.contains(pkg)) continue;
            if (displayOf(t) != Display.DEFAULT_DISPLAY) continue;
            out.add(t);
        }
        return out;
    }

    static String taskPackage(android.app.ActivityManager.RecentTaskInfo t) {
        if (t.baseIntent != null && t.baseIntent.getComponent() != null) return t.baseIntent.getComponent().getPackageName();
        if (t.topActivity != null) return t.topActivity.getPackageName();
        return null;
    }

    private static int displayOf(Object taskInfo) {
        try { return Class.forName("android.app.TaskInfo").getField("displayId").getInt(taskInfo); }
        catch (Throwable t) { return Display.DEFAULT_DISPLAY; }
    }

    private static Object sAtm;

    private static Object atm() throws Exception {
        if (sAtm == null) sAtm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null);
        return sAtm;
    }

    /** Последний снимок окна задачи (как в системном «Недавние»). null — снимка нет. */
    static Bitmap taskSnapshot(int taskId) {
        try {
            Object atm = atm();
            Object snap = null;
            for (Method m : atm.getClass().getMethods()) {
                if (!m.getName().equals("getTaskSnapshot")) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 2) snap = m.invoke(atm, taskId, false);
                else if (pt.length == 3) snap = m.invoke(atm, taskId, false, false);
                else continue;
                break;
            }
            if (snap == null) return null;
            Object hb = snap.getClass().getMethod("getHardwareBuffer").invoke(snap);
            android.graphics.ColorSpace cs = (android.graphics.ColorSpace) snap.getClass().getMethod("getColorSpace").invoke(snap);
            if (hb == null) return null;
            return Bitmap.wrapHardwareBuffer((android.hardware.HardwareBuffer) hb, cs);
        } catch (Throwable t) {
            Log.w(TAG, "снимок задачи " + taskId + " недоступен", t);
            return null;
        }
    }

    /** Закрыть задачу: убрать из недавних и завершить процесс, если в нём больше ничего нет. */
    static boolean removeTask(int taskId) {
        try { return (Boolean) atm().getClass().getMethod("removeTask", int.class).invoke(atm(), taskId); }
        catch (Throwable t) { Log.w(TAG, "removeTask " + taskId, t); return false; }
    }

    /** Вернуть задачу на основной экран. */
    static boolean openTask(Context c, int taskId) {
        ActivityOptions o = ActivityOptions.makeBasic();
        o.setLaunchDisplayId(Display.DEFAULT_DISPLAY);
        try {
            atm().getClass().getMethod("startActivityFromRecents", int.class, android.os.Bundle.class).invoke(atm(), taskId, o.toBundle());
            return true;
        } catch (Throwable t) {
            try { c.getSystemService(android.app.ActivityManager.class).moveTaskToFront(taskId, 0, o.toBundle()); return true; }
            catch (RuntimeException e) { Log.w(TAG, "openTask " + taskId, e); return false; }
        }
    }

    // ---------------------------------------------------------------- системная строка состояния и шторка

    // StatusBarManager (скрытые флаги): DISABLE_EXPAND, NOTIFICATION_ICONS, SYSTEM_INFO, CLOCK, ONGOING_CALL_CHIP.
    private static final int SB_DISABLE = 0x00010000 | 0x00020000 | 0x00100000 | 0x00800000 | 0x04000000;
    // disable2: QUICK_SETTINGS, SYSTEM_ICONS, NOTIFICATION_SHADE.
    private static final int SB_DISABLE2 = 1 | 2 | 4;

    /**
     * Скрыть строку состояния SystemUI и запретить шторку уведомлений/быстрые настройки.
     * Иначе свайп сверху в полноэкранных приложениях выводит старую системную панель.
     * Действует, пока жив процесс, вызвавший disable (наш док) — система сама снимет флаги, если он умрёт.
     */
    static void systemBars(Context c, boolean hide) {
        if (sbFlags(c, hide ? SB_DISABLE : 0, hide ? SB_DISABLE2 : 0))
            Log.i(TAG, "строка состояния и шторка: " + (hide ? "скрыты" : "как в системе"));
    }

    private static boolean sbFlags(Context c, int what1, int what2) {
        try {
            Object sbm = c.getSystemService("statusbar");
            sbm.getClass().getMethod("disable", int.class).invoke(sbm, what1);
            sbm.getClass().getMethod("disable2", int.class).invoke(sbm, what2);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "StatusBarManager.disable недоступен", t);
            return false;
        }
    }

    /** Открыть шторку уведомлений (жест по доку): на время снимаем запрет раскрытия, значки строки остаются скрытыми. */
    static void openShade(Context c, boolean keepHidden) {
        if (keepHidden) sbFlags(c, SB_DISABLE & ~0x00010000, SB_DISABLE2 & ~(1 | 4));
        try {
            Object sbm = c.getSystemService("statusbar");
            sbm.getClass().getMethod("expandNotificationsPanel").invoke(sbm);
        } catch (Throwable t) {
            Log.w(TAG, "expandNotificationsPanel недоступен", t);
        }
    }

    /**
     * Сколько миллисекунд шторка закрыта (последнее событие панели после sinceMillis — 27501 hidden).
     * -1 — открыта или событий ещё нет; журнал недоступен — считаем давно закрытой.
     */
    static long shadeHiddenFor(long sinceMillis) {
        java.util.ArrayList<android.util.EventLog.Event> ev = new java.util.ArrayList<>();
        try { android.util.EventLog.readEvents(new int[]{ 27500, 27501 }, ev); }
        catch (Throwable t) { return Long.MAX_VALUE; }
        long since = sinceMillis * 1_000_000L;
        android.util.EventLog.Event last = null;
        for (android.util.EventLog.Event e : ev) if (e.getTimeNanos() > since && (last == null || e.getTimeNanos() >= last.getTimeNanos())) last = e;
        if (last == null || last.getTag() != 27501) return -1;
        return (System.currentTimeMillis() * 1_000_000L - last.getTimeNanos()) / 1_000_000L;
    }

    /**
     * Окно рисуется и под строкой состояния. Раньше её прятали только при получении фокуса — если фокус не приходил
     * (переходы, шторка), сверху оставалась пустая полоса под невидимую строку (значки отключены StatusBarManager).
     */
    static void edgeToEdge(android.app.Activity a) {
        android.view.Window w = a.getWindow();
        w.getDecorView();                       // окно должно существовать до обращения к InsetsController
        w.setDecorFitsSystemWindows(false);
        w.getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        w.setStatusBarColor(0);
        android.view.WindowInsetsController c = null;
        try { c = w.getInsetsController(); } catch (RuntimeException ignored) { }
        if (c != null) {
            c.hide(android.view.WindowInsets.Type.statusBars());
            c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        }
    }
}
