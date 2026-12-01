package ru.tbox.lite;

import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Цвета лаунчера для светлой и тёмной темы (основные цвета настраиваются в «Настройки → Цвета»).
 * Тема лаунчера = ночной режим системы, поэтому одна кнопка переключает и лаунчер, и приложения
 * (VK Видео, Навигатор и др. следуют системному режиму).
 * Источник режима — настройка штатного приложения com.carsyso.main: иначе оно само вернёт режим по времени.
 */
final class Theme {
    /** Settings.System: 0 — день, 1 — ночь, 2 — авто по времени (день 06:00–18:59). Читает com.carsyso.main. */
    static final String SYS_KEY = "setting_key_daynight_mode";
    static final int LIGHT = 0, DARK = 1, AUTO = 2;

    static final int ACCENT = 0xFF0A84FF;

    // ---------------------------------------------------------------- настраиваемые цвета

    static final String[] ROLES = { "bg", "card", "panel", "fg", "dim", "icon", "list_top", "list_bottom" };
    static final int ROLE_LIST_TOP = 6, ROLE_LIST_BOTTOM = 7;
    static final String[] ROLE_NAMES = {
            "Фон главной", "Зоны и карточки", "Боковая панель", "Текст", "Вторичный текст",
            "Значки панели", "Список приложений: верх", "Список приложений: низ" };
    private static final int[] DEF_DARK = {
            0xFF0B0B0F, 0xFF1C1C21, 0xFF1C1C21, 0xFFF2F2F7, 0xFF8E8E93, 0xFFF2F2F7, 0xFF1B1E27, 0xFF0F1015 };
    // Приглушённая светлая: без чистого белого, текст и значки — мягкий графит вместо чёрного.
    private static final int[] DEF_LIGHT = {
            0xFFD9DCE2, 0xFFE9EBEF, 0xFFE2E5E9, 0xFF33363D, 0xFF767A82, 0xFF5B606A, 0xFFE3E6EA, 0xFFD2D6DC };

    static boolean dark = true;
    private static boolean inited;
    private static SharedPreferences prefs;
    private static final List<Runnable> listeners = new ArrayList<>();

    static int BG, CARD, FG, DIM, ICON, PANEL, DOT_ON, DOT_OFF, EMPTY, GRAY, GREEN, SCRIM, LIST_TOP, LIST_BOTTOM;

    static { apply(true); }

    private Theme() { }

    private static String key(boolean d, String role) { return "color_" + (d ? "dark_" : "light_") + role; }

    static int defaultColor(boolean d, int i) { return (d ? DEF_DARK : DEF_LIGHT)[i]; }

    /** Цвет роли i для темы d (с учётом настройки пользователя). */
    static int color(boolean d, int i) {
        int def = defaultColor(d, i);
        return prefs == null ? def : prefs.getInt(key(d, ROLES[i]), def);
    }

    static boolean isCustom(boolean d, int i) { return prefs != null && prefs.contains(key(d, ROLES[i])); }

    /** Задать цвет (null — вернуть по умолчанию); если это текущая тема — перекрасить всё. */
    static void setColor(Context c, boolean d, int i, Integer value) {
        init(c);
        SharedPreferences.Editor e = prefs.edit();
        if (value == null) e.remove(key(d, ROLES[i])); else e.putInt(key(d, ROLES[i]), value);
        AppRepo.get(c).save(e);
        if (d == dark) { apply(dark); notifyChanged(); }
    }

    static void resetColors(Context c, boolean d) {
        init(c);
        SharedPreferences.Editor e = prefs.edit();
        for (String r : ROLES) e.remove(key(d, r));
        AppRepo.get(c).save(e);
        if (d == dark) { apply(dark); notifyChanged(); }
    }

    static void addListener(Runnable r) { listeners.add(r); }
    static void removeListener(Runnable r) { listeners.remove(r); }
    private static void notifyChanged() { for (Runnable r : new ArrayList<>(listeners)) r.run(); }

    private static void init(Context c) {
        if (prefs == null) { prefs = AppRepo.get(c).prefs; apply(dark); }
    }

    private static void apply(boolean d) {
        dark = d;
        BG = color(d, 0); CARD = color(d, 1); PANEL = color(d, 2); FG = color(d, 3);
        DIM = color(d, 4); ICON = color(d, 5); LIST_TOP = color(d, 6); LIST_BOTTOM = color(d, 7);
        if (d) {
            DOT_ON = FG; DOT_OFF = 0xFF48484A; EMPTY = 0xFF3A3A3F; GRAY = 0xFF5A5A60; GREEN = 0xFF30D158;
            SCRIM = 0xB3000000;
        } else {
            DOT_ON = ICON; DOT_OFF = 0xFFBEC2C9; EMPTY = 0xFFC3C7CD; GRAY = 0xFF9DA1A9; GREEN = 0xFF3D9E5A;
            SCRIM = (PANEL & 0x00FFFFFF) | 0xCC000000;
        }
    }

    /** Подхватить режим из конфигурации. @return true, если тема сменилась. */
    static boolean update(Context c) {
        init(c);
        boolean d = isNight(c.getResources().getConfiguration());
        boolean changed = !inited || d != dark;
        inited = true;
        if (d != dark) apply(d);
        return changed;
    }

