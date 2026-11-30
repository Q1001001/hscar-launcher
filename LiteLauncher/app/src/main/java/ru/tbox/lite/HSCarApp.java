package ru.tbox.lite;

import android.app.Application;
import android.content.Context;
import android.os.UserManager;

/**
 * Процесс лаунчера: первым делом — страховка от циклических падений.
 *
 * Главная (MainActivity) помечена directBootAware: Android запускает её ещё до разблокировки хранилища
 * пользователя — вместо системной заглушки FallbackHome с надписью «Запуск телефона…». До разблокировки
 * недоступны настройки и файлы приложения, поэтому журнал и CrashGuard включаются только после неё (lateInit).
 */
public class HSCarApp extends Application {
    private static boolean inited;

    @Override
    public void onCreate() {
        super.onCreate();
        Motion.enable();
        if (unlocked(this)) lateInit(this);
    }

    static boolean unlocked(Context c) {
        UserManager um = c.getSystemService(UserManager.class);
        return um == null || um.isUserUnlocked();
    }

    /** Всё, чему нужно хранилище пользователя. Один раз за процесс. */
    static synchronized void lateInit(Context c) {
        if (inited) return;
        inited = true;
        Context app = c.getApplicationContext();
        DiagLog.init(app);
        CrashGuard.install(app);
    }
}
