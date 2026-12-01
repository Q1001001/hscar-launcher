package ru.tbox.lite;

import android.app.AlertDialog;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Док слева поверх всех приложений: дата, время, значки сети, до 7 избранных, «Домой».
 * Окно резервирует место как навигационная панель, поэтому приложения раскладываются правее.
 */
public class DockService extends Service {

    static final int WIDTH_DP = 96;

    private static DockService sInstance;

    private WindowManager wm;
    private AppRepo repo;
    private View dock, spacer;
    private LinearLayout favBox;
    private FavScroll favScroll;
    private Glyphs.Home home;
    private Glyphs.Net cellIcon, wifiIcon;
    private TextView cellLabel, wifiLabel;
    private Glyphs.ThemeBtn themeBtn;
    private LinearLayout playerBox;
    private Glyphs.Media playBtn, nextBtn;
    private MediaCtl media;
    private TextClock date, time;
    private NetStatus net;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int tick;
    /** Опрос сети раз в 2 с; при «поиске» — тик 500 мс для мигания. */
    private final Runnable netTick = new Runnable() {
        @Override public void run() {
            if (tick % 4 == 0 && net.refresh()) {
                cellIcon.set(net.cell, net.cellLevel);
                wifiIcon.set(net.wifi, net.wifiLevel);
                cellLabel.setText(net.cell == NetStatus.OFF ? "" : net.cell == NetStatus.SEARCH ? "поиск" : net.cellType);
                wifiLabel.setText(net.wifi == NetStatus.OFF ? "" : net.wifi == NetStatus.SEARCH ? "поиск" : net.wifiBand);
            }
            boolean searching = net.cell == NetStatus.SEARCH || net.wifi == NetStatus.SEARCH;
            if (searching) {
                boolean on = tick % 2 == 0;
                cellIcon.blink(on);
                wifiIcon.blink(on);
                tick++;
                ui.postDelayed(this, 500);
            } else {
                tick = 4;                 // следующий тик — сразу опрос
                ui.postDelayed(this, 2000);
            }
        }
    };
    private final Runnable onRepo = this::renderFavs;
    private float dp;
    /** Последнее состояние «Домой» — чтобы восстановить его при перестройке дока. */
    private static boolean lastOnDash, lastEditing;
    /** Размер экрана и плотность, под которые построен док (прошивка меняет их под экран магнитолы). */
    private String geometry;

    static void ensureRunning(android.content.Context c) {
        try { c.startService(new Intent(c, DockService.class)); }
        catch (RuntimeException e) { Log.w(Hidden.TAG, "Не удалось запустить док", e); }
    }

