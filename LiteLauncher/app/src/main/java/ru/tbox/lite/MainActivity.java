package ru.tbox.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.appwidget.AppWidgetHost;
import android.appwidget.AppWidgetHostView;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProviderInfo;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Главная (3 зоны по золотому сечению) и список приложений 7×5.
 * Панель слева рисует DockService — одна на всю систему.
 */
public class MainActivity extends Activity {

    static final String K_COLS = "grid_cols", K_ROWS = "grid_rows";
    static final int COLS_MIN = 4, COLS_MAX = 10, ROWS_MIN = 3, ROWS_MAX = 7;

    /** Размер сетки списка приложений — настраивается (Настройки → Панель и экран). */
    private int cols() { return Math.max(COLS_MIN, Math.min(COLS_MAX, repo.prefs.getInt(K_COLS, 7))); }
    private int rows() { return Math.max(ROWS_MIN, Math.min(ROWS_MAX, repo.prefs.getInt(K_ROWS, 5))); }
    private static final int HOST_ID = 0x7B0C;
    private static final int REQ_BIND = 11, REQ_CONFIG = 12;
    private static final float PHI = Glyphs.PHI;


    private static MainActivity sInstance;
    private final android.os.Handler uiH = new android.os.Handler(android.os.Looper.getMainLooper());
    private static boolean sResumed;

    private AppRepo repo;
    private AppWidgetManager awm;
    private AppWidgetHost host;
    private float dp;

    private View dashboard, appsView;
    private final ZoneFrame[] zones = new ZoneFrame[3];
    private Dash dash;
    private Pager pager;
    private LinearLayout dots;
    private boolean inApps = false;
    private int page = 0;
    private int pendingZone = -1, pendingWidgetId = -1;
    private boolean editing = false;
    private static final int ANIM_MS = 180;
    private static final String HIDDEN = "#hidden";

    private final Runnable onRepo = this::refreshAll;
    /** Цвета изменены в настройках. */
    private final Runnable onTheme = this::applyTheme;
    /** Размер экрана и плотность, под которые построена раскладка. */
    private String geometry;

    // ---------------------------------------------------------------- связь с доком

    static boolean isOnTop() { return sInstance != null && sResumed; }

    static void toggleFromDock() {
        if (sInstance == null) return;
        if (sInstance.editing) sInstance.setEditing(false);
        else if (sInstance.inApps) sInstance.showHome(); else sInstance.showApps();
    }

    /** Долгое нажатие «Домой» в доке: режим настройки зон (вместо кнопок поверх приложений). */
    static void editFromDock() {
        if (sInstance == null) return;
        sInstance.showHome();
        sInstance.setEditing(!sInstance.editing);
    }

    static final String K_LIVE_SCALE = "live_scale";

    float liveScale() { return repo.prefs.getInt(K_LIVE_SCALE, 100) / 100f; }


    static boolean isEditing() { return sInstance != null && sInstance.editing; }

    private void tellDock() { DockService.setOnDashboard(sResumed && !inApps, editing); }

