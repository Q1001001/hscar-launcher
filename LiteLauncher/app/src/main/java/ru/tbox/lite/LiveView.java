package ru.tbox.lite;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.graphics.PixelFormat;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SurfaceControl;
import android.view.SurfaceHolder;
import android.view.SurfaceView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Живое окно: приложение работает на собственном виртуальном дисплее, касания пересылаются на него.
 *
 * Основной режим — ЗЕРКАЛО: содержимое дисплея вставлено слоем-зеркалом (mirrorDisplay) внутрь слоя
 * этого SurfaceView. SurfaceFlinger рисует окна приложения сразу на экран, кадры не идут через наш процесс.
 * Дисплею всё же нужна поверхность — без неё SurfaceFlinger не регистрирует окна для ввода и касания
 * теряются. Поэтому даём заглушку 32×32 (ImageReader): её композиция почти бесплатна, буферы никто не читает.
 *
 * Запасной режим — КОПИЯ: дисплей рисует в поверхность SurfaceView (двойная композиция).
 */
final class LiveView extends SurfaceView implements SurfaceHolder.Callback {

    // Публичные: PUBLIC=1, OWN_CONTENT_ONLY=8. Скрытые: SUPPORTS_TOUCH=64, DESTROY_CONTENT_ON_REMOVAL=256, TRUSTED=1024.
    // PUBLIC — чтобы клавиатура (Gboard, чужой uid) могла открыть своё окно на этом дисплее: на частный дисплей
    // окна добавляет только владелец и приложения, запущенные на нём. Без PRESENTATION плееры его не выбирают.
    private static final int FLAGS = 1 | 8 | 64 | 256 | 1024;

    /** Зеркало не заработало один раз — дальше сразу копия (общий флаг процесса). */
    private static boolean sMirrorBroken;
    private static final ExecutorService sProbe = Executors.newSingleThreadExecutor();
    private static final ExecutorService sLaunch = Executors.newSingleThreadExecutor();

    private final ComponentName cn;
    private VirtualDisplay vd;
    private int displayId = -1;
    private boolean mirrorMode;

    private SurfaceControl mirror;
    private ImageReader sink;
    private static final int SINK = 32;
    private int curW, curH;          // размер виртуального дисплея (с учётом масштаба)
    /** Доля разрешения живого окна: 1 — полное, 0.75, 0.5. Меньше пикселей — меньше работы видеоядру и SurfaceFlinger. */
    private float scale = 1f;
    private final android.graphics.Matrix touchScale = new android.graphics.Matrix();

    private Runnable onFirstFrame;
    /** Задержка первого запуска приложения (после загрузки бокса — чтобы главная зона стартовала первой). */
    private long launchDelay;
    private boolean launched;

    void setLaunchDelay(long ms) { launchDelay = ms; }
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Bitmap probe;
    private long probeStart;

    LiveView(Context c, ComponentName cn) {
        super(c);
        this.cn = cn;
        getHolder().addCallback(this);
    }

    ComponentName component() { return cn; }

    /** Вызывается один раз, когда приложение нарисовало первый не чёрный кадр (или через 10 с). */
    void setOnFirstFrame(Runnable r) { onFirstFrame = r; }

    /**
     * Снимок текущего кадра окна (в фоне, ответ — на главном потоке). null — режим копии, нет поверхности или кадр пустой.
     * Нужен для заглушки при смене темы: приложение в зоне пересоздаётся и несколько секунд показывает чёрное.
     */
    void snapshot(final java.util.function.Consumer<Bitmap> cb) {
        final SurfaceControl sc = mirror;
        final int w = curW, h = curH;
        if (!mirrorMode || sc == null || w <= 0 || h <= 0) { cb.accept(null); return; }
        sProbe.execute(() -> {
            Bitmap b = Hidden.captureLayer(sc, w, h, 0.5f);
            if (b != null) {
                Bitmap small = Bitmap.createScaledBitmap(b, 16, 16, true);
                boolean ok = hasContent(small);
                small.recycle();
                if (!ok) { b.recycle(); b = null; }
            }
            final Bitmap res = b;
            ui.post(() -> cb.accept(res));
        });
    }

    /** Ждать кадра с содержимым (после пересоздания приложения в окне); первая проверка — через delayMs. */
    void awaitContent(Runnable r, long delayMs) {
        onFirstFrame = r;
        probeStart = SystemClock.uptimeMillis();
        ui.removeCallbacks(probeTick);
        ui.postDelayed(probeTick, delayMs);
    }

