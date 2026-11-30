package ru.tbox.lite;

import android.app.role.RoleManager;
import android.content.Context;
import android.os.Process;
import android.os.UserHandle;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Страховка от циклических падений. HSCar — единственный лаунчер: если он падает сразу после запуска, система
 * перезапускает его снова и снова, и в машине без компьютера бокс остаётся без главного экрана.
 * При {@link #LIMIT} падениях за {@link #WINDOW_MS} включается штатный Launcher3 и становится лаунчером по умолчанию,
 * панель HSCar при загрузке не запускается («аварийный режим»). Вернуть HSCar — «Настройки HSCar → Система →
 * Сделать HSCar единственным» (или диалог при открытии HSCar из списка приложений).
 */
final class CrashGuard {
    static final int LIMIT = 3;
    static final long WINDOW_MS = 120_000;
    private static final String F_CRASHES = "crashes", F_SAFE = "safe_mode";

    private CrashGuard() { }

    static void install(final Context app) {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try { onCrash(app, e); } catch (Throwable ignored) { }
            if (prev != null) prev.uncaughtException(t, e);
            else { Process.killProcess(Process.myPid()); System.exit(10); }
        });
    }

    static boolean isSafeMode(Context c) { return new File(c.getFilesDir(), F_SAFE).exists(); }

    /** Причина аварийного режима (текст первой строки исключения) или null. */
    static String safeReason(Context c) {
        try { return new String(Files.readAllBytes(new File(c.getFilesDir(), F_SAFE).toPath()), StandardCharsets.UTF_8); }
        catch (Exception e) { return null; }
    }

    /** Пользователь вернул HSCar: снять аварийный режим и забыть падения. */
    static void clear(Context c) {
        new File(c.getFilesDir(), F_SAFE).delete();
        new File(c.getFilesDir(), F_CRASHES).delete();
    }

    private static void onCrash(Context c, Throwable e) {
        long now = System.currentTimeMillis();
        File f = new File(c.getFilesDir(), F_CRASHES);
        List<Long> ts = new ArrayList<>();
        try {
            for (String s : new String(Files.readAllBytes(f.toPath()), StandardCharsets.US_ASCII).split("\n"))
                if (!s.isEmpty()) { long t = Long.parseLong(s.trim()); if (now - t < WINDOW_MS) ts.add(t); }
        } catch (Exception ignored) { }
        ts.add(now);
        StringBuilder sb = new StringBuilder();
        for (long t : ts) sb.append(t).append('\n');
        write(f, sb.toString());
        Log.e(Hidden.TAG, "падение " + ts.size() + " из " + LIMIT + " за " + WINDOW_MS / 1000 + " с", e);
        DiagLog.crash(e);
        if (ts.size() >= LIMIT && !isSafeMode(c)) enterSafeMode(c, e);
    }

    private static void enterSafeMode(Context c, Throwable e) {
        String reason = String.valueOf(e).split("\n")[0];
        write(new File(c.getFilesDir(), F_SAFE), reason);
        new File(c.getFilesDir(), F_CRASHES).delete();
        Log.e(Hidden.TAG, "аварийный режим: включаю штатный лаунчер (" + reason + ")");
        HomeCtl.setEnabled(c, HomeCtl.QUICKSTEP, true);
        // Роль HOME — Launcher3. Ответ ждём в отдельном потоке: главный поток, возможно, и упал.
        final CountDownLatch done = new CountDownLatch(1);
        try {
            Consumer<Boolean> cb = ok -> { Log.i(Hidden.TAG, "роль HOME → Launcher3: " + ok); done.countDown(); };
            RoleManager.class.getMethod("addRoleHolderAsUser", String.class, String.class, int.class,
                    UserHandle.class, java.util.concurrent.Executor.class, Consumer.class)
                    .invoke(c.getSystemService(RoleManager.class), HomeCtl.ROLE_HOME, HomeCtl.QUICKSTEP, 0,
                            Process.myUserHandle(), Executors.newSingleThreadExecutor(), cb);
            done.await(3, TimeUnit.SECONDS);
        } catch (Throwable t) {
            Log.w(Hidden.TAG, "роль HOME не передана", t);
        }
    }

    private static void write(File f, String s) {
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(s.getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();               // питание могут выключить в любой момент
        } catch (Exception ignored) { }
    }
}