    static boolean isNight(Configuration cfg) {
        return (cfg.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    static final String K_MODE = "theme_mode";

    /** Выбранный режим: LIGHT, DARK или AUTO (хранится в лаунчере; прежнее значение прошивки — как начальное). */
    static int mode(Context c) {
        init(c);
        int m = prefs.getInt(K_MODE, -1);
        if (m == LIGHT || m == DARK || m == AUTO) return m;
        int sys = Settings.System.getInt(c.getContentResolver(), SYS_KEY, -1);
        return sys == LIGHT || sys == DARK || sys == AUTO ? sys : (dark ? DARK : LIGHT);
    }

    /** Сменить режим. AUTO — расписание HSCar (ThemeAuto), а не встроенное в прошивку «06:00–18:59». */
    static void setMode(Context c, int m) {
        init(c);
        AppRepo.get(c).save(prefs.edit().putInt(K_MODE, m));
        syncCarSwitch(c);
        if (m == AUTO) ThemeAuto.evaluate(c); else applySystem(c, m);
        DockService.refreshThemeButton();
    }

    // ---------------------------------------------------------------- источник ночного режима

    /**
     * Кто переключает день/ночь: HSCar (кнопка темы и расписание) или магнитола — сигнал ночного режима по CarPlay,
     * который штатное приложение прошивки (com.carsyso.main) применяет при включённой своей настройке
     * setting_key_use_car_daynight_mode_switch. HSCar выставляет эту настройку под выбранный источник, чтобы
     * прошивка и лаунчер не переключали тему наперегонки.
     */
    static final String K_SOURCE = "theme_source", CAR_SWITCH_KEY = "setting_key_use_car_daynight_mode_switch";

    static boolean carSource(Context c) { init(c); return "car".equals(prefs.getString(K_SOURCE, "hscar")); }

    static void setCarSource(Context c, boolean car) {
        init(c);
        AppRepo.get(c).save(prefs.edit().putString(K_SOURCE, car ? "car" : "hscar"));
        DiagLog.i("источник темы: " + (car ? "магнитола" : "HSCar"));
        syncCarSwitch(c);
        if (!car && mode(c) == AUTO) ThemeAuto.evaluate(c);
        DockService.refreshThemeButton();
    }

    /**
     * Сигнал магнитолы действует только в режиме «По расписанию» с источником «Магнитола»: при «Тёмная»/«Светлая»
     * тема должна оставаться выбранной вручную, поэтому настройку прошивки выключаем.
     */
    static void syncCarSwitch(Context c) {
        init(c);
        int want = mode(c) == AUTO && carSource(c) ? 1 : 0;
        try {
            if (Settings.System.getInt(c.getContentResolver(), CAR_SWITCH_KEY, -1) == want) return;
            Settings.System.putInt(c.getContentResolver(), CAR_SWITCH_KEY, want);
            DiagLog.i("сигнал ночного режима магнитолы: " + (want == 1 ? "применяется" : "не применяется") + " (" + CAR_SWITCH_KEY + "=" + want + ")");
        } catch (RuntimeException e) {
            Log.w(Hidden.TAG, "Не удалось записать " + CAR_SWITCH_KEY, e);
        }
    }

    /** Последняя запись HSCar в SYS_KEY — чтобы журнал отличал свои переключения от чужих. */
    static volatile long lastSelfWrite;
    static volatile int lastSelfValue = -1;

    /** Выставить системный режим: настройка штатного приложения (иначе оно вернёт своё) + UiModeManager сразу. */
    static void applySystem(final Context c, final int m) {
        // Сначала закрыть живые окна снимками, потом переключать (иначе приложения в зонах мигают чёрным).
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.post(() -> MainActivity.beforeThemeChange(() -> applyNow(c, m)));
    }

    private static void applyNow(Context c, int m) {
        lastSelfWrite = System.currentTimeMillis();
        lastSelfValue = m;
        MediaCtl.holdPaused(c, "HSCar");
        DiagLog.i("тема: HSCar ставит " + (m == DARK ? "тёмную" : m == LIGHT ? "светлую" : "авто") + " (" + SYS_KEY + "=" + m + ")");
        try {
            Settings.System.putInt(c.getContentResolver(), SYS_KEY, m);
        } catch (RuntimeException e) {
            Log.w(Hidden.TAG, "Не удалось записать " + SYS_KEY, e);
        }
        try {
            c.getSystemService(UiModeManager.class)
                    .setNightMode(m == DARK ? UiModeManager.MODE_NIGHT_YES : UiModeManager.MODE_NIGHT_NO);
        } catch (RuntimeException e) {
            Log.w(Hidden.TAG, "setNightMode не удался", e);
        }
    }

    static int dialog() {
        return dark ? android.R.style.Theme_DeviceDefault_Dialog_Alert : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
    }

    /**
     * Градиент фона списка и настроек. По умолчанию выключен: на магнитоле картинка идёт видеопотоком H.264, и кодер
     * сглаживает плавный тёмный градиент в заметные ступени даже с дизерингом (проверка в машине 01.12). Без градиента —
     * ровный цвет «Список: верх» (в «Цветах» он называется «Фон списка и настроек», «низ» недоступен).
     */
    static final String K_GRADIENT = "list_gradient";

    static boolean gradient() { return prefs != null && prefs.getBoolean(K_GRADIENT, false); }

    static void setGradient(Context c, boolean on) {
        init(c);
        AppRepo.get(c).save(prefs.edit().putBoolean(K_GRADIENT, on));
        notifyChanged();
    }

    static android.graphics.drawable.Drawable listBackground() {
        if (!gradient()) return new android.graphics.drawable.ColorDrawable(LIST_TOP);
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{ LIST_TOP, LIST_BOTTOM });
        g.setDither(true);
        return g;
    }

}