    // ---------------------------------------------------------------- поверхность

    @Override public void surfaceCreated(SurfaceHolder h) { }

    /** Сменить разрешение на лету (настройка «Разрешение живых окон»). */
    void setScale(float s) {
        s = Math.max(0.4f, Math.min(1f, s));
        if (Math.abs(s - scale) < 0.01f) return;
        scale = s;
        if (vd != null && getHolder().getSurface().isValid()) surfaceChanged(getHolder(), 0, getWidth(), getHeight());
    }

    @Override
    public void surfaceChanged(SurfaceHolder h, int format, int w0, int h0) {
        // Размер берём у самого вида: в режиме копии буфер поверхности уменьшен setFixedSize и w0/h0 — уже не размер окна.
        int vw = getWidth() > 0 ? getWidth() : w0, vh = getHeight() > 0 ? getHeight() : h0;
        int w = Math.max(1, Math.round(vw * scale)), hgt = Math.max(1, Math.round(vh * scale));
        // dpi уменьшаем вместе с размером: раскладка приложения в dp та же, просто рисуется в меньшее число пикселей.
        int dpi = Math.max(80, Math.round(getResources().getDisplayMetrics().densityDpi * scale));
        touchScale.setScale(w / (float) vw, hgt / (float) vh);
        boolean resized = w != curW || hgt != curH;
        curW = w; curH = hgt;
        if (vd == null) {
            DisplayManager dm = getContext().getSystemService(DisplayManager.class);
            mirrorMode = !sMirrorBroken;
            try {
                vd = dm.createVirtualDisplay("tbox-live-" + cn.getPackageName(), w, hgt, dpi,
                        mirrorMode ? sinkSurface() : h.getSurface(), FLAGS);
                displayId = vd.getDisplay().getDisplayId();
            } catch (RuntimeException e) {
                Log.e(Hidden.TAG, "Виртуальный дисплей не создан", e);
                return;
            }
            Hidden.imeInWindow(displayId);
        } else if (resized) {
            vd.resize(w, hgt, dpi);
        }

        if (mirrorMode && !showMirror()) {
            // Откат на копию — для этого окна и всех следующих.
            sMirrorBroken = true;
            mirrorMode = false;
            releaseMirror();
            Log.w(Hidden.TAG, "Зеркало недоступно, живые окна работают копированием кадров");
        }
        if (!mirrorMode) {
            // Копия: буфер поверхности размером с дисплей, SurfaceFlinger растянет его на окно.
            if (h.getSurfaceFrame().width() != w || h.getSurfaceFrame().height() != hgt) h.setFixedSize(w, hgt);
            vd.setSurface(h.getSurface());
        }
        Log.i(Hidden.TAG, "live display " + displayId + " " + w + "x" + hgt + " (" + Math.round(scale * 100) + "%)" + (mirrorMode ? " mirror" : " copy"));
        attach();
    }

    private android.view.Surface sinkSurface() {
        if (sink == null) sink = ImageReader.newInstance(SINK, SINK, PixelFormat.RGBA_8888, 2);
        return sink.getSurface();
    }

    /** Включить дисплей (поверхность-заглушка) и вставить зеркало в слой SurfaceView. */
    private boolean showMirror() {
        vd.setSurface(sinkSurface());
        if (mirror == null) mirror = Hidden.mirrorDisplay(displayId);
        if (mirror == null) return false;
        SurfaceControl parent = getSurfaceControl();
        if (parent == null || !parent.isValid()) return false;
        try {
            // Зеркало размером с виртуальный дисплей растягиваем на всё окно.
            float k = getWidth() > 0 && curW > 0 ? getWidth() / (float) curW : 1f / scale;
            float kv = getHeight() > 0 && curH > 0 ? getHeight() / (float) curH : 1f / scale;
            SurfaceControl.Transaction t = new SurfaceControl.Transaction()
                    .reparent(mirror, parent)
                    .setLayer(mirror, 1)
                    .setVisibility(mirror, true);
            if (k != 1f || kv != 1f) {
                try {
                    SurfaceControl.Transaction.class.getMethod("setMatrix", SurfaceControl.class,
                            float.class, float.class, float.class, float.class).invoke(t, mirror, k, 0f, 0f, kv);
                } catch (ReflectiveOperationException e) {
                    Log.w(Hidden.TAG, "setMatrix недоступен — живое окно в полном разрешении", e);
                    t.apply();
                    return false;
                }
            }
            t.apply();
            return true;
        } catch (RuntimeException e) {
            Log.w(Hidden.TAG, "Не удалось вставить зеркало", e);
            return false;
        }
    }

