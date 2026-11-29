package ru.tbox.lite;

import android.app.role.RoleManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Process;
import android.os.UserHandle;
import android.util.Log;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Лаунчер по умолчанию: роль HOME и отключение других лаунчеров.
 * Launcher3 (Quickstep) — ещё и системный обработчик жеста «свайп снизу»: его экран «Недавние»
 * мелькает при загрузке и при свайпе. Отключение убирает мелькание, но жест снизу перестаёт работать
 * (его заменяют кнопка «Домой» и свайп вверх по панели HSCar).
 */
final class HomeCtl {
    static final String ROLE_HOME = "android.app.role.HOME";
    static final String QUICKSTEP = "com.android.launcher3";
    /**
     * Никогда не показываем и не отключаем: у этих пакетов есть служебные (обычно выключенные) HOME-компоненты —
     * мастер настройки, рабочий профиль, FallbackHome для загрузки. Их отключение сломает систему.
     */
    private static final java.util.Set<String> NEVER = new java.util.HashSet<>(java.util.Arrays.asList(
            "android", "com.android.settings", "com.android.systemui", "com.android.managedprovisioning",
            "com.android.provision", "com.google.android.gms", "com.google.android.setupwizard",
            "com.google.android.apps.restore", "com.android.car.settings"));

    static final class Entry {
        String pkg, label;
        boolean enabled;
    }

    private HomeCtl() { }

    static boolean isDefault(Context c) {
        try { return c.getSystemService(RoleManager.class).isRoleHeld(ROLE_HOME); }
        catch (RuntimeException e) { return false; }
    }

    /**
     * Другие лаунчеры: активные сейчас (HOME-компонент включён) и те, что отключены целиком на уровне пакета
     * (так их отключает HSCar). Пакеты, у которых HOME-компонент выключен, а сам пакет работает, — не лаунчеры.
     */
    static List<Entry> others(Context c) {
        PackageManager pm = c.getPackageManager();
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        Map<String, Entry> out = new LinkedHashMap<>();
        for (ResolveInfo ri : pm.queryIntentActivities(home, 0)) add(c, pm, out, ri, true);
        int flags = PackageManager.MATCH_DISABLED_COMPONENTS | PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS;
        for (ResolveInfo ri : pm.queryIntentActivities(home, flags)) {
            if (!isPackageDisabled(pm, ri.activityInfo.packageName)) continue;
            add(c, pm, out, ri, false);
        }
        return new ArrayList<>(out.values());
    }

    private static void add(Context c, PackageManager pm, Map<String, Entry> out, ResolveInfo ri, boolean enabled) {
        String pkg = ri.activityInfo.packageName;
        if (pkg.equals(c.getPackageName()) || NEVER.contains(pkg) || out.containsKey(pkg)) return;
        Entry e = new Entry();
        e.pkg = pkg;
        e.label = String.valueOf(ri.loadLabel(pm));
        e.enabled = enabled;
        out.put(pkg, e);
    }

    private static boolean isPackageDisabled(PackageManager pm, String pkg) {
        try {
            int s = pm.getApplicationEnabledSetting(pkg);
            return s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
                    || s == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER;
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Включить/отключить пакет. @return null — успешно, иначе текст ошибки. */
    static String setEnabled(Context c, String pkg, boolean on) {
        if (NEVER.contains(pkg) || pkg.equals(c.getPackageName())) return "системный пакет";
        try {
            c.getPackageManager().setApplicationEnabledSetting(pkg,
                    on ? PackageManager.COMPONENT_ENABLED_STATE_DEFAULT : PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, 0);
            Log.i(Hidden.TAG, (on ? "включён " : "отключён ") + pkg);
            return null;
        } catch (RuntimeException e) {
            Log.w(Hidden.TAG, "setApplicationEnabledSetting " + pkg, e);
            return e.getMessage();
        }
    }

    /** Сделать HSCar лаунчером по умолчанию (роль HOME, системный API через рефлексию). */
    static void makeDefault(Context c, Consumer<Boolean> done) {
        RoleManager rm = c.getSystemService(RoleManager.class);
        Executor ex = c.getMainExecutor();
        Consumer<Boolean> cb = ok -> { Log.i(Hidden.TAG, "роль HOME: " + ok); done.accept(ok); };
        try {
            RoleManager.class.getMethod("addRoleHolderAsUser", String.class, String.class, int.class,
                    UserHandle.class, Executor.class, Consumer.class)
                    .invoke(rm, ROLE_HOME, c.getPackageName(), 0, Process.myUserHandle(), ex, cb);
        } catch (Throwable t) {
            Log.w(Hidden.TAG, "addRoleHolderAsUser", t);
            done.accept(false);
        }
    }
}
