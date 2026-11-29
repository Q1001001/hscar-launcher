package ru.tbox.lite;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.util.Log;

import java.io.InputStream;
import java.io.OutputStream;

/**
 * Оверлеи ресурсов, встроенные в APK лаунчера (assets) и устанавливаемые им самим (системный uid):
 * <ul>
 * <li>{@code ru.tbox.navhide} → android: navigation_bar_width = 0 — убирает вендорскую навигационную панель
 *     («старый боковой док»), мелькавшую при переходах;</li>
 * <li>{@code ru.tbox.sysui} → SystemUI: quick_settings_min_num_tiles = 1 — в прошивке минимум 6 плиток шторки
 *     при 5 активных, из-за чего редактор быстрых настроек не давал ничего убрать. Ставится через adb
 *     (из приложения его отклоняет Play Protect); лаунчер только включает его, если он установлен.</li>
 * </ul>
 * Оба полностью вступают в силу после перезапуска SystemUI (перезагрузки).
 */
final class NavHide {
    static final String PKG = "ru.tbox.navhide";
    static final String PKG_SYSUI = "ru.tbox.sysui";
    private static final int VERSION = 1;
    static final String K_HIDE = "hide_navbar";

    private NavHide() { }

    static boolean wanted(Context c) { return AppRepo.get(c).prefs.getBoolean(K_HIDE, true); }

    static boolean installed(Context c) { return installed(c, PKG); }

    static boolean installed(Context c, String pkg) {
        try { return c.getPackageManager().getPackageInfo(pkg, 0).getLongVersionCode() >= VERSION; }
        catch (PackageManager.NameNotFoundException e) { return false; }
    }

    static Boolean enabled() { return enabled(PKG); }

    /** Состояние оверлея: true — включён, false — выключен, null — неизвестно / не установлен. */
    static Boolean enabled(String pkg) {
        try {
            Object info = om().getClass().getMethod("getOverlayInfo", String.class, int.class).invoke(om(), pkg, 0);
            return info == null ? null : (Boolean) info.getClass().getMethod("isEnabled").invoke(info);
        } catch (Throwable t) { return null; }
    }

    /** При запуске дока: поставить и включить нужные оверлеи, если их ещё нет. */
    static void ensure(Context c) {
        if (wanted(c) && !Boolean.TRUE.equals(enabled(PKG))) apply(c, true);
        // Оверлей шторки ставится отдельно через adb (extras/sysui.apk): установку из приложения отклоняет Play Protect.
        // Если он установлен — включаем.
        if (installed(c, PKG_SYSUI) && !Boolean.TRUE.equals(enabled(PKG_SYSUI))) {
            AppRepo.get(c).bg.execute(() -> setEnabled(PKG_SYSUI, true));
        }
    }

    /** Настройка «Убрать старую навигационную панель» (в фоне). */
    static void apply(final Context c, final boolean on) {
        AppRepo.get(c).save(AppRepo.get(c).prefs.edit().putBoolean(K_HIDE, on));
        AppRepo.get(c).bg.execute(() -> {
            if (on && !installFromAssets(c, "navhide.apk", PKG)) return;
            if (installed(c, PKG)) setEnabled(PKG, on);
        });
    }

    /** Установить оверлей из assets, если его нет. @return true — установлен. */
    private static boolean installFromAssets(Context c, String asset, String pkg) {
        if (installed(c, pkg)) return true;
        try {
            PackageInstaller pi = c.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            p.setAppPackageName(pkg);
            int id = pi.createSession(p);
            try (PackageInstaller.Session s = pi.openSession(id)) {
                try (InputStream in = c.getAssets().open(asset);
                     OutputStream out = s.openWrite(asset, 0, -1)) {
                    byte[] buf = new byte[16384];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                    s.fsync(out);
                }
                final String action = "ru.tbox.lite.OVERLAY_INSTALLED." + pkg;
                c.getApplicationContext().registerReceiver(new android.content.BroadcastReceiver() {
                    @Override public void onReceive(Context x, Intent i) {
                        Log.i(Hidden.TAG, "установка " + pkg + ": статус " + i.getIntExtra(PackageInstaller.EXTRA_STATUS, -99)
                                + " " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                        try { x.unregisterReceiver(this); } catch (RuntimeException ignored) { }
                    }
                }, new android.content.IntentFilter(action), Context.RECEIVER_NOT_EXPORTED);
                PendingIntent done = PendingIntent.getBroadcast(c, pkg.hashCode(),
                        new Intent(action).setPackage(c.getPackageName()), PendingIntent.FLAG_MUTABLE);
                s.commit(done.getIntentSender());
            }
        } catch (Exception e) {
            Log.w(Hidden.TAG, "установка оверлея " + pkg + " не удалась", e);
            return false;
        }
        // Установка асинхронная, перед ней Play Protect может проверять пакет десятки секунд.
        for (int i = 0; i < 120 && !installed(c, pkg); i++) sleep(250);
        boolean ok = installed(c, pkg);
        Log.i(Hidden.TAG, "оверлей " + pkg + (ok ? ": установлен" : ": не установился"));
        return ok;
    }

    private static void setEnabled(String pkg, boolean on) {
        try {
            Object om = om();
            om.getClass().getMethod("setEnabled", String.class, boolean.class, int.class).invoke(om, pkg, on, 0);
            if (on) om.getClass().getMethod("setHighestPriority", String.class, int.class).invoke(om, pkg, 0);
            Log.i(Hidden.TAG, "оверлей " + pkg + ": " + (on ? "включён" : "выключен"));
        } catch (Throwable t) {
            Log.w(Hidden.TAG, "OverlayManager недоступен", t);
        }
    }

    private static Object om() throws Exception {
        IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "overlay");
        return Class.forName("android.content.om.IOverlayManager$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
    }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }
}
