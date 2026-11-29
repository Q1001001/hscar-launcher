package ru.tbox.lite;

import android.app.Application;

/** Процесс лаунчера: первым делом — страховка от циклических падений. */
public class HSCarApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        CrashGuard.install(this);
        Motion.enable();
    }
}