    // ---------------------------------------------------------------- жизненный цикл

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!HSCarApp.unlocked(this)) { showBootSplash(); return; }
        geometry = DockService.geometry(this);
        Hidden.edgeToEdge(this);
        Theme.update(this);
        lastUiNight = getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        sInstance = this;
        dp = getResources().getDisplayMetrics().density;
        repo = AppRepo.get(this);
        awm = AppWidgetManager.getInstance(this);
        host = new AppWidgetHost(getApplicationContext(), HOST_ID);
        getWindow().getDecorView().setBackgroundColor(Theme.BG);

        if (!CrashGuard.isSafeMode(this)) DockService.ensureRunning(this);

        FrameLayout content = new FrameLayout(this);
        content.setBackgroundColor(Theme.BG);
        dashboard = buildDashboard();
        appsView = buildAppsView();
        content.addView(dashboard, new FrameLayout.LayoutParams(-1, -1));
        content.addView(appsView, new FrameLayout.LayoutParams(-1, -1));
        appsView.setVisibility(View.GONE);
        setContentView(content);

        repo.addListener(onRepo);
        Theme.addListener(onTheme);
        // Живые окна — сразу, не дожидаясь списка приложений (значки грузятся 1–2 с после загрузки бокса):
        // ключ зоны — это имя компонента, этого достаточно для запуска.
        if (!repo.isLoaded()) for (int z = 0; z < 3; z++) if (zoneCfg(z).startsWith("live:")) renderZone(z);
        repo.ensureLoaded();
    }


    // ---------------------------------------------------------------- до разблокировки хранилища

    /** Главную запустили до разблокировки хранилища: показываем кадр экрана загрузки и ждём разблокировки. */
    private boolean gated;
    private android.content.BroadcastReceiver unlockRx;

    private void showBootSplash() {
        gated = true;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);   // строка состояния — сразу, до фокуса
        Hidden.edgeToEdge(this);
        getWindow().getDecorView().setBackgroundColor(0xFF000000);
        android.widget.ImageView iv = new android.widget.ImageView(this);
        iv.setImageResource(R.drawable.boot_splash);
        iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        iv.setBackgroundColor(0xFF000000);
        setContentView(iv);
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
        // Окно без фокуса во время загрузки — флаги окна не действуют; значки строки состояния прячем как док.
        // Снимаем при разблокировке: дальше строку держит док (у него свой токен).
        Hidden.systemBars(this, true);
        unlockRx = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context ctx, Intent i) { onUnlocked(); }
        };
        android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_USER_UNLOCKED);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(unlockRx, f, android.content.Context.RECEIVER_EXPORTED);
        else registerReceiver(unlockRx, f);
        if (HSCarApp.unlocked(this)) uiH.post(this::onUnlocked);      // разблокировали, пока подписывались
        else uiH.postDelayed(unlockPoll, 150);
    }

    /** Широковещательное USER_UNLOCKED приходит с задержкой до секунды — дополнительно опрашиваем состояние. */
    private final Runnable unlockPoll = new Runnable() {
        @Override public void run() {
            if (!gated) return;
            if (HSCarApp.unlocked(MainActivity.this)) onUnlocked(); else uiH.postDelayed(this, 150);
        }
    };

    private void onUnlocked() {
        if (!gated) return;
        gated = false;
        uiH.removeCallbacks(unlockPoll);
        try { unregisterReceiver(unlockRx); } catch (RuntimeException ignored) { }
        unlockRx = null;
        Hidden.systemBars(this, false);
        HSCarApp.lateInit(this);
        DiagLog.i("главная: хранилище разблокировано, с загрузки " + android.os.SystemClock.elapsedRealtime() / 1000 + " с — запускаю главную вместо заставки");
        recreate();
    }

    @Override protected void onStart() { super.onStart(); if (gated) return; try { host.startListening(); } catch (RuntimeException ignored) { } }
    @Override protected void onStop() { if (gated) { super.onStop(); return; } setEditing(false); try { host.stopListening(); } catch (RuntimeException ignored) { } super.onStop(); }

    @Override
    protected void onResume() {
        super.onResume();
        if (gated) return;
        Motion.enable();      // система возвращает процессу свой масштаб анимаций (0) при создании окон
        sResumed = true;
        syncFocusable();
        tellDock();
        if (CrashGuard.isSafeMode(this)) showSafeModeDialog();
        if (BoxMode.trialActive(this)) showAaTrialDialog();
        // Вернуть приложения в живые окна (если их разворачивали на весь экран); подхватить разрешение из настроек.
        float ls = liveScale();
        for (int i = 0; i < zones.length; i++) {
            ZoneFrame z = zones[i];
            if (z.live == null) continue;
            z.live.setScale(ls); z.live.attach();
        }
    }

    private android.app.AlertDialog aaDialog;

    /** Пробный Android Auto: подтвердить, что картинка на магнитоле есть; иначе по таймеру вернётся CarPlay. */
    private void showAaTrialDialog() {
        if (aaDialog != null && aaDialog.isShowing()) return;
        aaDialog = new android.app.AlertDialog.Builder(this, Theme.dialog())
                .setTitle("Оставить Android Auto?")
                .setMessage("")
                .setCancelable(false)
                .setPositiveButton("Оставить", (d, w) -> BoxMode.trialConfirm(this))
                .setNegativeButton("Вернуть CarPlay", (d, w) -> {
                    BoxMode.trialDeadline = 0;
                    String err = BoxMode.switchProtocol(this, false);
                    if (err != null) android.widget.Toast.makeText(this, "Не удалось: " + err, android.widget.Toast.LENGTH_LONG).show();
                })
                .create();
        aaDialog.show();
        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (aaDialog == null || !aaDialog.isShowing()) return;
                long left = (BoxMode.trialDeadline - android.os.SystemClock.uptimeMillis()) / 1000;
                if (left <= 0 || !BoxMode.trialActive(MainActivity.this)) { aaDialog.dismiss(); return; }
                aaDialog.setMessage("Бокс подключён к магнитоле по Android Auto. Если вы это видите — нажмите «Оставить».\n\n" +
                        "Без подтверждения через " + left + " с бокс вернётся к CarPlay и перезагрузится.");
                uiH.postDelayed(this, 1000);
            }
        };
        tick.run();
    }

    private boolean safeAsked;

    /** HSCar открыли из штатного лаунчера после аварийного режима — предложить вернуть его. */
    private void showSafeModeDialog() {
        if (safeAsked) return;
        safeAsked = true;
        String why = CrashGuard.safeReason(this);
        new android.app.AlertDialog.Builder(this, Theme.dialog())
                .setTitle("HSCar был аварийно остановлен")
                .setMessage("HSCar " + CrashGuard.LIMIT + " раза подряд закрылся с ошибкой, поэтому включён штатный лаунчер." +
                        (why != null ? "\n\nОшибка: " + why : "") +
                        "\n\nЕсли ошибка повторится, HSCar снова уступит место штатному лаунчеру.")
                .setPositiveButton("Вернуть HSCar", (d, w) -> SettingsActivity.restoreHscar(this, null))
                .setNegativeButton("Позже", null)
                .show();
    }

    @Override
    protected void onPause() {
        if (gated) { super.onPause(); return; }
        sResumed = false;
        tellDock();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (gated || repo == null) {
            if (unlockRx != null) try { unregisterReceiver(unlockRx); } catch (RuntimeException ignored) { }
            if (gated) Hidden.systemBars(this, false);
            super.onDestroy();
            return;
        }
        repo.removeListener(onRepo);
        Theme.removeListener(onTheme);
        for (ZoneFrame z : zones) if (z.live != null) z.live.release();
        if (sInstance == this) sInstance = null;
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && gated) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
        } else if (hasFocus) {
            // Прячем только статус-бар. Навигацию не трогаем: её место занимает наш док.
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!gated) showHome();
    }

    @Override
    public void onBackPressed() { if (!gated && inApps) showHome(); }

    private void refreshAll() {
        for (int z = 0; z < 3; z++) renderZone(z);
        appsDirty = true;
        if (inApps) renderAppsPage(); else prebuildAppsWhenIdle();
    }

    // ---------------------------------------------------------------- построение

    private int px(float v) { return Math.round(v * dp); }

    private View buildDashboard() {
        for (int i = 0; i < 3; i++) zones[i] = new ZoneFrame(this, i);
        dash = new Dash(this);
        return dash;
    }

    private View buildAppsView() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setPadding(px(8), px(10), px(8), px(4));
        v.setBackground(Theme.listBackground());
        pager = new Pager(this);
        v.addView(pager, new LinearLayout.LayoutParams(-1, 0, 1f));
        dots = new LinearLayout(this);
        dots.setOrientation(LinearLayout.HORIZONTAL);
        dots.setGravity(Gravity.CENTER);
        v.addView(dots, new LinearLayout.LayoutParams(-1, px(22)));
        return v;
    }

    private void showHome() {
        boolean was = inApps;
        inApps = false;
        if (was) appsOut(); else { dashboard.setVisibility(View.VISIBLE); appsView.setVisibility(View.GONE); }
        syncFocusable();
        tellDock();
    }

    /**
     * На главной окно HSCar не берёт фокус ввода. Касание живого окна сначала приходит в окно HSCar (дисплей 0),
     * и система, видя касание «мимо фокуса», возвращала фокус HSCar — отбирая его у приложения на виртуальном
     * дисплее, куда HSCar тут же передаёт это касание. Кто успеет последним — у того фокус: отсюда клавиатура
     * с опозданием, пропавший курсор и набор «в никуда». В списке приложений фокус нужен (кнопка «Назад»).
     */
    private void syncFocusable() {
        // ALT_FOCUSABLE_IM при NOT_FOCUSABLE оставляет окно «целью слоя» клавиатуры: без него у дисплея 0 нет окна,
        // над которым показать клавиатуру приложения из живого окна, и она не появляется.
        int f = android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
        boolean off = !gated && !inApps;
        android.view.WindowManager.LayoutParams lp = getWindow().getAttributes();
        if (((lp.flags & f) == f) == off) return;
        if (off) getWindow().addFlags(f); else getWindow().clearFlags(f);
    }

    private void showApps() {
        setEditing(false);
        inApps = true;
        syncFocusable();
        page = 0;
        renderAppsPage();
        appsIn();
        tellDock();
    }

    /**
     * Список приложений проявляется поверх главной с лёгким приближением, на аппаратном слое. Главную не анимируем:
     * живые окна — SurfaceView, прозрачность родителя на них не действует; к тому же так дешевле.
     */
    private void appsIn() {
        appsView.animate().cancel();
        dashboard.setVisibility(View.VISIBLE);
        appsView.setVisibility(View.VISIBLE);
        appsView.setAlpha(0f);
        appsView.setScaleX(0.97f); appsView.setScaleY(0.97f);
        appsView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(Motion.SCREEN_MS).setInterpolator(Motion.EASE)
                .withLayer().withEndAction(() -> { if (inApps) dashboard.setVisibility(View.GONE); }).start();
    }

    private void appsOut() {
        appsView.animate().cancel();
        dashboard.setVisibility(View.VISIBLE);
        appsView.animate().alpha(0f).scaleX(0.97f).scaleY(0.97f).setDuration(Motion.SCREEN_MS - 40).setInterpolator(Motion.EASE)
                .withLayer().withEndAction(() -> {
                    if (inApps) return;
                    appsView.setVisibility(View.GONE);
                    appsView.setAlpha(1f); appsView.setScaleX(1f); appsView.setScaleY(1f);
                }).start();
    }

    /** Мягкая смена экранов: входящий проявляется, уходящий гаснет. */
    private void crossfade(final View out, final View in) {
        out.animate().cancel();
        in.animate().cancel();
        in.setAlpha(0f);
        in.setVisibility(View.VISIBLE);
        in.animate().alpha(1f).setDuration(ANIM_MS).start();
        out.animate().alpha(0f).setDuration(ANIM_MS).withEndAction(() -> { out.setVisibility(View.GONE); out.setAlpha(1f); }).start();
    }

    private static void fadeIn(View v) {
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(ANIM_MS + 70).start();
    }

    private void setEditing(boolean on) {
        if (editing == on) return;
        editing = on;
        for (ZoneFrame z : zones) if (z != null) z.syncEdit(true);
        if (dash != null) dash.syncVisibility();
        tellDock();
    }

    private GradientDrawable card() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Theme.CARD);
        g.setCornerRadius(px(18));
        return g;
    }

    // ---------------------------------------------------------------- зоны

    private String zoneCfg(int z) { return repo.prefs.getString(AppRepo.K_ZONE + z, ""); }

    private void renderZone(int z) {
        ZoneFrame f = zones[z];
        String cfg = zoneCfg(z);

        // Убранная зона: освобождаем живое окно/виджет, чтобы приложение не грузило бокс.
        if (!dash.visible(z)) {
            if (HIDDEN.equals(f.shownCfg)) return;
            if (f.live != null) { f.live.release(); f.live = null; }
            f.removeAllViews();
            f.widgetId = -1;
            f.shownCfg = HIDDEN;
            return;
        }

        // То же содержимое уже на экране — не трогаем (иначе виджеты/значки мигают при каждом обновлении списка).
        if (cfg.equals(f.shownCfg)) return;

        if (cfg.startsWith("auto:")) {
            AppRepo.App a = repo.byKey.get(cfg.substring(5));
            if (a == null) return;          // список приложений ещё не загружен
            resolveAuto(z, a);              // сохранит live:/widget: и перерисует зону
            return;
        }

        if (f.live != null) { f.live.release(); f.live = null; }
        f.removeAllViews();
        f.widgetId = -1;
        f.shownCfg = null;
        View content = buildZoneContent(f, cfg);
        f.addView(content, 0, new FrameLayout.LayoutParams(-1, -1));
        fadeIn(content);
        f.syncEdit(false);
    }

    /** Содержимое зоны; при успехе запоминает cfg в f.shownCfg. */
    private View buildZoneContent(ZoneFrame f, String cfg) {
        final String full = cfg;

        if (cfg.startsWith("live:")) {
            AppRepo.App a = repo.byKey.get(cfg.substring(5));
            ComponentName cn = a != null ? a.cn : repo.isLoaded() ? null : ComponentName.unflattenFromString(cfg.substring(5));
            if (cn != null) {
                FrameLayout box = new FrameLayout(this);
                f.live = new LiveView(this, cn);
                f.live.setScale(liveScale());
                // Сразу после загрузки бокса главная зона (обычно Навигатор) стартует первой, остальные — чуть позже:
                // процессор не делится между несколькими холодными запусками, и карта появляется быстрее.
                if (f.index != 0 && android.os.SystemClock.elapsedRealtime() < 120_000) f.live.setLaunchDelay(1500);
                box.addView(f.live, new FrameLayout.LayoutParams(-1, -1));
                // Заставка со значком, пока приложение рисует первый кадр (иначе — чёрный прямоугольник).
                final View cover = a != null ? makeTile(a) : new View(this);
                cover.setBackground(card());
                cover.setClickable(false);
                box.addView(cover, new FrameLayout.LayoutParams(-1, -1));
                f.live.setOnFirstFrame(() -> cover.animate().alpha(0f).setDuration(300)
                        .withEndAction(() -> cover.setVisibility(View.GONE)).start());
                f.shownCfg = full;
                return box;
            }
            cfg = "";
        }
        if (cfg.startsWith("widget:")) {
            int id = parseInt(cfg.substring(7));
            AppWidgetProviderInfo info = id > 0 ? awm.getAppWidgetInfo(id) : null;
            if (info != null) {
                AppWidgetHostView hv = host.createView(widgetContext(), id, info);
                hv.setColorResources(widgetPalette());
                f.widgetId = id;
                f.post(f::pushWidgetSize);
                f.shownCfg = full;
                return hv;
            }
            cfg = "";
        }
        if (cfg.startsWith("tile:")) {
            AppRepo.App a = repo.byKey.get(cfg.substring(5));
            if (a != null) { f.shownCfg = full; return makeTile(a); }
        }
        TextView hint = new TextView(this);
        hint.setText(repo.sorted.isEmpty() ? "" : "Удерживайте,\nчтобы выбрать приложение");
        hint.setTextColor(Theme.DIM);
        hint.setTextSize(15);
        hint.setGravity(Gravity.CENTER);
        if (!repo.sorted.isEmpty() && full.isEmpty()) f.shownCfg = full;
        return hint;
    }

    // ---------------------------------------------------------------- тёмные виджеты

    private Context widgetCtx;
    private android.util.SparseIntArray widgetColors;

    /** Виджеты получают ночную конфигурацию: приложения с тёмным вариантом виджета покажут его. */
    private Context widgetContext() {
        if (widgetCtx == null) {
            android.content.res.Configuration c = new android.content.res.Configuration(getResources().getConfiguration());
            c.uiMode = (c.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                    | android.content.res.Configuration.UI_MODE_NIGHT_YES;
            widgetCtx = createConfigurationContext(c);
        }
        return widgetCtx;
    }

    /**
     * Системные цвета Material You (system_accent/neutral) для виджетов — тёмная серо-синяя палитра
     * под цвет карточек вместо мятной палитры по умолчанию.
     */
    private android.util.SparseIntArray widgetPalette() {
        if (widgetColors != null) return widgetColors;
        widgetColors = new android.util.SparseIntArray();
        boolean night = isSystemNight();
        int[] tones = { 0, 10, 50, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000 };
        // Светлота тона по Material: 0 → белый, 1000 → чёрный.
        float[] light = { 1f, .99f, .95f, .90f, .80f, .70f, .60f, .50f, .40f, .30f, .17f, .11f, 0f };
        String[] fams = { "accent1", "accent2", "accent3", "neutral1", "neutral2" };
        float[] chroma = { .45f, .15f, .30f, .04f, .08f };
        for (int f = 0; f < fams.length; f++) {
            for (int t = 0; t < tones.length; t++) {
                try {
                    int id = android.R.color.class.getField("system_" + fams[f] + "_" + tones[t]).getInt(null);
                    // RemoteViews берут тему из системной конфигурации; она же задаёт тему лаунчера.
                    // Палитра прямая (тон → светлота), только сдвинута в наши серо-синие.
                    float l = night ? 0.06f + light[t] * 0.88f : 0.12f + light[t] * 0.80f;   // светлая — без чистого белого
                    widgetColors.put(id, tone(l, chroma[f]));
                } catch (ReflectiveOperationException ignored) { }
            }
        }
        return widgetColors;
    }

    private boolean isSystemNight() {
        return (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    private int lastUiNight = -1;

    /** Смена дня/ночи (uiMode в configChanges — активность не пересоздаётся): перекрасить виджеты. */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration nc) {
        super.onConfigurationChanged(nc);
        if (gated) return;
        // Прошивка подстраивает размер экрана и плотность под магнитолу (sdCarplaySvc) — уже после запуска лаунчера.
        // Раскладка зон, сетки и размеры в пикселях посчитаны под старый экран: пересоздаём экран целиком.
        String g = DockService.geometry(this);
        if (!g.equals(geometry)) {
            DiagLog.i("главная: экран " + geometry + " → " + g + ", пересоздаётся");
            geometry = g;
            Theme.update(this);
            recreate();
            return;
        }
        int n = nc.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        if (lastUiNight != -1 && n != lastUiNight) {
            Theme.update(this);
            applyTheme();
        }
        lastUiNight = n;
    }

    /** Перекрасить экран без пересоздания: живые окна продолжают работать. */
    private void applyTheme() {
        widgetColors = null;
        widgetCtx = null;
        getWindow().getDecorView().setBackgroundColor(Theme.BG);
        ((View) dashboard.getParent()).setBackgroundColor(Theme.BG);
        appsView.setBackground(Theme.listBackground());
        dash.recolor();
        for (int z = 0; z < zones.length; z++) {
            ZoneFrame f = zones[z];
            if (f == null) continue;
            f.setBackground(card());
            f.dropEditCover();
            if (f.live == null) { f.shownCfg = null; renderZone(z); }   // значки, виджеты, подсказки
            else if (f.themeCover != null) awaitCover(f);               // заглушку поставили до смены темы
            else coverLive(f);                                           // тему сменил не HSCar (магнитола)
            f.syncEdit(false);
        }
        appsDirty = true;
        if (inApps) renderAppsPage(); else prebuildAppsWhenIdle();
    }

    /**
     * Перед сменой темы, которую делает сам HSCar: снять кадры живых окон и закрыть ими зоны, и только потом
     * переключить тему — иначе приложение в зоне успевает мигнуть чёрным. apply выполняется на главном потоке.
     */
    static void beforeThemeChange(final Runnable apply) {
        final MainActivity a = sInstance;
        if (a == null || !sResumed) { apply.run(); return; }
        a.coverAllThen(apply);
    }

    private void coverAllThen(final Runnable apply) {
        final boolean[] done = { false };
        final Runnable once = () -> { if (!done[0]) { done[0] = true; apply.run(); } };
        int n = 0;
        for (ZoneFrame f : zones) if (f != null && f.live != null && f.themeCover == null) n++;
        if (n == 0) { once.run(); return; }
        final int[] left = { n };
        for (final ZoneFrame f : zones) {
            if (f == null || f.live == null || f.themeCover != null) continue;
            final LiveView lv = f.live;
            lv.snapshot(bmp -> {
                if (f.live == lv && f.themeCover == null) {
                    View cover = makeCover(f, bmp, false);
                    if (cover != null) { f.themeCover = cover; f.themeAwaiting = false; }
                } else if (bmp != null) bmp.recycle();
                if (--left[0] == 0) once.run();
            });
        }
        uiH.postDelayed(once, 500);              // снимок задержался — тему всё равно переключаем
        // Тема могла не смениться (уже такая) — тогда конфигурация не изменится; снять заглушки сами.
        uiH.postDelayed(() -> { for (ZoneFrame f : zones) if (f != null && f.themeCover != null && !f.themeAwaiting) awaitCover(f); }, 3000);
    }

    /** Заглушка поверх живого окна: снимок кадра или плитка со значком. */
    private View makeCover(ZoneFrame f, android.graphics.Bitmap bmp, boolean swap) {
        LiveView lv = f.live;
        if (lv == null || !(lv.getParent() instanceof FrameLayout)) { if (bmp != null) bmp.recycle(); return null; }
        final View cover;
        if (bmp != null) {
            ImageView iv = new ImageView(this);
            // При обмене зон снимок попадает в зону другой формы — обрезаем, а не растягиваем.
            iv.setScaleType(swap ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_XY);
            iv.setImageBitmap(bmp);
            iv.setTag(bmp);
            cover = iv;
        } else {
            AppRepo.App a = f.shownCfg != null && f.shownCfg.startsWith("live:") ? repo.byKey.get(f.shownCfg.substring(5)) : null;
            if (a == null) return null;
            cover = makeTile(a);
            cover.setBackground(card());
        }
        cover.setClickable(false);
        ((FrameLayout) lv.getParent()).addView(cover, new FrameLayout.LayoutParams(-1, -1));
        if (!swap) DiagLog.i("живое окно: заглушка на смену темы (" + (bmp != null ? "снимок" : "значок") + ")");
        return cover;
    }

    /** Снять заглушку, когда приложение в окне нарисует новый кадр (не раньше чем через 0,9 с). */
    private void awaitCover(final ZoneFrame f) {
        final View cover = f.themeCover;
        final LiveView lv = f.live;
        if (cover == null || lv == null) return;
        f.themeAwaiting = true;
        lv.awaitContent(() -> cover.animate().alpha(0f).setDuration(300).withEndAction(() -> {
            if (cover.getParent() instanceof FrameLayout) ((FrameLayout) cover.getParent()).removeView(cover);
            if (cover.getTag() instanceof android.graphics.Bitmap) ((android.graphics.Bitmap) cover.getTag()).recycle();
            if (f.themeCover == cover) { f.themeCover = null; f.themeAwaiting = false; }
        }).start(), 900);
    }

    /**
     * Смена темы: приложение в живом окне (VK Видео и др.) пересоздаётся и несколько секунд показывает чёрное.
     * Закрываем зону снимком последнего кадра (или плиткой со значком), пока не появится новый кадр.
     */
    private void coverLive(final ZoneFrame f) {
        final LiveView lv = f.live;
        if (lv == null) return;
        lv.snapshot(bmp -> {
            if (f.live != lv || f.themeCover != null) { if (bmp != null) bmp.recycle(); return; }
            View cover = makeCover(f, bmp, false);
            if (cover != null) { f.themeCover = cover; awaitCover(f); }
        });
    }

    /** Серый заданной светлоты с примесью фирменного синего (#0A84FF) по насыщенности c. */
    private static int tone(float l, float c) {
        float g = l * 255f;
        float k = c * (1f - Math.abs(2f * l - 1f));   // насыщенность сильнее в средних тонах
        int r = clampC(g + (0x0A - g) * k * .6f), gr = clampC(g + (0x84 - g) * k * .6f), b = clampC(g + (0xFF - g) * k * .6f);
        return 0xFF000000 | (r << 16) | (gr << 8) | b;
    }

    private static int clampC(float v) { return Math.max(0, Math.min(255, Math.round(v))); }

    private View makeTile(final AppRepo.App a) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(12), px(12), px(12), px(12));
        final ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        if (a.iconBig != null) iv.setImageBitmap(a.iconBig);
        else {
            if (a.icon != null) iv.setImageBitmap(a.icon);
            final PackageManager pm = getPackageManager();
            final int big = px(200);
            repo.bg.execute(() -> {
                try {
                    final Bitmap bm = AppRepo.renderIcon(pm.getActivityIcon(a.cn), big);
                    repo.ui.post(() -> { a.iconBig = bm; iv.setImageBitmap(bm); });
                } catch (Exception ignored) { }
            });
        }
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-1, 0, 1f);
        ilp.setMargins(0, px(8), 0, px(8));
        t.addView(iv, ilp);
        TextView tv = new TextView(this);
        tv.setText(a.label);
        tv.setTextColor(Theme.FG);
        tv.setTextSize(17);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(tv, new LinearLayout.LayoutParams(-1, -2));
        t.setOnClickListener(v -> launch(a));
        return t;
    }

    // ---------------------------------------------------------------- жесты ручки зоны

    private int edgeGuard = -1;

    /** Нижняя граница полосы у верха экрана, где касание начинает системный жест «свайп сверху», px. */
    int topEdgeGuard() {
        if (edgeGuard >= 0) return edgeGuard;
        android.content.res.Resources r = getResources();
        int g = px(24);
        int id = r.getIdentifier("system_gestures_start_threshold", "dimen", "android");
        if (id != 0) g = Math.max(g, r.getDimensionPixelSize(id));
        id = r.getIdentifier("status_bar_height", "dimen", "android");
        if (id != 0) g = Math.max(g, r.getDimensionPixelSize(id));
        return edgeGuard = g + px(2);
    }

    private GradientDrawable dragShade() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x66000000);
        g.setCornerRadius(px(18));
        return g;
    }

    private GradientDrawable dropTarget() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x220A84FF);
        g.setStroke(px(3), 0xFF0A84FF);
        g.setCornerRadius(px(18));
        return g;
    }

    private int dropZone = -1;

    /**
     * Перетаскивание ручки зоны from: подсветить зону под пальцем. from < 0 — отпустили: снять подсветку.
     * @return зона под пальцем (видимая и не исходная) или -1.
     */
    private int dragOver(int from, float rawX, float rawY) {
        int hit = -1;
        int[] at = new int[2];
        for (int z = 0; z < 3; z++) {
            ZoneFrame f = zones[z];
            if (!dash.visible(z) || f.getWidth() == 0) continue;
            f.getLocationOnScreen(at);
            if (rawX >= at[0] && rawX < at[0] + f.getWidth() && rawY >= at[1] && rawY < at[1] + f.getHeight()) hit = z;
        }
        int src = from >= 0 ? from : -1;
        if (hit == src) hit = -1;
        int target = hit;
        if (from < 0) {
            // отпускание: итог — последняя подсвеченная зона
            target = dropZone >= 0 && hit == dropZone ? dropZone : hit;
            if (dropZone >= 0) zones[dropZone].setForeground(null);
            dropZone = -1;
            return target;
        }
        if (hit != dropZone) {
            if (dropZone >= 0) zones[dropZone].setForeground(null);
            dropZone = hit;
            if (hit >= 0) { zones[hit].setForeground(dropTarget()); zones[hit].performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); }
        }
        return hit;
    }

    /**
     * Поменять зоны местами. Содержимое переносится как есть: живые окна не перезапускаются (виртуальный дисплей
     * переезжает вместе с видом и лишь меняет размер), виджеты и значки — те же виды.
     */
    private void swapZones(final int a, final int b) {
        // Живые окна после переезда перерисовываются под новый размер (до секунды чёрного) — сначала закрываем их
        // снимками последних кадров; снимки переезжают вместе с окнами и снимаются, когда придёт новый кадр.
        final ZoneFrame[] fs = { zones[a], zones[b] };
        final boolean[] done = { false };
        final Runnable go = () -> {
            if (done[0]) return;
            done[0] = true;
            doSwap(a, b);
            for (ZoneFrame f : fs) if (f.themeCover != null && !f.themeAwaiting) awaitCover(f);
        };
        int n = 0;
        for (ZoneFrame f : fs) if (f.live != null && f.themeCover == null) n++;
        if (n == 0) { go.run(); return; }
        final int[] left = { n };
        for (final ZoneFrame f : fs) {
            if (f.live == null || f.themeCover != null) continue;
            final LiveView lv = f.live;
            lv.snapshot(bmp -> {
                if (!done[0] && f.live == lv && f.themeCover == null) {
                    View cover = makeCover(f, bmp, true);
                    if (cover != null) { f.themeCover = cover; f.themeAwaiting = false; }
                } else if (bmp != null) bmp.recycle();
                if (--left[0] == 0) go.run();
            });
        }
        uiH.postDelayed(go, 300);                // снимок задержался — меняем без него
    }

    private void doSwap(int a, int b) {
        String ca = zoneCfg(a), cb = zoneCfg(b);
        repo.save(repo.prefs.edit().putString(AppRepo.K_ZONE + a, cb).putString(AppRepo.K_ZONE + b, ca));
        ZoneFrame fa = zones[a], fb = zones[b];
        boolean simple = !ca.startsWith("auto:") && !cb.startsWith("auto:") && cb.equals(fb.shownCfg) && ca.equals(fa.shownCfg);
        if (!simple) {
            for (ZoneFrame f : new ZoneFrame[]{ fa, fb }) if (f.themeCover != null) { View c = f.themeCover; f.themeCover = null;
                if (c.getParent() instanceof FrameLayout) ((FrameLayout) c.getParent()).removeView(c); }
            renderZone(a); renderZone(b); DiagLog.i("зоны " + (a + 1) + "↔" + (b + 1) + " (перестроены)"); return; }
        View va = fa.content(), vb = fb.content();
        if (va != null) fa.removeView(va);
        if (vb != null) fb.removeView(vb);
        if (vb != null) fa.addView(vb, 0, new FrameLayout.LayoutParams(-1, -1));
        if (va != null) fb.addView(va, 0, new FrameLayout.LayoutParams(-1, -1));
        LiveView l = fa.live; fa.live = fb.live; fb.live = l;
        int w = fa.widgetId; fa.widgetId = fb.widgetId; fb.widgetId = w;
        String sc = fa.shownCfg; fa.shownCfg = fb.shownCfg; fb.shownCfg = sc;
        View tc = fa.themeCover; fa.themeCover = fb.themeCover; fb.themeCover = tc;      // заглушки — внутри переносимых видов
        boolean ta = fa.themeAwaiting; fa.themeAwaiting = fb.themeAwaiting; fb.themeAwaiting = ta;
        fa.pushWidgetSize(); fb.pushWidgetSize();
        if (va != null) fadeIn(va);
        if (vb != null) fadeIn(vb);
        fa.invalidate(); fb.invalidate();
        DiagLog.i("зоны " + (a + 1) + "↔" + (b + 1) + ": " + ca + " ↔ " + cb);
    }

    /** Двойное касание ручки: открыть приложение зоны на весь экран. */
    private void openZoneFull(int z) {
        String cfg = zoneCfg(z);
        ComponentName cn = null;
        if (cfg.startsWith("live:") || cfg.startsWith("tile:") || cfg.startsWith("auto:")) {
            String key = cfg.substring(5);
            AppRepo.App a = repo.byKey.get(key);
            cn = a != null ? a.cn : ComponentName.unflattenFromString(key);
        } else if (cfg.startsWith("widget:")) {
            AppWidgetProviderInfo info = awm.getAppWidgetInfo(parseInt(cfg.substring(7)));
            AppRepo.App a = info == null ? null : repo.firstByPkg(info.provider.getPackageName());
            if (a != null) cn = a.cn;
        }
        if (cn == null) return;
        zones[z].performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        launch(cn);
    }

    private void showZoneMenu(final int z) {
        final List<String> items = new ArrayList<>();
        items.add("Выбрать приложение");
        if (zones[z].live != null) items.add("Развернуть на весь экран");
        items.add("Очистить");
        if (dash.visibleCount() > 1) items.add("Убрать зону");
        if (!dash.isDefault()) items.add("Размеры по умолчанию");
        dialog("Зона " + (z + 1), items, it -> {
            setEditing(false);
            switch (it) {
                case "Очистить": setZone(z, ""); break;
                case "Убрать зону": dash.remove(z); break;
                case "Размеры по умолчанию": dash.commit(PHI, PHI); break;
                case "Развернуть на весь экран": {
                    AppRepo.App a = repo.byKey.get(zoneCfg(z).substring(5));
                    if (a != null) launch(a);
                    break;
                }
                default: pickAppForZone(z);
            }
        });
    }

    private void pickAppForZone(final int z) {
        final List<String> names = new ArrayList<>();
        for (AppRepo.App a : repo.sorted) names.add(a.label);
        dialog("Приложение для зоны " + (z + 1), names, it -> {
            int i = names.indexOf(it);
            if (i >= 0) chooseZoneContent(z, repo.sorted.get(i));
        });
    }

    private void chooseZoneContent(final int z, final AppRepo.App a) {
        final List<AppWidgetProviderInfo> provs = awm.getInstalledProvidersForPackage(a.pkg, null);
        final int nw = provs == null ? 0 : provs.size();
        final List<String> items = new ArrayList<>();
        items.add("Живое окно");
        final PackageManager pm = getPackageManager();
        for (int k = 0; k < nw; k++) items.add("Виджет: " + provs.get(k).loadLabel(pm));
        items.add("Только значок");
        dialog(a.label, items, it -> {
            int i = items.indexOf(it);
            if (i == 0) setLive(z, a);
            else if (i >= 1 && i <= nw) bindWidget(z, provs.get(i - 1));
            else setZone(z, "tile:" + a.key);
        });
    }

    /** Одно приложение — одно живое окно: из других зон оно уходит (в виджет или значок). */
    private void setLive(int z, AppRepo.App a) {
        for (int o = 0; o < 3; o++) {
            if (o == z || !zoneCfg(o).equals("live:" + a.key)) continue;
            AppWidgetProviderInfo w = bestWidget(a);
            if (w != null && pendingZone < 0) bindWidget(o, w); else setZone(o, "tile:" + a.key);
        }
        setZone(z, "live:" + a.key);
    }

    /**
     * Автовыбор содержимого зоны: большая зона — живое окно; малые — виджет, если он есть,
     * иначе живое окно (если приложение уже живое в другой зоне — значок).
     */
    private void resolveAuto(int z, AppRepo.App a) {
        if (pendingZone == z) return;       // виджет для этой зоны уже настраивается
        AppWidgetProviderInfo w = z == 0 ? null : bestWidget(a);
        if (w != null && pendingZone < 0) {
            bindWidget(z, w);
            if (zoneCfg(z).startsWith("auto:")) {
                // Ждём подтверждения/настройки виджета; пока — значок.
                ZoneFrame f = zones[z];
                if (f.live != null) { f.live.release(); f.live = null; }
                f.removeAllViews();
                f.shownCfg = null;
                f.addView(makeTile(a), new FrameLayout.LayoutParams(-1, -1));
                f.syncEdit(false);
            }
            return;
        }
        for (int o = 0; o < 3; o++) {
            if (o != z && zoneCfg(o).equals("live:" + a.key)) { setZone(z, "tile:" + a.key); return; }
        }
        setZone(z, "live:" + a.key);
    }

    /** Виджет с наибольшей минимальной площадью — обычно самый информативный. */
    private AppWidgetProviderInfo bestWidget(AppRepo.App a) {
        List<AppWidgetProviderInfo> provs = awm.getInstalledProvidersForPackage(a.pkg, null);
        AppWidgetProviderInfo best = null;
        long bestArea = -1;
        if (provs != null) for (AppWidgetProviderInfo p : provs) {
            long area = (long) Math.max(p.minWidth, 1) * Math.max(p.minHeight, 1);
            if (area > bestArea) { best = p; bestArea = area; }
        }
        return best;
    }

    private void bindWidget(int z, AppWidgetProviderInfo p) {
        int id = host.allocateAppWidgetId();
        pendingZone = z;
        pendingWidgetId = id;
        if (awm.bindAppWidgetIdIfAllowed(id, p.getProfile(), p.provider, null)) {
            configureOrPlace(id);
        } else {
            Intent i = new Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, p.provider)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, p.getProfile());
            try { startActivityForResult(i, REQ_BIND); }
            catch (ActivityNotFoundException e) { dropPending(); toast("Система не дала создать виджет"); }
        }
    }

    private void configureOrPlace(int id) {
        AppWidgetProviderInfo info = awm.getAppWidgetInfo(id);
        boolean optional = Build.VERSION.SDK_INT >= 28 && info != null
                && (info.widgetFeatures & AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) != 0;
        if (info != null && info.configure != null && !optional) {
            try { host.startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIG, null); return; }
            catch (RuntimeException e) { /* ставим как есть */ }
        }
        placePending();
    }

    private void placePending() {
        if (pendingZone >= 0 && pendingWidgetId > 0) setZone(pendingZone, "widget:" + pendingWidgetId);
        pendingZone = -1; pendingWidgetId = -1;
    }

    private void dropPending() {
        int z = pendingZone;
        if (pendingWidgetId > 0) host.deleteAppWidgetId(pendingWidgetId);
        pendingZone = -1; pendingWidgetId = -1;
        // Виджет не поставился при автовыборе — не спрашиваем снова, ставим живое окно.
        if (z >= 0 && zoneCfg(z).startsWith("auto:")) {
            AppRepo.App a = repo.byKey.get(zoneCfg(z).substring(5));
            if (a != null) setLive(z, a); else setZone(z, "");
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (gated) return;
        if (req == REQ_BIND) { if (res == RESULT_OK) configureOrPlace(pendingWidgetId); else dropPending(); }
        else if (req == REQ_CONFIG) { if (res == RESULT_OK) placePending(); else dropPending(); }
    }

    private void setZone(int z, String cfg) {
        if (!cfg.isEmpty() && !dash.visible(z)) dash.reveal(z);
        String old = zoneCfg(z);
        if (old.startsWith("widget:") && !old.equals(cfg)) {
            int oldId = parseInt(old.substring(7));
            if (oldId > 0) host.deleteAppWidgetId(oldId);
        }
        repo.save(repo.prefs.edit().putString(AppRepo.K_ZONE + z, cfg));
        renderZone(z);
        showHome();
    }

    // ---------------------------------------------------------------- список приложений 7×5

    private int pageCount() {
        int per = cols() * rows();
        return Math.max(1, (repo.sorted.size() + 1 + per - 1) / per);   // +1 — «Настройки»
    }

    private boolean animatePage;

    private void showAppsPage(int p) {
        int np = Math.max(0, Math.min(p, pageCount() - 1));
        animatePage = np != page;
        page = np;
        renderAppsPage();
    }

    // Страницы списка строятся один раз и хранятся: открытие списка — смена видимости, а не создание
    // ~100 представлений на UI-потоке (раньше это давало медленные кадры при каждом открытии).
    private final List<View> pageViews = new ArrayList<>();
    private String pagesSig;
    private boolean appsDirty = true, prebuildQueued;

    /** Построить страницы заранее, когда главный поток свободен (после загрузки списка или смены темы). */
    private void prebuildAppsWhenIdle() {
        if (prebuildQueued || pager == null) return;
        prebuildQueued = true;
        android.os.Looper.myQueue().addIdleHandler(() -> {
            prebuildQueued = false;
            if (!inApps && pager.getWidth() > 0) ensurePages();
            return false;
        });
    }

    private int iconPx() {
        int w = pager.getWidth(), h = pager.getHeight();
        int iconPx = px(56);
        if (w > 0 && h > 0) iconPx = Math.max(px(28), Math.min(w / cols() * 62 / 100, h / rows() - px(26)));
        return iconPx;
    }

    private void ensurePages() {
        String sig = pager.getWidth() + "x" + pager.getHeight() + ":" + Theme.dark + ":" + Theme.FG + ":" + cols() + "x" + rows();
        if (!appsDirty && sig.equals(pagesSig) && pageViews.size() == pageCount()) return;
        appsDirty = false;
        pagesSig = sig;
        pager.removeAllViews();
        pageViews.clear();
        int iconPx = iconPx();
        int per = cols() * rows();
        for (int pg = 0; pg < pageCount(); pg++) {
            LinearLayout gridBox = new LinearLayout(this);
            gridBox.setOrientation(LinearLayout.VERTICAL);
            int start = pg * per;
            for (int r = 0; r < rows(); r++) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int c = 0; c < cols(); c++) {
                    int idx = start + r * cols() + c - 1;      // ячейка 0 — настройки лаунчера
                    View cell = idx < 0 ? makeSettingsCell(iconPx)
                            : idx < repo.sorted.size() ? makeAppCell(repo.sorted.get(idx), iconPx) : new View(this);
                    row.addView(cell, new LinearLayout.LayoutParams(0, -1, 1f));
                }
                gridBox.addView(row, new LinearLayout.LayoutParams(-1, 0, 1f));
            }
            gridBox.setVisibility(View.GONE);
            pager.addView(gridBox, new FrameLayout.LayoutParams(-1, -1));
            pageViews.add(gridBox);
        }
    }

    private void renderAppsPage() {
        if (pager == null) return;
        if (page > pageCount() - 1) page = pageCount() - 1;
        ensurePages();
        for (int i = 0; i < pageViews.size(); i++) {
            View v = pageViews.get(i);
            boolean on = i == page;
            v.animate().cancel();
            v.setTranslationX(0f);
            v.setVisibility(on ? View.VISIBLE : View.GONE);
            if (on && animatePage) fadeIn(v);
        }
        animatePage = false;
        renderDots();
    }

    private View makeAppCell(final AppRepo.App a, int iconPx) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        ImageView iv = new ImageView(this);
        if (a.icon != null) iv.setImageBitmap(a.icon);
        cell.addView(iv, new LinearLayout.LayoutParams(iconPx, iconPx));
        TextView tv = new TextView(this);
        tv.setText(a.label);
        tv.setTextColor(Theme.FG);
        tv.setTextSize(12);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding(px(2), px(4), px(2), 0);
        cell.addView(tv, new LinearLayout.LayoutParams(-1, -2));
        cell.setOnClickListener(v -> launch(a));
        cell.setOnLongClickListener(v -> { showAppMenu(a); return true; });
        Motion.press(cell);
        return cell;
    }

    /** Плитка настроек HSCar — со значком самого лаунчера. */
    private View makeSettingsCell(int iconPx) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        ImageView iv = new ImageView(this);
        try { iv.setImageDrawable(getPackageManager().getApplicationIcon(getPackageName())); } catch (Exception ignored) { }
        cell.addView(iv, new LinearLayout.LayoutParams(iconPx, iconPx));
        TextView tv = new TextView(this);
        tv.setText("HSCar");
        tv.setTextColor(Theme.FG);
        tv.setTextSize(12);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPadding(px(2), px(4), px(2), 0);
        cell.addView(tv, new LinearLayout.LayoutParams(-1, -2));
        cell.setOnClickListener(v -> SettingsActivity.open(this));
        Motion.press(cell);
        return cell;
    }

    private void renderDots() {
        dots.removeAllViews();
        int n = pageCount();
        if (n < 2) return;
        for (int i = 0; i < n; i++) {
            View d = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(i == page ? Theme.DOT_ON : Theme.DOT_OFF);
            d.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(8), px(8));
            lp.leftMargin = lp.rightMargin = px(5);
            final int target = i;
            d.setOnClickListener(v -> showAppsPage(target));
            dots.addView(d, lp);
        }
    }

    private void showAppMenu(final AppRepo.App a) {
        final boolean fav = repo.favs().contains(a.key);
        final List<String> items = new ArrayList<>(Arrays.asList(
                fav ? "Убрать из избранного" : "В избранное",
                "На главную: зона 1 (большая)", "На главную: зона 2", "На главную: зона 3",
                "О приложении"));
        dialog(a.label, items, it -> {
            if (it.startsWith("На главную")) chooseZoneContent(items.indexOf(it) - 1, a);
            else if (it.equals("О приложении")) appInfo(a);
            else if (!repo.toggleFav(a)) toast("В панели помещается " + repo.favMax() + " приложений — число меняется в настройках");
        });
    }

    // ---------------------------------------------------------------- утилиты

    private void launch(AppRepo.App a) { launch(a.cn); }

    private void launch(ComponentName cn) {
        try {
            Hidden.startOnDefaultDisplay(this, new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER).setComponent(cn)
                    .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        } catch (ActivityNotFoundException | SecurityException e) {
            toast("Не удалось открыть");
        }
    }

    private void appInfo(AppRepo.App a) {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.pkg, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) { toast("Не удалось открыть"); }
    }

    interface Pick { void on(String item); }

    private void dialog(String title, List<String> items, Pick pick) {
        final String[] arr = items.toArray(new String[0]);
        new AlertDialog.Builder(this, Theme.dialog())
                .setTitle(title)
                .setItems(arr, (d, w) -> pick.on(arr[w]))
                .show();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private static int parseInt(String s) { try { return Integer.parseInt(s); } catch (NumberFormatException e) { return -1; } }

    // ---------------------------------------------------------------- виды

    /** Зона главной: удержание открывает меню (у живого окна — кнопка «⋯» в углу). */
    private final class ZoneFrame extends FrameLayout {
        final int index;
        int widgetId = -1;
        LiveView live;
        /** Заглушка, поставленная до смены темы (снимок кадра); снимается, когда приложение нарисует новый кадр. */
        View themeCover;
        boolean themeAwaiting;
        private final int slop;
        private float x0, y0;
        private boolean fired;
        private final Runnable longPress;

        ZoneFrame(Context c, int index) {
            super(c);
            this.index = index;
            this.longPress = () -> {
                fired = true;
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                showZoneMenu(index);
            };
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
            setBackground(card());
            setClipToOutline(true);
        }

        String shownCfg;
        private View editCover;

        /** Затемнение «Настроить» поверх зоны в режиме настройки; перехватывает касания у живого окна. */
        void syncEdit(boolean animate) {
            invalidate();                 // ручка: скрыта в режиме настройки
            if (editing) {
                if (editCover == null) {
                    TextView t = new TextView(getContext());
                    t.setText("Зона " + (index + 1) + "\nНастроить");
                    t.setTextColor(Theme.FG);
                    t.setTextSize(20);
                    t.setGravity(Gravity.CENTER);
                    GradientDrawable g = new GradientDrawable();
                    g.setColor(Theme.SCRIM);
                    g.setCornerRadius(px(18));
                    g.setStroke(px(2), 0xFF0A84FF);
                    t.setBackground(g);
                    t.setOnClickListener(v -> showZoneMenu(index));
                    editCover = t;
                }
                if (editCover.getParent() == null) addView(editCover, new FrameLayout.LayoutParams(-1, -1));
                else editCover.bringToFront();
                editCover.animate().cancel();
                if (animate) { editCover.setAlpha(0f); editCover.animate().alpha(1f).setDuration(ANIM_MS).start(); }
                else editCover.setAlpha(1f);
            } else if (editCover != null && editCover.getParent() != null) {
                final View c = editCover;
                c.animate().cancel();
                if (animate) c.animate().alpha(0f).setDuration(ANIM_MS).withEndAction(() -> removeView(c)).start();
                else removeView(c);
            }
        }

        void dropEditCover() {
            if (editCover != null && editCover.getParent() != null) removeView(editCover);
            editCover = null;
        }

        private void track(MotionEvent e) {
            if (live != null) return;   // в живом окне удержание принадлежит приложению
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    fired = false; x0 = e.getX(); y0 = e.getY();
                    removeCallbacks(longPress);
                    postDelayed(longPress, ViewConfiguration.getLongPressTimeout());
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(e.getX() - x0) > slop || Math.abs(e.getY() - y0) > slop) removeCallbacks(longPress);
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(longPress);
                    break;
                default:
                    break;
            }
        }

        // ---- ручка вверху зоны: двойное касание — на весь экран, перетаскивание на другую зону — поменять местами.
        // Внутри живого окна двойное касание и свайпы принадлежат приложению (карта, плеер), поэтому жесты — на ручке.
        private final android.graphics.Paint gripPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF gripRect = new android.graphics.RectF();
        private boolean gripActive, gripDragging;
        private float gripGlow;          // 0..1 — подсветка ручки при касании
        private long lastGripTap;
        private float tapX, tapY;
        /** Одиночное касание ручки, не ставшее двойным, отдаётся приложению: под ручкой бывает строка поиска. */
        private final Runnable gripTapToApp = () -> passTap(tapX, tapY);

        boolean hasContent() { return shownCfg != null && !shownCfg.isEmpty() && !HIDDEN.equals(shownCfg); }

        private boolean showGrip() { return !editing && hasContent() && getWidth() > px(120); }

        /**
         * Верх ручки в координатах зоны. Касание, начатое у самого верха экрана (выше порога системного жеста
         * «свайп сверху», 24dp), система забирает себе и при тяге вниз выдвигает полоску строки состояния
         * с затемнением — поэтому ручка и её зона касания начинаются ниже этого порога.
         */
        private int gripTop() {
            int[] at = new int[2];
            getLocationOnScreen(at);
            return Math.max(0, topEdgeGuard() - at[1]);
        }

        /** Зона касания ручки — только вокруг самой полоски (в узком окне под ней строка поиска приложения). */
        private boolean inGrip(float x, float y) {
            float half = Math.min(px(48), getWidth() / 4f);
            int top = gripTop();
            return y >= top && y < top + px(28) && Math.abs(x - getWidth() / 2f) < half;
        }

        private void passTap(float x, float y) {
            View v = content();
            if (v == null) return;
            long t = android.os.SystemClock.uptimeMillis();
            float lx = x - v.getLeft(), ly = y - v.getTop();
            MotionEvent d = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, lx, ly, 0);
            MotionEvent u = MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, lx, ly, 0);
            v.dispatchTouchEvent(d);
            v.dispatchTouchEvent(u);
            d.recycle();
            u.recycle();
        }

        @Override
        protected void dispatchDraw(Canvas c) {
            super.dispatchDraw(c);
            if (!showGrip()) return;
            float w = px(44) + px(12) * gripGlow, h = px(5), cx = getWidth() / 2f, y = gripTop() + px(9);
            gripRect.set(cx - w / 2, y, cx + w / 2, y + h);
            // Тёмная обводка — ручку видно и на светлой карте, и на тёмном видео.
            gripPaint.setStyle(android.graphics.Paint.Style.FILL);
            gripPaint.setColor(0x73000000);
            c.drawRoundRect(gripRect.left - px(1.5f), gripRect.top - px(1.5f), gripRect.right + px(1.5f), gripRect.bottom + px(1.5f),
                    h, h, gripPaint);
            gripPaint.setColor(gripGlow > 0 ? 0xFF0A84FF : 0xD9FFFFFF);
            c.drawRoundRect(gripRect, h / 2, h / 2, gripPaint);
        }

        private void glow(boolean on) {
            gripGlow = on ? 1f : 0f;
            invalidate();
        }

        private boolean gripTouch(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    gripDragging = false; x0 = e.getX(); y0 = e.getY();
                    removeCallbacks(gripTapToApp);
                    glow(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!gripDragging && Math.hypot(e.getX() - x0, e.getY() - y0) > slop * 2) {
                        gripDragging = true;
                        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                        setForeground(dragShade());
                    }
                    if (gripDragging) dragOver(index, e.getRawX(), e.getRawY());
                    return true;
                case MotionEvent.ACTION_UP: {
                    glow(false);
                    gripActive = false;
                    if (gripDragging) {
                        gripDragging = false;
                        setForeground(null);
                        int target = dragOver(-1, e.getRawX(), e.getRawY());
                        if (target >= 0 && target != index) swapZones(index, target);
                        return true;
                    }
                    long now = android.os.SystemClock.uptimeMillis();
                    int dbl = ViewConfiguration.getDoubleTapTimeout();
                    if (now - lastGripTap < dbl + 100) { lastGripTap = 0; removeCallbacks(gripTapToApp); openZoneFull(index); }
                    else {
                        lastGripTap = now;
                        tapX = x0; tapY = y0;
                        postDelayed(gripTapToApp, dbl + 100);
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    glow(false);
                    gripActive = false;
                    if (gripDragging) { gripDragging = false; setForeground(null); dragOver(-1, -1, -1); }
                    return true;
                default:
                    return true;
            }
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN && showGrip() && inGrip(e.getX(), e.getY())) {
                gripActive = true;
                removeCallbacks(longPress);
                return true;
            }
            if (gripActive) return true;
            track(e);
            return fired && live == null;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (gripActive) return gripTouch(e);
            track(e);
            return true;
        }

        /** Содержимое зоны (без затемнения режима настройки и заглушки смены темы). */
        View content() {
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (v != editCover && v != themeCover) return v;
            }
            return null;
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            pushWidgetSize();
        }

        void pushWidgetSize() {
            if (widgetId <= 0 || getWidth() == 0) return;
            final int id = widgetId;
            final int wDp = (int) (getWidth() / dp), hDp = (int) (getHeight() / dp);
            post(() -> {
                Bundle o = new Bundle();
                o.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, wDp);
                o.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, wDp);
                o.putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, hDp);
                o.putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, hDp);
                try { awm.updateAppWidgetOptions(id, o); } catch (RuntimeException ignored) { }
            });
        }
    }

    /**
     * Главная: три зоны, размеры задаются двумя долями (сохраняются).
     * splitX — доля ширины большой зоны (0 — убрана, 1 — убрана правая колонка);
     * splitY — доля высоты зоны 2 в правой колонке (0 — убрана зона 2, 1 — убрана зона 3).
     * В режиме настройки ручки на границах меняют доли; зоны перекладываются один раз — при отпускании.
     */
    private final class Dash extends FrameLayout {
        private static final String K_X = "splitX", K_Y = "splitY";
        private static final float SNAP_EDGE = 0.1f, MAGNET = 0.03f;
        private final int pad = px(10), gap = px(10);
        private float sx, sy;                    // текущие доли
        private float dx = -1, dy = -1;          // доли во время перетаскивания (-1 — нет)
        private final Handle hx, hy;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), stroke = new Paint(Paint.ANTI_ALIAS_FLAG),
                text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF[] tmp = { new RectF(), new RectF(), new RectF() };

        Dash(Context c) {
            super(c);
            sx = clamp(repo.prefs.getFloat(K_X, PHI));
            sy = clamp(repo.prefs.getFloat(K_Y, PHI));
            for (ZoneFrame z : zones) addView(z);
            hx = new Handle(c, true);
            hy = new Handle(c, false);
            addView(hx);
            addView(hy);
            fill.setColor(0x400A84FF);
            stroke.setColor(0xFF0A84FF);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(px(2));
            text.setColor(Theme.FG);
            text.setTextSize(px(20));
            text.setTextAlign(Paint.Align.CENTER);
            setWillNotDraw(false);
            syncVisibility();
        }

        private float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }

        void recolor() { text.setColor(Theme.FG); invalidate(); }

        boolean visible(int z) { return visible(z, sx, sy); }

        private boolean visible(int z, float x, float y) {
            switch (z) {
                case 0:  return x > 0f;
                case 1:  return x < 1f && y > 0f;
                default: return x < 1f && y < 1f;
            }
        }

        int visibleCount() { int n = 0; for (int z = 0; z < 3; z++) if (visible(z)) n++; return n; }

        boolean isDefault() { return Math.abs(sx - PHI) < 0.005f && Math.abs(sy - PHI) < 0.005f; }

        void remove(int z) {
            float x = sx, y = sy;
            if (z == 0) x = 0f;
            else if (z == 1) { if (y >= 1f) x = 1f; else y = 0f; }
            else { if (y <= 0f) x = 1f; else y = 1f; }
            if (x >= 1f && sx <= 0f) return;     // все зоны убирать нельзя
            commit(x, y);
        }

        void reveal(int z) {
            float x = sx, y = sy;
            if (z == 0 && x <= 0f) x = PHI;
            if (z > 0 && x >= 1f) x = PHI;
            if (z == 1 && y <= 0f) y = PHI;
            if (z == 2 && y >= 1f) y = PHI;
            commit(x, y);
        }

        void commit(float x, float y) {
            sx = clamp(x); sy = clamp(y);
            repo.save(repo.prefs.edit().putFloat(K_X, sx).putFloat(K_Y, sy));
            syncVisibility();
            requestLayout();
            for (int z = 0; z < 3; z++) renderZone(z);
        }

        void syncVisibility() {
            for (int z = 0; z < 3; z++) zones[z].setVisibility(visible(z) ? VISIBLE : GONE);
            hx.setVisibility(editing ? VISIBLE : GONE);
            hy.setVisibility(editing && sx < 1f ? VISIBLE : GONE);
        }

        /** Прямоугольники зон для долей x, y (пустой — зона убрана). */
        private void rects(float x, float y, int w, int h) {
            float l = pad, t = pad, r = w - pad, b = h - pad;
            float iw = r - l, ih = b - t;
            float split = l + (iw - gap) * x;
            if (x <= 0f) tmp[0].setEmpty(); else tmp[0].set(l, t, x >= 1f ? r : split, b);
            float cl = x <= 0f ? l : split + gap;
            float splitY = t + (ih - gap) * y;
            if (x >= 1f || y <= 0f) tmp[1].setEmpty(); else tmp[1].set(cl, t, r, y >= 1f ? b : splitY);
            if (x >= 1f || y >= 1f) tmp[2].setEmpty(); else tmp[2].set(cl, y <= 0f ? t : splitY + gap, r, b);
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec), h = MeasureSpec.getSize(hSpec);
            setMeasuredDimension(w, h);
            rects(sx, sy, w, h);
            for (int z = 0; z < 3; z++) {
                RectF rf = tmp[z];
                zones[z].measure(MeasureSpec.makeMeasureSpec(Math.max(0, (int) rf.width()), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(Math.max(0, (int) rf.height()), MeasureSpec.EXACTLY));
            }
            int thick = px(44), len = px(120);
            hx.measure(MeasureSpec.makeMeasureSpec(thick, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(len, MeasureSpec.EXACTLY));
            hy.measure(MeasureSpec.makeMeasureSpec(len, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(thick, MeasureSpec.EXACTLY));
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l, h = b - t;
            rects(sx, sy, w, h);
            for (int z = 0; z < 3; z++) {
                RectF rf = tmp[z];
                zones[z].layout((int) rf.left, (int) rf.top, (int) rf.right, (int) rf.bottom);
            }
            placeHandles(dx >= 0 ? dx : sx, dy >= 0 ? dy : sy, w, h);
        }

        private void placeHandles(float x, float y, int w, int h) {
            float iw = w - 2f * pad, ih = h - 2f * pad;
            int cx = Math.round(pad + (iw - gap) * x + gap / 2f);
            int hw = hx.getMeasuredWidth(), hh = hx.getMeasuredHeight();
            // Не у самых краёв: там системные жесты (снизу — «Домой», справа — «Назад», сверху — шторка).
            int edge = px(40);
            cx = Math.max(hw / 2, Math.min(w - hw / 2 - edge, cx));
            hx.layout(cx - hw / 2, h / 2 - hh / 2, cx + hw / 2, h / 2 + hh / 2);

            float cl = x <= 0f ? pad : pad + (iw - gap) * x + gap;
            int ccx = Math.round((cl + w - pad) / 2f);
            int cy = Math.round(pad + (ih - gap) * y + gap / 2f);
            int vw = hy.getMeasuredWidth(), vh = hy.getMeasuredHeight();
            cy = Math.max(vh / 2 + edge, Math.min(h - vh / 2 - edge, cy));
            hy.layout(ccx - vw / 2, cy - vh / 2, ccx + vw / 2, cy + vh / 2);
        }

        /** Доля из координаты пальца: прилипание к краю (убрать зону), к золотому сечению и середине. */
        private float ratio(float pos, float start, float span) {
            float v = clamp((pos - start) / span);
            if (v < SNAP_EDGE) return 0f;
            if (v > 1f - SNAP_EDGE) return 1f;
            for (float m : new float[]{ PHI, 1f - PHI, 0.5f }) if (Math.abs(v - m) < MAGNET) return m;
            return v;
        }

        void drag(boolean vertical, float rawX, float rawY, boolean done) {
            int[] loc = new int[2];
            getLocationOnScreen(loc);
            float w = getWidth(), h = getHeight(), iw = w - 2f * pad, ih = h - 2f * pad;
            float x = dx >= 0 ? dx : sx, y = dy >= 0 ? dy : sy;
            if (vertical) x = ratio(rawX - loc[0], pad + gap / 2f, iw - gap);
            else y = ratio(rawY - loc[1], pad + gap / 2f, ih - gap);
            if (done) {
                dx = dy = -1;
                if (x != sx || y != sy) {
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                    commit(x, y);
                } else requestLayout();
            } else {
                dx = x; dy = y;
                placeHandles(x, y, (int) w, (int) h);
            }
            invalidate();
        }

        /** Предпросмотр новых границ поверх зон во время перетаскивания. */
        @Override
        protected void dispatchDraw(Canvas c) {
            super.dispatchDraw(c);
            if (dx < 0 && dy < 0) return;
            float x = dx >= 0 ? dx : sx, y = dy >= 0 ? dy : sy;
            c.drawColor(0x99000000);
            rects(x, y, getWidth(), getHeight());
            float rad = px(18);
            for (int z = 0; z < 3; z++) {
                RectF rf = tmp[z];
                if (rf.isEmpty()) continue;
                c.drawRoundRect(rf, rad, rad, fill);
                c.drawRoundRect(rf, rad, rad, stroke);
                c.drawText("Зона " + (z + 1), rf.centerX(), rf.centerY() + px(7), text);
            }
            StringBuilder gone = new StringBuilder();
            for (int z = 0; z < 3; z++) if (visible(z) && !visible(z, x, y)) gone.append(gone.length() > 0 ? ", " : "").append(z + 1);
            if (gone.length() > 0) {
                c.drawText("Будет убрана: зона " + gone, getWidth() / 2f, getHeight() - px(28), text);
            }
            // ручки рисуем поверх затемнения
            drawChild(c, hx, getDrawingTime());
            if (hy.getVisibility() == VISIBLE) drawChild(c, hy, getDrawingTime());
        }

        /** Ручка на границе зон (видна только в режиме настройки). */
        private final class Handle extends View {
            private final boolean vertical;
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF rf = new RectF();

            Handle(Context c, boolean vertical) {
                super(c);
                this.vertical = vertical;
                p.setColor(0xFF0A84FF);
                setContentDescription(vertical ? "Ширина зон" : "Высота зон");
            }

            @Override
            protected void onDraw(Canvas c) {
                float w = getWidth(), h = getHeight(), t = px(8), len = px(72);
                if (vertical) rf.set((w - t) / 2, (h - len) / 2, (w + t) / 2, (h + len) / 2);
                else rf.set((w - len) / 2, (h - t) / 2, (w + len) / 2, (h + t) / 2);
                p.setColor(0xFFFFFFFF);
                rf.inset(-px(2), -px(2));
                c.drawRoundRect(rf, t, t, p);
                rf.inset(px(2), px(2));
                p.setColor(0xFF0A84FF);
                c.drawRoundRect(rf, t / 2, t / 2, p);
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        getParent().requestDisallowInterceptTouchEvent(true);
                        drag(vertical, e.getRawX(), e.getRawY(), false);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        drag(vertical, e.getRawX(), e.getRawY(), false);
                        return true;
                    case MotionEvent.ACTION_UP:
                        drag(vertical, e.getRawX(), e.getRawY(), true);
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        dx = dy = -1;
                        Dash.this.requestLayout();
                        Dash.this.invalidate();
                        return true;
                    default:
                        return true;
                }
            }
        }
    }

    /**
     * Страницы списка: страница едет за пальцем, соседняя выезжает рядом; по отпусканию — доводка с замедлением
     * (или возврат, если сдвиг мал). Анимируется только translationX на аппаратном слое. Нажатия уходят значкам.
     */
    private final class Pager extends FrameLayout {
        private final int slop, flingPx;
        private float downX, downY;
        private int lastW, lastH;
        private boolean dragging;
        private int nb = -1;                       // индекс соседней страницы, которая сейчас видна
        private android.view.VelocityTracker vt;

        Pager(Context c) {
            super(c);
            ViewConfiguration vc = ViewConfiguration.get(c);
            slop = vc.getScaledTouchSlop();
            flingPx = vc.getScaledMinimumFlingVelocity() * 6;
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (w != lastW || h != lastH) { lastW = w; lastH = h; post(MainActivity.this::renderAppsPage); }
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            track(e);
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { downX = e.getX(); downY = e.getY(); dragging = false; }
            else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                float dx = e.getX() - downX, dy = e.getY() - downY;
                return Math.abs(dx) > slop * 2 && Math.abs(dx) > Math.abs(dy) * 1.5f;
            }
            return false;
        }

        private void track(MotionEvent e) {
            if (vt == null) vt = android.view.VelocityTracker.obtain();
            vt.addMovement(e);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            track(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getX(); downY = e.getY(); dragging = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    drag(e.getX() - downX);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    float dx = e.getX() - downX;
                    float vx = 0;
                    if (vt != null) { vt.computeCurrentVelocity(1000); vx = vt.getXVelocity(); vt.recycle(); vt = null; }
                    if (dragging) settle(dx, vx);
                    dragging = false;
                    return true;
                }
                default:
                    return true;
            }
        }

        private View pageView(int i) { return i >= 0 && i < pageViews.size() ? pageViews.get(i) : null; }

        private void drag(float dx) {
            View cur = pageView(page);
            if (cur == null || getWidth() == 0) return;
            if (!dragging) { dragging = true; cur.animate().cancel(); }
            int want = page + (dx < 0 ? 1 : -1);
            View n = pageView(want);
            if (nb != want) {                      // сменилось направление — убрать прежнюю соседку
                View old = pageView(nb);
                if (old != null) { old.animate().cancel(); old.setVisibility(View.GONE); old.setTranslationX(0f); }
                nb = n != null ? want : -1;
                if (n != null) { n.animate().cancel(); n.setVisibility(View.VISIBLE); }
            }
            if (n == null) { cur.setTranslationX(dx * 0.3f); return; }   // край списка — «резинка»
            cur.setTranslationX(dx);
            n.setTranslationX(dx + (dx < 0 ? getWidth() : -getWidth()));
        }

        private void settle(float dx, float vx) {
            final View cur = pageView(page), n = pageView(nb);
            final int w = getWidth();
            boolean go = n != null && (Math.abs(dx) > w / 5f || (Math.abs(vx) > flingPx && Math.signum(vx) == Math.signum(dx)));
            if (cur == null) return;
            if (go) {
                final int target = nb;
                float dir = dx < 0 ? -1 : 1;
                cur.animate().translationX(dir * w).setDuration(Motion.PAGE_MS).setInterpolator(Motion.EASE).withLayer()
                        .withEndAction(() -> { cur.setVisibility(View.GONE); cur.setTranslationX(0f); }).start();
                n.animate().translationX(0f).setDuration(Motion.PAGE_MS).setInterpolator(Motion.EASE).withLayer().start();
                page = target;
                nb = -1;
                renderDots();
            } else {
                cur.animate().translationX(0f).setDuration(Motion.PAGE_MS - 40).setInterpolator(Motion.EASE).withLayer().start();
                if (n != null) {
                    float off = dx < 0 ? w : -w;
                    n.animate().translationX(off).setDuration(Motion.PAGE_MS - 40).setInterpolator(Motion.EASE).withLayer()
                            .withEndAction(() -> { n.setVisibility(View.GONE); n.setTranslationX(0f); }).start();
                }
                nb = -1;
            }
        }
    }
}
