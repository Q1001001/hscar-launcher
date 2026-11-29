package ru.tbox.lite;

import android.app.WallpaperManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

/**
 * Системные обои в стиле экрана загрузки HSCar — тёмные или светлые по теме (res/drawable-nodpi/wallpaper_*.png,
 * генератор tools/make_wallpapers.py). Сам лаунчер обои не показывает; они видны на экранах настройки виджетов
 * и в полупрозрачных окнах других приложений — раньше там проступали обои прошивки (северное сияние).
 * Ставятся только при смене темы (в фоне), выключение настройки возвращает обои прошивки.
 */
final class Wallpaper {
    static final String K_ON = "wallpaper_hscar", K_APPLIED = "wallpaper_applied";

    private Wallpaper() { }

    static boolean enabled(Context c) { return AppRepo.get(c).prefs.getBoolean(K_ON, true); }

    /** Поставить обои под тему, если ещё не стоят. Вызывать из фонового потока. */
    static void sync(Context c, boolean dark) {
        if (!enabled(c)) return;
        SharedPreferences p = AppRepo.get(c).prefs;
        String want = dark ? "dark" : "light";
        if (want.equals(p.getString(K_APPLIED, null))) return;
        try {
            WallpaperManager.getInstance(c).setResource(dark ? R.drawable.wallpaper_dark : R.drawable.wallpaper_light,
                    WallpaperManager.FLAG_SYSTEM | WallpaperManager.FLAG_LOCK);
            AppRepo.get(c).save(p.edit().putString(K_APPLIED, want));
            Log.i(Hidden.TAG, "обои HSCar: " + want);
        } catch (Exception e) {
            Log.w(Hidden.TAG, "обои не установлены", e);
        }
    }

    /** Переключатель в настройках. Выключение — вернуть обои прошивки. */
    static void setEnabled(Context c, boolean on) {
        AppRepo r = AppRepo.get(c);
        r.save(r.prefs.edit().putBoolean(K_ON, on).remove(K_APPLIED));
        r.bg.execute(() -> {
            if (on) sync(c, Theme.dark);
            else try {
                WallpaperManager.getInstance(c).clear(WallpaperManager.FLAG_SYSTEM | WallpaperManager.FLAG_LOCK);
                Log.i(Hidden.TAG, "обои: возвращены обои прошивки");
            } catch (Exception e) { Log.w(Hidden.TAG, "обои не сброшены", e); }
        });
    }
}