    /** Лаунчер сообщает, показана ли главная (тогда «Домой» рисуется сеткой) и включён ли режим настройки. */
    static void setOnDashboard(boolean onDashboard, boolean editing) {
        lastOnDash = onDashboard; lastEditing = editing;
        if (sInstance != null && sInstance.home != null) { sInstance.home.showGrid(onDashboard); sInstance.home.setEditing(editing); }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        // Аварийный режим (CrashGuard): панель не поднимаем, даже если система перезапускает службу (START_STICKY).
        if (CrashGuard.isSafeMode(this)) { safe = true; stopSelf(); return; }
        sInstance = this;
        dp = getResources().getDisplayMetrics().density;
        Theme.update(this);
        dockDark = Theme.dark;
        wm = getSystemService(WindowManager.class);
        repo = AppRepo.get(this);
        net = new NetStatus(this);
        addDock();
        geometry = geometry();
        Motion.enable();      // после создания окна система вернула процессу свой масштаб (0)
        Hidden.systemBars(this, hideSystemBars(this));
        // Старая панель SystemUI: оверлей из assets ставится и включается при первом запуске (дальше — по настройке).
        NavHide.ensure(this);
        android.content.IntentFilter tf = new android.content.IntentFilter(Intent.ACTION_TIME_TICK);
        tf.addAction(Intent.ACTION_TIME_CHANGED);
        tf.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(timeRx, tf);
        registerNaviWatch();
        ThemeAuto.evaluate(this);
        media = new MediaCtl(this, this::showMedia);
        media.start();
        media.maybeResume();
        try { getContentResolver().registerContentObserver(Settings.System.getUriFor(Theme.SYS_KEY), false, dayNightObs); }
        catch (RuntimeException e) { DiagLog.w("наблюдение за ночным режимом", e); }
        Theme.syncCarSwitch(this);      // сигнал магнитолы — только в «По расписанию» с источником «Магнитола»
        Boolean carRun = BoxMode.carRunning();
        DiagLog.i("панель запущена: режим " + (carRun == null ? "?" : carRun ? "машина" : "отладка")
                + " (выбран " + (BoxMode.carSelected() ? "машина" : "отладка") + "), " + PerfCtl.freqSummary()
                + ", тема " + (Theme.dark ? "тёмная" : "светлая") + ", источник " + (Theme.carSource(this) ? "магнитола" : "HSCar"));
        if (android.os.SystemClock.elapsedRealtime() < 5 * 60_000L) ui.postDelayed(DiagLog::bootTimeline, 60_000);
        final boolean wpDark = dockDark;
        repo.bg.execute(() -> Wallpaper.sync(DockService.this, wpDark));   // обои под тему (только если ещё не стоят)
        // Частоты процессора в режиме «Машина» (скрипт прошивки закрепляет их при загрузке): сразу после загрузки — с паузой.
        long freqDelay = android.os.SystemClock.elapsedRealtime() < 3 * 60_000L ? 30_000L : 500L;
        ui.postDelayed(() -> repo.bg.execute(() -> PerfCtl.applyCarFreq(DockService.this)), freqDelay);
        repo.bg.execute(() -> {             // срок сертификата Android Auto — в журнал при каждом запуске панели
            boolean[] w = new boolean[1];
            String c = BoxMode.aaCertSummary(w);
            DiagLog.i((w[0] ? "ВНИМАНИЕ: " : "") + c);
        });
        BoxMode.trialOnBoot(this);      // пробный Android Auto: ждать подтверждения, иначе вернуть CarPlay
        ui.post(netTick);
        repo.addListener(onRepo);
        Theme.addListener(onTheme);
        repo.ensureLoaded();
    }

    private boolean safe;

    @Override public int onStartCommand(Intent i, int f, int id) { return safe ? START_NOT_STICKY : START_STICKY; }
    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onDestroy() {
        if (safe) { super.onDestroy(); return; }
        repo.removeListener(onRepo);
        Theme.removeListener(onTheme);
        try { unregisterReceiver(timeRx); } catch (RuntimeException ignored) { }
        try { unregisterReceiver(naviRx); } catch (RuntimeException ignored) { }
        try { getContentResolver().unregisterContentObserver(dayNightObs); } catch (RuntimeException ignored) { }
        if (media != null) media.stop();
        appArea.release();
        if (dock != null) try { wm.removeView(dock); } catch (RuntimeException ignored) { }
        if (spacer != null) try { wm.removeView(spacer); } catch (RuntimeException ignored) { }
        ui.removeCallbacks(netTick);
        sInstance = null;
        super.onDestroy();
    }

    private int px(float v) { return Math.round(v * dp); }

    /** «1920x1080@202»: реальный размер экрана и плотность. */
    private String geometry() { return geometry(this); }

    static String geometry(android.content.Context c) {
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        // Через контекст приложения: в активности «реальный» размер — это область приложений (без дока).
        c.getApplicationContext().getSystemService(android.hardware.display.DisplayManager.class)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealMetrics(dm);
        return dm.widthPixels + "x" + dm.heightPixels + "@" + c.getResources().getConfiguration().densityDpi;
    }

    /**
     * Размер экрана или плотность сменились на ходу (sdCarplaySvc подстраивает их под экран магнитолы):
     * док построен в старых пикселях, а область приложений сдвинута по старой ширине — строим заново.
     */
    private void rebuildDock() {
        appArea.release();
        if (dock != null) try { wm.removeView(dock); } catch (RuntimeException ignored) { }
        if (spacer != null) try { wm.removeView(spacer); } catch (RuntimeException ignored) { }
        dock = null; spacer = null; favsShown = null;
        dp = getResources().getDisplayMetrics().density;
        addDock();
        Motion.enable();
        if (home != null) { home.showGrid(lastOnDash); home.setEditing(lastEditing); }
        cellIcon.set(net.cell, net.cellLevel);
        wifiIcon.set(net.wifi, net.wifiLevel);
        cellLabel.setText(net.cell == NetStatus.OFF ? "" : net.cell == NetStatus.SEARCH ? "поиск" : net.cellType);
        wifiLabel.setText(net.wifi == NetStatus.OFF ? "" : net.wifi == NetStatus.SEARCH ? "поиск" : net.wifiBand);
        if (media != null) showMedia(media.current());
    }