    private void releaseMirror() {
        if (mirror == null) return;
        try { new SurfaceControl.Transaction().reparent(mirror, null).apply(); mirror.release(); } catch (RuntimeException ignored) { }
        mirror = null;
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        // Главная скрыта: дисплей выключается, приложения на нём засыпают (onStop) и не тратят процессор.
        ui.removeCallbacks(probeTick);
        if (vd == null) return;
        if (mirrorMode) releaseMirror();
        vd.setSurface(null);
    }

    // ---------------------------------------------------------------- приложение

    /** Запустить (или вернуть) приложение в это окно. */
    void attach() {
        if (displayId < 0) return;
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(cn)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ActivityOptions o = ActivityOptions.makeBasic();
        o.setLaunchDisplayId(displayId);
        // Запуск — синхронный вызов в system_server (десятки мс под нагрузкой): не на UI-потоке,
        // иначе возврат на главную подтормаживает на каждом живом окне.
        final Bundle opts = o.toBundle();
        final Context ctx = getContext().getApplicationContext();
        final Runnable start = () -> sLaunch.execute(() -> {
            try { ctx.startActivity(i, opts); }
            catch (RuntimeException e) { Log.e(Hidden.TAG, "Запуск в живом окне не удался", e); }
        });
        if (!launched && launchDelay > 0) ui.postDelayed(() -> { if (displayId >= 0) start.run(); }, launchDelay);
        else start.run();
        launched = true;
        if (onFirstFrame != null) {
            probeStart = SystemClock.uptimeMillis();
            ui.removeCallbacks(probeTick);
            ui.postDelayed(probeTick, 300);
        }
    }

    /** Освободить дисплей; приложение на нём будет закрыто. */
    void release() {
        ui.removeCallbacks(probeTick);
        releaseMirror();
        if (vd != null) { vd.release(); vd = null; }
        if (sink != null) { sink.close(); sink = null; }
        displayId = -1;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (displayId < 0) return false;
        MotionEvent c = MotionEvent.obtain(e);   // координаты окна → координаты виртуального дисплея
        if (scale != 1f) c.transform(touchScale);
        Hidden.injectToDisplay(c, displayId);
        c.recycle();
        if (e.getActionMasked() == MotionEvent.ACTION_UP) ImeGuard.tapped(displayId);
        return true;
    }

    // ---------------------------------------------------------------- первый кадр

    private final Runnable probeTick = new Runnable() {
        @Override public void run() {
            if (onFirstFrame == null || vd == null) return;
            if (SystemClock.uptimeMillis() - probeStart > 10_000) { fireFirstFrame(); return; }
            if (mirrorMode) {
                final SurfaceControl sc = mirror;
                final int w = curW, h = curH;
                if (sc == null || w <= 0) { ui.postDelayed(this, 300); return; }
                sProbe.execute(() -> {
                    Bitmap b = Hidden.captureLayer(sc, w, h, 16f / Math.max(w, h));
                    final boolean ok = b != null && hasContent(b);
                    if (b != null) b.recycle();
                    ui.post(() -> { if (ok) fireFirstFrame(); else ui.postDelayed(probeTick, 300); });
                });
                return;
            }
            if (!getHolder().getSurface().isValid()) return;
            if (probe == null) probe = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
            try {
                PixelCopy.request(LiveView.this, probe, res -> {
                    if (res == PixelCopy.SUCCESS && hasContent(probe)) fireFirstFrame();
                    else ui.postDelayed(probeTick, 300);
                }, ui);
            } catch (RuntimeException e) { fireFirstFrame(); }
        }
    };

    private static boolean hasContent(Bitmap b) {
        for (int y = 0; y < b.getHeight(); y++)
            for (int x = 0; x < b.getWidth(); x++) {
                int c = b.getPixel(x, y);
                if (((c >> 16) & 0xFF) + ((c >> 8) & 0xFF) + (c & 0xFF) > 60) return true;
            }
        return false;
    }

    private void fireFirstFrame() {
        long up = SystemClock.elapsedRealtime();
        if (up < 180_000 && onFirstFrame != null)
            DiagLog.i("живое окно " + cn.getPackageName() + ": первый кадр, с загрузки " + String.format(java.util.Locale.ROOT, "%.1f", up / 1000f) + " с");
        ui.removeCallbacks(probeTick);
        Runnable r = onFirstFrame;
        onFirstFrame = null;
        if (r != null) r.run();
    }
}