    static final String K_HIDE_BARS = "hide_system_bars";

    /** Режим темы сменился в настройках — обновить значок кнопки (луна/солнце/«A»). */
    static void refreshThemeButton() {
        if (sInstance != null && sInstance.themeBtn != null) sInstance.themeBtn.invalidate();
    }

    static boolean hideSystemBars(android.content.Context c) { return AppRepo.get(c).prefs.getBoolean(K_HIDE_BARS, true); }

    /** Переключатель из настроек: применяет сразу (флаги держит процесс дока). */
    static void setHideSystemBars(android.content.Context c, boolean hide) {
        AppRepo.get(c).save(AppRepo.get(c).prefs.edit().putBoolean(K_HIDE_BARS, hide));
        Hidden.systemBars(sInstance != null ? sInstance : c, hide);
    }

    private TextView netLabel() {
        TextView t = new TextView(this);
        t.setTextSize(11);
        t.setTextColor(Theme.DIM);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setIncludeFontPadding(false);
        return t;
    }

    private LinearLayout netColumn(View icon, TextView label) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER_HORIZONTAL);
        c.addView(icon, new LinearLayout.LayoutParams(px(30), px(26)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = px(3);
        c.addView(label, lp);
        return c;
    }

    /** Смена дня/ночи: перекрасить док. */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration nc) {
        super.onConfigurationChanged(nc);
        // Своё состояние: Theme общая на процесс, её мог уже обновить лаунчер.
        String g = geometry();
        if (dock != null && !g.equals(geometry)) {
            DiagLog.i("экран: " + geometry + " → " + g + ", панель перестроена");
            geometry = g;
            rebuildDock();
        }
        boolean d = Theme.isNight(nc);
        if (d != dockDark) {
            MediaCtl.holdPaused(this, "конфигурация");
            dockDark = d; Theme.update(this); recolor(); repo.bg.execute(() -> Wallpaper.sync(this, d));
            DiagLog.i("ночной режим системы: " + (d ? "ночь" : "день"));
        }
    }

    private boolean dockDark = true;
    private final Runnable onTheme = this::recolor;

    private void recolor() {
        if (dock == null) return;
        dock.setBackgroundColor(Theme.PANEL);
        date.setTextColor(Theme.DIM);
        time.setTextColor(Theme.FG);
        home.invalidate();
        themeBtn.invalidate();
        playBtn.invalidate();
        nextBtn.invalidate();
        cellIcon.invalidate();
        wifiIcon.invalidate();
        cellLabel.setTextColor(Theme.DIM);
        wifiLabel.setTextColor(Theme.DIM);
    }

    /** Нажатие — светлая/тёмная; удержание — автоматически по времени суток. */
    private void toggleTheme() {
        Theme.setMode(this, Theme.dark ? Theme.LIGHT : Theme.DARK);
        themeBtn.invalidate();
    }

    private void autoTheme() {
        themeBtn.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        Theme.setMode(this, Theme.AUTO);
        themeBtn.invalidate();
        Toast.makeText(this, "Тема по расписанию: светлая " + ThemeAuto.hhmm(ThemeAuto.start(this)) + "–" + ThemeAuto.hhmm(ThemeAuto.end(this))
                + (ThemeAuto.sunAuto(this) ? " (по восходу и закату)" : ""), Toast.LENGTH_LONG).show();
    }

    /** Раз в минуту и при смене времени/пояса — расписание темы (только в режиме «авто», дёшево). */
    private final android.content.BroadcastReceiver timeRx = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) {
            if (Intent.ACTION_TIME_TICK.equals(i.getAction())) DiagLog.tick(DockService.this, mediaDesc());
            ThemeAuto.evaluate(DockService.this);
            if (themeBtn != null) themeBtn.invalidate();
        }
    };

    // ---------------------------------------------------------------- шторка по жесту дока

    private long shadeOpenedAt;

    /** Свайп вниз по доку: системная шторка; по её закрытии жест сверху экрана снова заблокирован. */
    private void openShade() {
        boolean keep = hideSystemBars(this);
        Hidden.openShade(this, keep);
        if (!keep) return;
        // Док выше шторки в системном порядке окон и закрыл бы её левый край — прячем на время,
        // но не раньше, чем шторка начнёт выезжать (иначе на её месте мелькает пустая полоса).
        shadeOpenedAt = System.currentTimeMillis();
        ui.removeCallbacks(shadeWatch);
        ui.postDelayed(() -> setDockShown(false), 180);
        ui.postDelayed(shadeWatch, 400);
    }

    private void setDockShown(boolean on) {
        if (dock == null) return;
        boolean now = dock.getVisibility() == View.VISIBLE && dock.getAlpha() > 0.5f;
        if (now == on) return;
        dock.animate().cancel();
        if (on) { dock.setVisibility(View.VISIBLE); dock.animate().alpha(1f).setDuration(120).start(); }
        else dock.animate().alpha(0f).setDuration(100).withEndAction(() -> dock.setVisibility(View.INVISIBLE)).start();
    }

    /**
     * Опрос состояния шторки (журнал событий 27500/27501, в фоне, раз в 250 мс). Док возвращается сразу, как только
     * шторка закрыта; блокировка жеста сверху — только через 1,2 с без повторного открытия (редактор плиток
     * кратко «закрывает» шторку посреди работы).
     */
    private final Runnable shadeWatch = new Runnable() {
        @Override public void run() {
            final long since = shadeOpenedAt;
            repo.bg.execute(() -> {
                long age = Hidden.shadeHiddenFor(since);   // -1 — открыта (или ещё нет событий)
                boolean timeout = System.currentTimeMillis() - since > 10 * 60_000L;
                ui.post(() -> {
                    if (since != shadeOpenedAt) return;
                    if (timeout || age > 1200) {
                        Hidden.systemBars(DockService.this, hideSystemBars(DockService.this));
                        setDockShown(true);
                        return;
                    }
                    if (age >= 0) setDockShown(true);
                    else if (System.currentTimeMillis() - since > 400) setDockShown(false);
                    ui.postDelayed(shadeWatch, 250);
                });
            });
        }
    };

    /** Корневой вид дока: свайп вверх — открытые приложения, свайп вниз — шторка уведомлений. */
    private final class DockRoot extends LinearLayout {
        private final int trigger = px(70);
        private float x0, y0;
        private boolean fired, inFavScroll;

        DockRoot() { super(DockService.this); }

        @Override
        public boolean onInterceptTouchEvent(android.view.MotionEvent e) { return check(e); }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) { check(e); return true; }

        private boolean hit(View v, android.view.MotionEvent e) {
            int[] at = new int[2];
            v.getLocationOnScreen(at);
            float x = e.getRawX(), y = e.getRawY();
            return x >= at[0] && x < at[0] + v.getWidth() && y >= at[1] && y < at[1] + v.getHeight();
        }

        private boolean check(android.view.MotionEvent e) {
            switch (e.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX(); y0 = e.getRawY(); fired = false;
                    // Избранное не помещается — вертикальный свайп по нему прокручивает список, а не открывает
                    // «Открытые приложения»/шторку (они остаются на часах, значках сети и нижних кнопках).
                    inFavScroll = favScroll != null && favScroll.scrollable() && hit(favScroll, e);
                    return false;
                case android.view.MotionEvent.ACTION_MOVE: {
                    if (inFavScroll) return false;
                    float dy = y0 - e.getRawY(), dx = Math.abs(e.getRawX() - x0);
                    if (!fired && Math.abs(dy) > trigger && Math.abs(dy) > dx * 1.5f) {
                        fired = true;
                        performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM);
                        if (dy > 0) RecentsActivity.open(DockService.this); else openShade();
                    }
                    return fired;
                }
                default:
                    return fired;
            }
        }
    }

    private void addDock() {
        LinearLayout p = new DockRoot();
        p.setOrientation(LinearLayout.VERTICAL);
        p.setGravity(Gravity.CENTER_HORIZONTAL);
        p.setBackgroundColor(Theme.PANEL);
        p.setPadding(px(6), px(12), px(6), px(8));

        date = new TextClock(this);
        date.setFormat24Hour("dd.MM");
        date.setFormat12Hour("dd.MM");
        date.setTextColor(Theme.DIM);
        date.setTextSize(18);
        date.setGravity(Gravity.CENTER);
        date.setMaxLines(1);
        p.addView(date, new LinearLayout.LayoutParams(-1, -2));

        time = new TextClock(this);
        time.setFormat24Hour("HH:mm");
        time.setFormat12Hour("HH:mm");
        time.setTextColor(Theme.FG);
        time.setTypeface(Typeface.DEFAULT_BOLD);
        time.setGravity(Gravity.CENTER);
        time.setMaxLines(1);
        // 28sp в 96dp может не влезть — ужимается автоматически, но не меньше 20sp.
        time.setAutoSizeTextTypeUniformWithConfiguration(20, 28, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        p.addView(time, new LinearLayout.LayoutParams(-1, px(40)));

        // Значки сети, под ними подписи: тип мобильной сети (LTE, 3G…) и диапазон Wi-Fi.
        LinearLayout status = new LinearLayout(this);
        status.setOrientation(LinearLayout.HORIZONTAL);
        status.setGravity(Gravity.CENTER_HORIZONTAL);
        cellIcon = new Glyphs.Net(this, false);
        wifiIcon = new Glyphs.Net(this, true);
        cellLabel = netLabel();
        wifiLabel = netLabel();
        status.addView(netColumn(cellIcon, cellLabel), new LinearLayout.LayoutParams(0, -2, 1f));
        status.addView(netColumn(wifiIcon, wifiLabel), new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.topMargin = px(6);
        p.addView(status, slp);

        favBox = new LinearLayout(this);
        favBox.setOrientation(LinearLayout.VERTICAL);
        favBox.setGravity(Gravity.CENTER_VERTICAL);
        favBox.setPadding(0, px(8), 0, px(8));
        // Избранное прокручивается, если не помещается (маленький экран магнитолы); помещается — стоит по центру.
        favScroll = new FavScroll();
        favScroll.addView(favBox, new FrameLayout.LayoutParams(-1, -2));
        // Пересборка — после раскладки: дочерние виды, добавленные посреди layout, не раскладываются (пустая панель).
        favScroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> { if (b - t != ob - ot) favScroll.post(this::renderFavs); });
        p.addView(favScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Мини-плеер: появляется, когда есть плеер (играет или на паузе). Удержание — открыть плеер.
        playerBox = new LinearLayout(this);
        playerBox.setOrientation(LinearLayout.HORIZONTAL);
        playerBox.setGravity(Gravity.CENTER);
        playBtn = new Glyphs.Media(this, Glyphs.Media.PLAY);
        nextBtn = new Glyphs.Media(this, Glyphs.Media.NEXT);
        playBtn.setOnClickListener(v -> { media.playPause(); v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); });
        nextBtn.setOnClickListener(v -> { media.next(); v.performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY); });
        playBtn.setOnLongClickListener(v -> { media.open(); return true; });
        nextBtn.setOnLongClickListener(v -> { media.open(); return true; });
        Motion.press(playBtn, 0.85f);
        Motion.press(nextBtn, 0.85f);
        playerBox.addView(playBtn, new LinearLayout.LayoutParams(0, px(48), 1f));
        playerBox.addView(nextBtn, new LinearLayout.LayoutParams(0, px(48), 1f));
        playerBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.bottomMargin = px(6);
        p.addView(playerBox, plp);

        themeBtn = new Glyphs.ThemeBtn(this);
        themeBtn.setOnClickListener(v -> toggleTheme());
        themeBtn.setOnLongClickListener(v -> { autoTheme(); return true; });
        Motion.press(themeBtn, 0.85f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(px(48), px(44));
        tlp.bottomMargin = px(4);
        p.addView(themeBtn, tlp);

        home = new Glyphs.Home(this);
        home.setOnClickListener(v -> onHome());
        home.setOnLongClickListener(v -> { onHomeLong(); return true; });
        Motion.press(home, 0.88f);
        p.addView(home, new LinearLayout.LayoutParams(px(56), px(56)));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                px(WIDTH_DP), WindowManager.LayoutParams.MATCH_PARENT,
                TYPE_NAVIGATION_BAR_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.OPAQUE);
        lp.gravity = Gravity.LEFT | Gravity.TOP;
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        lp.setTitle("TboxDock");

        dock = p;
        try { wm.addView(dock, lp); }
        catch (RuntimeException e) { Log.e(Hidden.TAG, "Окно дока не добавлено", e); dock = null; }

        // Место под док: область приложений сдвигается правее дока (работает и для полноэкранных приложений).
        // Окно-распорка с отступами навигационной панели — только запасной вариант: вместе со сдвигом области
        // оно давало артефакт — сжатую копию дока справа от него во время анимации системных панелей.
        if (dock != null && !appArea.apply(this, px(WIDTH_DP))) addSpacer();
    }

    private void addSpacer() {
        WindowManager.LayoutParams sp = new WindowManager.LayoutParams(
                px(WIDTH_DP), WindowManager.LayoutParams.MATCH_PARENT,
                TYPE_NAVIGATION_BAR_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSPARENT);
        sp.gravity = Gravity.LEFT | Gravity.TOP;
        sp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        sp.setTitle("TboxDockInsets");
        Hidden.provideLeftInsets(sp, px(WIDTH_DP));
        spacer = new View(this);
        try { wm.addView(spacer, sp); }
        catch (RuntimeException e) { Log.e(Hidden.TAG, "Окно-распорка не добавлено", e); spacer = null; }
    }

    private final Hidden.AppArea appArea = new Hidden.AppArea();

    /** @hide WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL = FIRST_SYSTEM_WINDOW + 24. */
    private static final int TYPE_NAVIGATION_BAR_PANEL = WindowManager.LayoutParams.FIRST_SYSTEM_WINDOW + 24;

    private void renderFavs() {
        if (favBox == null || favScroll == null) return;
        int h = favScroll.getHeight() - favBox.getPaddingTop() - favBox.getPaddingBottom();
        if (h <= 0) { favScroll.post(this::renderFavs); return; }
        List<String> favs = repo.favs();
        int max = repo.favMax();
        // Шаг ячеек считаем от настроенного числа мест (а не от занятых) — расстояние одинаковое и предсказуемое.
        // Значок не больше 52dp, между значками не меньше 22dp — чтобы на ходу не задеть соседний.
        // Значок всегда ICON_DP (как кнопка списка приложений) — на маленьком экране не мельчает, чтобы попадать
        // на ходу. Ячейка — от настроенного числа мест, но не меньше значка с зазором; не поместились — прокрутка.
        int icon = px(ICON_DP);
        int slot = Math.max(px(ICON_DP + 20), Math.min(px(96), h / max));
        // Не пересобираем избранное, если оно не изменилось (иначе док мигает при каждом обновлении списка).
        StringBuilder sig = new StringBuilder().append(max).append('/').append(slot).append(':');
        for (String k : favs) { AppRepo.App a = repo.byKey.get(k); sig.append(k).append(a != null && a.icon != null ? '+' : '-').append('|'); }
        if (sig.toString().equals(favsShown)) return;
        boolean first = favsShown == null;
        favsShown = sig.toString();
        favBox.removeAllViews();
        if (!first) { favBox.setAlpha(0f); favBox.animate().alpha(1f).setDuration(200).start(); }
        // Только реальные избранные; группа стоит по центру панели по вертикали.
        for (int i = 0; i < favs.size() && i < max; i++) {
            final AppRepo.App a = repo.byKey.get(favs.get(i));
            if (a == null) continue;
            FrameLayout cell = new FrameLayout(this);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (a.icon != null) iv.setImageBitmap(a.icon);
            iv.setContentDescription(a.label);
            cell.addView(iv, new FrameLayout.LayoutParams(icon, icon, Gravity.CENTER));
            // Касание — по всей ячейке (крупная цель), но соседние ячейки не перекрываются.
            cell.setOnClickListener(v -> launch(a));
            cell.setOnLongClickListener(v -> { favMenu(a); return true; });
            Motion.press(cell);
            favBox.addView(cell, new LinearLayout.LayoutParams(-1, slot));
        }
        favScroll.scrollTo(0, 0);
    }

    /** Значок избранного — в размер кнопки списка приложений (её окно 56dp, рисунок с полями). */
    private static final int ICON_DP = 44;

    /**
     * Прокрутка избранного. Когда значки не помещаются, края списка затухают, а сверху/снизу появляется стрелка —
     * в ту сторону, куда ещё можно листать.
     */
    private final class FavScroll extends android.widget.ScrollView {
        private final android.graphics.Paint arrow = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();

        FavScroll() {
            super(DockService.this);
            setFillViewport(true);                 // помещается — favBox растянут, значки по центру
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            arrow.setStyle(android.graphics.Paint.Style.STROKE);
            arrow.setStrokeWidth(px(2.5f));
            arrow.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            arrow.setStrokeJoin(android.graphics.Paint.Join.ROUND);
        }

        boolean scrollable() { return canScrollVertically(1) || canScrollVertically(-1); }

        @Override protected void onScrollChanged(int l, int t, int ol, int ot) { super.onScrollChanged(l, t, ol, ot); invalidate(); }

        private final android.graphics.Paint fade = new android.graphics.Paint();

        @Override
        protected void dispatchDraw(android.graphics.Canvas c) {
            super.dispatchDraw(c);
            // Край, за которым есть ещё значки: затухание в цвет панели и стрелка поверх (видна и на значке).
            float cx = getWidth() / 2f, w = px(10), hh = px(5), top = getScrollY(), f = px(34);
            float[] stops = { 0f, 0.4f, 1f };   // у края сплошная полоса под стрелку, дальше затухание
            int solid = Theme.PANEL, clear = Theme.PANEL & 0x00FFFFFF;
            arrow.setColor(Theme.ICON);
            if (canScrollVertically(-1)) {
                fade.setShader(new android.graphics.LinearGradient(0, top, 0, top + f, new int[]{ solid, solid, clear }, stops, android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(0, top, getWidth(), top + f, fade);
                chevron(c, cx, top + px(7), w, -hh);
            }
            if (canScrollVertically(1)) {
                float b = top + getHeight();
                fade.setShader(new android.graphics.LinearGradient(0, b, 0, b - f, new int[]{ solid, solid, clear }, stops, android.graphics.Shader.TileMode.CLAMP));
                c.drawRect(0, b - f, getWidth(), b, fade);
                chevron(c, cx, b - px(7), w, hh);
            }
        }

        /** Галочка ∧/∨ с центром в (cx, cy); dy < 0 — вверх. */
        private void chevron(android.graphics.Canvas c, float cx, float cy, float w, float dy) {
            path.reset();
            path.moveTo(cx - w, cy - dy / 2);
            path.lineTo(cx, cy + dy / 2);
            path.lineTo(cx + w, cy - dy / 2);
            c.drawPath(path, arrow);
        }
    }

    private String mediaDesc() {
        android.media.session.MediaController c = media == null ? null : media.current();
        if (c == null) return null;
        return c.getPackageName() + (MediaCtl.isPlaying(c) ? " играет" : " пауза");
    }

    // ---------------------------------------------------------------- навигация для CarPlay / приборной панели

    /**
     * Штатное приложение прошивки принимает данные навигации стандартным вещанием автонавигаторов
     * (AUTONAVI_STANDARD_BROADCAST_SEND/RECV: манёвр, расстояния, улица) и отдаёт их службе CarPlay для магнитолы
     * и приборной панели. Пишем в журнал всё, что по нему проходит: так видно, что именно бокс передаёт и в каком
     * виде числа (запятая или точка). Одинаковые сообщения подряд — не чаще раза в 10 с.
     */
    private static final String[] NAVI_ACTIONS = {
            "AUTONAVI_STANDARD_BROADCAST_SEND", "AUTONAVI_STANDARD_BROADCAST_RECV",
            "AUTO_NAVI_SEND_ACTION", "AUTO_NAVI_RECEIVER_ACTION" };
    private String naviLast;
    private long naviLastAt;
    private int naviCount;

    private final android.content.BroadcastReceiver naviRx = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) {
            StringBuilder sb = new StringBuilder();
            android.os.Bundle b = i.getExtras();
            if (b != null) {
                java.util.List<String> keys = new ArrayList<>(b.keySet());
                Collections.sort(keys);
                for (String k : keys) {
                    Object v = b.get(k);
                    String sv = String.valueOf(v);
                    if (sv.length() > 80) sv = sv.substring(0, 80) + "…";
                    sb.append(sb.length() == 0 ? "" : ", ").append(k).append('=').append(sv);
                }
            }
            String msg = i.getAction() + " {" + sb + "}";
            long now = android.os.SystemClock.elapsedRealtime();
            naviCount++;
            if (msg.equals(naviLast) && now - naviLastAt < 10_000) return;
            naviLast = msg; naviLastAt = now;
            DiagLog.i("навигация → CarPlay: " + msg + " (сообщений с запуска: " + naviCount + ")");
        }
    };

    private void registerNaviWatch() {
        android.content.IntentFilter f = new android.content.IntentFilter();
        for (String a : NAVI_ACTIONS) f.addAction(a);
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(naviRx, f, android.content.Context.RECEIVER_EXPORTED);
            else registerReceiver(naviRx, f);
        } catch (RuntimeException e) { DiagLog.w("наблюдение за навигацией", e); }
    }

    /** Кто меняет ночной режим: HSCar или прошивка (сигнал магнитолы, штатное расписание) — в журнал. */
    private final android.database.ContentObserver dayNightObs = new android.database.ContentObserver(ui) {
        @Override public void onChange(boolean self) {
            int v = Settings.System.getInt(getContentResolver(), Theme.SYS_KEY, -1);
            boolean mine = v == Theme.lastSelfValue && System.currentTimeMillis() - Theme.lastSelfWrite < 3000;
            if (!mine) MediaCtl.holdPaused(DockService.this, "прошивка");
            if (!mine) DiagLog.i("тема: " + Theme.SYS_KEY + "=" + v + " изменил не HSCar (прошивка / магнитола)");
        }
    };

    /** Состояние плеера сменилось (или настройка мини-плеера). */
    private void showMedia(android.media.session.MediaController c) {
        if (playerBox == null) return;
        boolean show = c != null && MediaCtl.barEnabled(this);
        int vis = show ? View.VISIBLE : View.GONE;
        if (playerBox.getVisibility() != vis) playerBox.setVisibility(vis);
        if (!show) return;
        playBtn.set(MediaCtl.isPlaying(c) ? Glyphs.Media.PAUSE : Glyphs.Media.PLAY);
        android.media.session.PlaybackState s = c.getPlaybackState();
        boolean canNext = s == null || (s.getActions() & android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT) != 0;
        nextBtn.setAlpha(canNext ? 1f : 0.35f);
        nextBtn.setEnabled(canNext);
    }

    /** Переключатель «Мини-плеер на панели» из настроек. */
    static void refreshMedia() {
        if (sInstance != null && sInstance.media != null) sInstance.showMedia(sInstance.media.current());
    }

    // ---------------------------------------------------------------- действия

    /** Долгое нажатие «Домой»: режим настройки зон главной. */
    private void onHomeLong() {
        home.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        if (MainActivity.isOnTop()) MainActivity.editFromDock();
        else {
            onHome();
            home.postDelayed(MainActivity::editFromDock, 350);
        }
    }

    private String favsShown;

    private void onHome() {
        if (MainActivity.isOnTop()) MainActivity.toggleFromDock();
        else {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .setClass(this, MainActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try { startActivity(i); } catch (RuntimeException e) { Log.w(Hidden.TAG, "home", e); }
        }
    }

    private void launch(AppRepo.App a) {
        try {
            Hidden.startOnDefaultDisplay(this, new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER).setComponent(a.cn)
                    .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "Не удалось открыть", Toast.LENGTH_SHORT).show();
        }
    }

    private void favMenu(final AppRepo.App a) {
        final List<String> favs = repo.favs();
        final int idx = favs.indexOf(a.key);
        final List<String> items = new ArrayList<>();
        items.add("Убрать из избранного");
        if (idx > 0) items.add("Выше");
        if (idx >= 0 && idx < favs.size() - 1) items.add("Ниже");
        items.add("О приложении");
        final String[] arr = items.toArray(new String[0]);
        AlertDialog d = new AlertDialog.Builder(this, Theme.dialog())
                .setTitle(a.label)
                .setItems(arr, (dlg, w) -> {
                    switch (arr[w]) {
                        case "Убрать из избранного": favs.remove(a.key); break;
                        case "Выше": Collections.swap(favs, idx, idx - 1); break;
                        case "Ниже": Collections.swap(favs, idx, idx + 1); break;
                        default:
                            try {
                                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", a.pkg, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                            } catch (RuntimeException ignored) { }
                            return;
                    }
                    repo.setFavs(favs);
                })
                .create();
        if (d.getWindow() != null) d.getWindow().setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY);
        d.show();
    }
}
