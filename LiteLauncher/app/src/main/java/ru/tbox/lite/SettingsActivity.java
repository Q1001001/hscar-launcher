package ru.tbox.lite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/**
 * Настройки лаунчера. Каждый раздел помещается на один экран без прокрутки (1920×1080): не больше двух колонок,
 * пояснения — по кнопке «?» у заголовка.
 */
public class SettingsActivity extends Activity {

    static void open(Context c) {
        try { c.startActivity(new Intent(c, SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (RuntimeException ignored) { }
    }

    private static final String[] SECTIONS = { "Тема", "Цвета", "Панель и экран", "Производительность", "Система" };
    private static final int S_THEME = 0, S_COLORS = 1, S_PANEL = 2, S_PERF = 3, S_SYSTEM = 4;
    private static int sSection;

    private float dp;
    private LinearLayout nav, page, pageRoot;
    /** Какую тему правим в «Цветах» (по умолчанию — текущую). */
    private Boolean colorDark;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private int px(float v) { return Math.round(v * dp); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        geometry = DockService.geometry(this);
        Hidden.edgeToEdge(this);
        Theme.update(this);
        dp = getResources().getDisplayMetrics().density;
        build();
    }

    /** Тема, в которой построен экран: общую Theme.dark мог уже обновить док раньше нас. */
    private boolean builtDark;

    private void build() {
        builtDark = Theme.dark;
        getWindow().getDecorView().setBackgroundColor(Theme.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackground(Theme.listBackground());

        nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        nav.setPadding(px(20), px(24), px(12), px(24));
        TextView title = text("Настройки", 26, Theme.FG, true);
        title.setPadding(px(12), 0, 0, px(20));
        nav.addView(title);
        root.addView(nav, new LinearLayout.LayoutParams(px(260), -1));

        ScrollView sv = new ScrollView(this);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setVerticalScrollBarEnabled(false);
        pageRoot = new LinearLayout(this);
        pageRoot.setOrientation(LinearLayout.VERTICAL);
        pageRoot.setPadding(px(16), px(24), px(32), px(24));
        sv.addView(pageRoot, new FrameLayout.LayoutParams(-1, -2));
        root.addView(sv, new LinearLayout.LayoutParams(0, -1, 1f));

        setContentView(root);
        showSection(sSection);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        }
    }

    /** Размер экрана и плотность при создании: прошивка меняет их на ходу под экран магнитолы. */
    private String geometry;

    @Override
    public void onConfigurationChanged(android.content.res.Configuration nc) {
        super.onConfigurationChanged(nc);
        if (!DockService.geometry(this).equals(geometry)) { Theme.update(this); recreate(); return; }
        if (Theme.isNight(nc) != builtDark) { Theme.update(this); rebuild(); }
    }

    @Override protected void onPause() { ui.removeCallbacks(statusTick); super.onPause(); }
    @Override protected void onResume() { super.onResume(); Motion.enable(); if (sSection == S_PERF) ui.post(statusTick); }

    private void rebuild() { ui.removeCallbacks(statusTick); build(); }

    private void showSection(int s) {
        if (s < 0 || s >= SECTIONS.length) s = 0;
        sSection = s;
        ui.removeCallbacks(statusTick);
        while (nav.getChildCount() > 1) nav.removeViewAt(1);
        for (int i = 0; i < SECTIONS.length; i++) {
            final int idx = i;
            TextView t = text(SECTIONS[i], 19, i == s ? Theme.FG : Theme.DIM, i == s);
            t.setPadding(px(16), px(14), px(16), px(14));
            if (i == s) t.setBackground(round(Theme.CARD, 14));
            t.setOnClickListener(v -> showSection(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = px(6);
            nav.addView(t, lp);
        }
        pageRoot.removeAllViews();
        page = pageRoot;
        switch (s) {
            case S_THEME: buildTheme(); break;
            case S_COLORS: buildColors(); break;
            case S_PANEL: buildPanel(); break;
            case S_PERF: buildPerf(); break;
            default: buildSys();
        }
        page = pageRoot;
        pageRoot.animate().cancel();
        pageRoot.setAlpha(0f);
        pageRoot.setTranslationY(px(10));
        pageRoot.animate().alpha(1f).translationY(0f).setDuration(Motion.SCREEN_MS).setInterpolator(Motion.EASE).withLayer().start();
    }

    // ================================================================ Тема

    private void buildTheme() {
        header("Тема", "Тема меняет и лаунчер, и системный ночной режим: VK Видео, YouTube и другие приложения перекрашиваются вместе с ним.\n\n" +
                "Быстрое переключение — кнопка темы на боковой панели: нажатие — тёмная/светлая, удержание — по расписанию (на кнопке появится «A»).");
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        int mode = Theme.mode(this);
        String[] names = { "Тёмная", "Светлая", "По расписанию" };
        int[] modes = { Theme.DARK, Theme.LIGHT, Theme.AUTO };
        for (int i = 0; i < 3; i++) {
            final int m = modes[i];
            TextView b = chip(names[i], m == mode);
            b.setOnClickListener(v -> { Theme.setMode(this, m); ui.postDelayed(this::rebuild, 400); });
            seg.addView(b, chipLp());
        }
        page.addView(seg);

        final boolean auto = mode == Theme.AUTO;
        int autoFrom = page.getChildCount();
        header("Кто переключает тему", "Действует только в режиме «По расписанию»; при «Тёмная» и «Светлая» тема не меняется сама.\n\n" +
                "«HSCar» — по расписанию HSCar (диапазон вручную или по восходу и закату).\n\n" +
                "«Магнитола» — по сигналу ночного режима, который магнитола передаёт через CarPlay (обычно — по включению фар " +
                "или датчику света). Его применяет штатное приложение прошивки; расписание HSCar при этом не вмешивается.\n\nЕсли тема начнёт сама «мигать» в машине — " +
                "значит, магнитола и HSCar спорят: выберите один источник. Все переключения пишутся в журнал диагностики.");
        LinearLayout src = new LinearLayout(this);
        src.setOrientation(LinearLayout.HORIZONTAL);
        final boolean carSrc = Theme.carSource(this);
        for (final boolean car : new boolean[]{ false, true }) {
            TextView b = chip(car ? "Магнитола" : "HSCar", car == carSrc);
            b.setOnClickListener(v -> { if (car != Theme.carSource(this)) { Theme.setCarSource(this, car); showSection(S_THEME); } });
            src.addView(b, chipLp());
        }
        page.addView(src);
        if (!auto) inactive(autoFrom);

        int schedFrom = page.getChildCount();
        buildSchedule();
        if (!auto || carSrc) inactive(schedFrom);

        header("Обои", "Системные обои в стиле экрана загрузки HSCar: тёмные или светлые, меняются вместе с темой. " +
                "Сам лаунчер обои не показывает — они видны на экранах настройки виджетов и в полупрозрачных окнах других " +
                "приложений, где раньше проступали обои прошивки. Если выключить — вернутся обои прошивки.");
        LinearLayout wc = card();
        wc.addView(sw("Обои в стиле HSCar", Wallpaper.enabled(this), (b, on) -> Wallpaper.setEnabled(this, on), true));
        page.addView(wc, cardLp());
    }

    // ================================================================ Цвета

    private void buildColors() {
        final boolean d = colorDark != null ? colorDark : Theme.dark;
        header("Цвета", "Восемь цветов для каждой темы. Нажатие на цвет — выбор из 72 образцов или HEX-код; «•» — цвет изменён. " +
                "Правится выбранная здесь тема, даже если сейчас включена другая.");
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        for (final boolean t : new boolean[]{ true, false }) {
            TextView b = chip((t ? "Тёмная тема" : "Светлая тема") + (t == Theme.dark ? "  ·  включена" : ""), t == d);
            b.setOnClickListener(v -> { colorDark = t; showSection(S_COLORS); });
            seg.addView(b, chipLp());
        }
        page.addView(seg);

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(2);
        grid.setBackground(round(Theme.CARD, 18));
        grid.setPadding(px(6), px(8), px(6), px(8));
        for (int i = 0; i < Theme.ROLES.length; i++) {
            final int role = i;
            int col = Theme.color(d, i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(12), px(12), px(16), px(12));
            View sw = new View(this);
            GradientDrawable g = round(col, 10);
            g.setStroke(px(1), 0x40808080);
            sw.setBackground(g);
            row.addView(sw, new LinearLayout.LayoutParams(px(52), px(36)));
            boolean solidBg = !Theme.gradient() && i == Theme.ROLE_LIST_TOP;
            boolean off = !Theme.gradient() && i == Theme.ROLE_LIST_BOTTOM;
            TextView name = text(solidBg ? "Фон списка и настроек" : Theme.ROLE_NAMES[i], 17, Theme.FG, false);
            name.setPadding(px(16), 0, 0, 0);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            row.addView(text(hex(col) + (Theme.isCustom(d, i) ? "  •" : ""), 15, Theme.DIM, false));
            if (off) { row.setAlpha(0.35f); row.setEnabled(false); }   // без градиента «низ» не участвует: фон — цвет «верх»
            else row.setOnClickListener(v -> pickColor(d, role));
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(GridLayout.spec(i / 2), GridLayout.spec(i % 2, 1f));
            lp.width = 0;
            grid.addView(row, lp);
        }
        LinearLayout.LayoutParams glp = cardLp();
        glp.topMargin = px(16);
        page.addView(grid, glp);

        LinearLayout gc = card();
        gc.addView(sw("Градиент фона списка и настроек", Theme.gradient(), (b, on) -> {
            Theme.setGradient(this, on);
            rebuild();
        }, true));
        TextView gi = text("На магнитоле градиент может идти полосами (картинка сжимается видеопотоком). Выключен — фон ровный, " +
                "цвета «Фон списка и настроек»; второй цвет градиента не используется.", 14, Theme.DIM, false);
        gi.setPadding(px(18), 0, px(18), px(12));
        gc.addView(gi);
        LinearLayout.LayoutParams gclp = cardLp();
        gclp.topMargin = px(16);
        page.addView(gc, gclp);

        TextView reset = chip("Вернуть цвета по умолчанию", false);
        reset.setOnClickListener(v -> { Theme.resetColors(this, d); showSection(S_COLORS); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = px(16);
        page.addView(reset, lp);
    }

    // ================================================================ Панель и экран

    private void buildPanel() {
        LinearLayout[] col = columns();
        page = col[0];
        header("Боковая панель", "От " + AppRepo.FAV_MIN + " до " + AppRepo.FAV_LIMIT + " избранных. Чем меньше мест, тем больше расстояние между значками: " +
                "для езды по неровной дороге лучше 5–6. Лишние избранные не удаляются, а просто не показываются.");
        LinearLayout dockCard = card();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(18), px(8), px(12), px(8));
        row.addView(text("Избранных", 17, Theme.FG, false), new LinearLayout.LayoutParams(0, -2, 1f));
        final AppRepo repo = AppRepo.get(this);
        final TextView cnt = text(String.valueOf(repo.favMax()), 20, Theme.FG, true);
        cnt.setGravity(Gravity.CENTER);
        TextView minus = inChip("−"), plus = inChip("+");
        minus.setOnClickListener(x -> { repo.setFavMax(repo.favMax() - 1); cnt.setText(String.valueOf(repo.favMax())); });
        plus.setOnClickListener(x -> { repo.setFavMax(repo.favMax() + 1); cnt.setText(String.valueOf(repo.favMax())); });
        row.addView(minus, new LinearLayout.LayoutParams(px(56), px(48)));
        row.addView(cnt, new LinearLayout.LayoutParams(px(72), -2));
        row.addView(plus, new LinearLayout.LayoutParams(px(56), px(48)));
        dockCard.addView(row);
        page.addView(dockCard, cardLp());

        header("Список приложений", "Сетка списка приложений. Значки подстраиваются под размер ячейки: меньше ячеек — крупнее значки и надёжнее попадание на ходу.");
        LinearLayout grid = card();
        gridStepper(grid, "Столбцов", MainActivity.K_COLS, 7, MainActivity.COLS_MIN, MainActivity.COLS_MAX, repo);
        gridStepper(grid, "Строк", MainActivity.K_ROWS, 5, MainActivity.ROWS_MIN, MainActivity.ROWS_MAX, repo);
        page.addView(grid, cardLp());

        page = col[1];
        buildMusic();

        header("Живые окна на главной", "Разрешение, в котором приложения рисуются в зонах главной (Навигатор, VK Видео). На 75 % пикселей почти вдвое меньше, " +
                "на 50 % — вчетверо: меньше нагрузка на видеоядро, картинка мягче. Раскладка приложения не меняется. Применяется при возврате на главную.\n\n" +
                "Замер 28.11: заметного выигрыша нет — узкое место не пиксели, поэтому по умолчанию «Полное».");
        LinearLayout lsRow = new LinearLayout(this);
        lsRow.setOrientation(LinearLayout.HORIZONTAL);
        final int curLs = repo.prefs.getInt(MainActivity.K_LIVE_SCALE, 100);
        for (final int pct : new int[]{ 100, 75, 50 }) {
            TextView c2 = chip(pct == 100 ? "Полное" : pct + " %", pct == curLs);
            c2.setOnClickListener(x -> { repo.save(repo.prefs.edit().putInt(MainActivity.K_LIVE_SCALE, pct)); showSection(S_PANEL); });
            lsRow.addView(c2, chipLp());
        }
        page.addView(lsRow);

    }

    /**
     * Переключатель в цветах темы. Стандартный (бирюзовый бегунок на бледной дорожке) на светлой теме почти не виден:
     * включён — синий бегунок на синей дорожке, выключен — светлый бегунок с обводкой-тенью на серой дорожке.
     */
    private Switch newSwitch() {
        Switch s = new Switch(this);
        int[][] st = { { android.R.attr.state_checked }, {} };
        int thumbOff = Theme.dark ? 0xFFC7C7CC : 0xFFFFFFFF;
        // Дорожка стандартного Switch рисуется полупрозрачной (~30 %), поэтому её цвет берём насыщеннее нужного оттенка.
        int trackOff = Theme.dark ? 0xFFFFFFFF : 0xFF33363D;
        s.setThumbTintList(new android.content.res.ColorStateList(st, new int[]{ Theme.ACCENT, thumbOff }));
        s.setTrackTintList(new android.content.res.ColorStateList(st, new int[]{ Theme.ACCENT, trackOff }));
        s.setTrackTintMode(android.graphics.PorterDuff.Mode.SRC_IN);
        return s;
    }

    private Switch sw(String label, boolean on, android.widget.CompoundButton.OnCheckedChangeListener l, boolean first) {
        Switch s = newSwitch();
        s.setText(label);
        s.setTextColor(Theme.FG);
        s.setTextSize(17);
        s.setPadding(px(18), px(first ? 14 : 4), px(18), px(14));
        s.setChecked(on);
        s.setOnCheckedChangeListener(l);
        return s;
    }

    private void buildMusic() {
        header("Музыка", "Мини-плеер появляется над кнопкой темы, когда играет или стоит на паузе любой плеер: нажатие — пауза/воспроизведение " +
                "и следующий трек, удержание — открыть плеер.\n\nПродолжение: если при выключении зажигания играла музыка, через ~25 с после загрузки " +
                "HSCar запускает тот же плеер. Если перед выключением её поставили на паузу — не запускает. Видео не продолжается.");
        LinearLayout c = card();
        final AppRepo repo = AppRepo.get(this);
        c.addView(sw("Мини-плеер на боковой панели", MediaCtl.barEnabled(this), (b, on) -> {
            repo.save(repo.prefs.edit().putBoolean(MediaCtl.K_PLAYER, on));
            DockService.refreshMedia();
        }, true));
        c.addView(sw("Продолжать после запуска машины", MediaCtl.resumeEnabled(this),
                (b, on) -> repo.save(repo.prefs.edit().putBoolean(MediaCtl.K_RESUME, on)), false));
        page.addView(c, cardLp());
        String last = MediaCtl.lastPlayer(this);
        String name = last;
        if (last != null) try { name = String.valueOf(getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(last, 0))); }
        catch (Exception ignored) { }
        note(name != null ? "Последний плеер: " + name : "Плеер ещё не запоминался");
    }

    private void gridStepper(LinearLayout parent, String label, final String key, int def, final int min, final int max, final AppRepo repo) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(18), px(8), px(12), px(8));
        row.addView(text(label, 17, Theme.FG, false), new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView v = text(String.valueOf(repo.prefs.getInt(key, def)), 20, Theme.FG, true);
        v.setGravity(Gravity.CENTER);
        TextView minus = inChip("−"), plus = inChip("+");
        minus.setOnClickListener(x -> { int n = Math.max(min, Integer.parseInt(v.getText().toString()) - 1); repo.save(repo.prefs.edit().putInt(key, n)); v.setText(String.valueOf(n)); repo.notifyChanged(); });
        plus.setOnClickListener(x -> { int n = Math.min(max, Integer.parseInt(v.getText().toString()) + 1); repo.save(repo.prefs.edit().putInt(key, n)); v.setText(String.valueOf(n)); repo.notifyChanged(); });
        row.addView(minus, new LinearLayout.LayoutParams(px(56), px(48)));
        row.addView(v, new LinearLayout.LayoutParams(px(72), -2));
        row.addView(plus, new LinearLayout.LayoutParams(px(56), px(48)));
        parent.addView(row);
    }

    /** Расписание автотемы: диапазон светлой темы и «по восходу и закату». */
    private void buildSchedule() {
        header("Расписание", "Работает в режиме «По расписанию» с источником «HSCar»: светлая тема в заданном диапазоне, тёмная — в остальное время.\n\n" +
                "«По восходу и закату»: раз в сутки (и при смене места) диапазон пересчитывается — светлая с восхода + " + ThemeAuto.AFTER_SUNRISE +
                " мин, тёмная с заката − " + ThemeAuto.BEFORE_SUNSET + " мин, когда солнце уже (ещё) на 3–4° над горизонтом. Время восхода и заката " +
                "считается на самом боксе по его координатам, без интернета; координаты — последняя точка GPS (её обновляет и Навигатор). " +
                "Нет координат — действует диапазон, заданный вручную.");
        LinearLayout c = card();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(18), px(10), px(12), px(10));
        row.addView(text("Светлая тема", 17, Theme.FG, false), new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(text("с ", 17, Theme.DIM, false));
        TextView from = inChip(ThemeAuto.hhmm(ThemeAuto.start(this)));
        row.addView(from, chipLp());
        row.addView(text("до ", 17, Theme.DIM, false));
        TextView to = inChip(ThemeAuto.hhmm(ThemeAuto.end(this)));
        row.addView(to, new LinearLayout.LayoutParams(-2, -2));
        from.setOnClickListener(x -> pickTime(ThemeAuto.start(this), m -> { ThemeAuto.setRange(this, m, ThemeAuto.end(this)); rebuild(); }));
        to.setOnClickListener(x -> pickTime(ThemeAuto.end(this), m -> { ThemeAuto.setRange(this, ThemeAuto.start(this), m); rebuild(); }));
        c.addView(row);

        Switch sun = newSwitch();
        sun.setText("По восходу и закату (местоположение бокса)");
        sun.setTextColor(Theme.FG);
        sun.setTextSize(17);
        sun.setPadding(px(18), px(6), px(18), px(6));
        sun.setChecked(ThemeAuto.sunAuto(this));
        sun.setOnCheckedChangeListener((b, on) -> { ThemeAuto.setSunAuto(this, on); if (on) ThemeAuto.updateFromSun(this, true); ui.postDelayed(this::rebuild, 300); });
        c.addView(sun);

        TextView st = text(sunStatus(), 14, Theme.DIM, false);
        st.setPadding(px(18), px(2), px(18), px(12));
        st.setLineSpacing(0, 1.15f);
        c.addView(st);
        page.addView(c, cardLp());
    }

    private String sunStatus() {
        android.content.SharedPreferences pr = AppRepo.get(this).prefs;
        if (!pr.contains(ThemeAuto.K_LAT)) return ThemeAuto.sunAuto(this) ? "Координаты пока неизвестны — включите Навигатор или геолокацию; до тех пор действует диапазон выше." : "Диапазон задан вручную.";
        String where = String.format(Locale.ROOT, "%.2f, %.2f", pr.getFloat(ThemeAuto.K_LAT, 0), pr.getFloat(ThemeAuto.K_LON, 0));
        long fix = pr.getLong(ThemeAuto.K_FIX, 0);
        String when = fix > 0 ? new java.text.SimpleDateFormat("dd.MM HH:mm", Locale.ROOT).format(new java.util.Date(fix)) : "—";
        String sunTxt = pr.contains(ThemeAuto.K_RISE)
                ? "Сегодня восход " + ThemeAuto.hhmm(pr.getInt(ThemeAuto.K_RISE, 0)) + ", закат " + ThemeAuto.hhmm(pr.getInt(ThemeAuto.K_SET, 0))
                : "Солнце сегодня не восходит или не заходит — диапазон не меняется";
        return sunTxt + (ThemeAuto.sunAuto(this) ? "" : " (не применяется — переключатель выключен)") + "\nКоординаты " + where + ", точка от " + when;
    }

    interface OnTime { void on(int minutes); }

    private void pickTime(int cur, OnTime done) {
        new android.app.TimePickerDialog(this, Theme.dialog(), (v, h, m) -> done.on(h * 60 + m), cur / 60, cur % 60, true).show();
    }

    private void pickColor(final boolean d, final int role) {
        final int[] chosen = { Theme.color(d, role) };
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(px(20), px(12), px(20), px(4));

        final View preview = new View(this);
        final EditText hexIn = new EditText(this);
        Runnable show = () -> {
            GradientDrawable g = round(chosen[0], 12);
            g.setStroke(px(1), 0x40808080);
            preview.setBackground(g);
        };

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(preview, new LinearLayout.LayoutParams(px(120), px(48)));
        hexIn.setText(hex(chosen[0]));
        hexIn.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        hexIn.setSingleLine(true);
        hexIn.setTextSize(18);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(px(160), -2);
        hl.leftMargin = px(16);
        top.addView(hexIn, hl);
        box.addView(top);

        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(12);
        int cell = px(46);
        // Ряды: нейтральный серый, серо-синий, тёплый серый, синий, зелёный, фиолетовый; 12 ступеней светлоты.
        float[][] rows = { { 0, 0 }, { 220, 0.14f }, { 35, 0.12f }, { 214, 0.55f }, { 150, 0.35f }, { 268, 0.32f } };
        for (float[] r : rows) for (int k = 0; k < 12; k++) {
            float v = 0.04f + k * (0.93f / 11f);
            final int c = Color.HSVToColor(new float[]{ r[0], r[1] * (1f - Math.abs(v - 0.5f)), v });
            View s = new View(this);
            s.setBackground(round(c, 8));
            s.setOnClickListener(x -> { chosen[0] = c; hexIn.setText(hex(c)); show.run(); });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = cell; lp.height = cell;
            lp.setMargins(px(3), px(3), px(3), px(3));
            grid.addView(s, lp);
        }
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-2, -2);
        glp.topMargin = px(14);
        box.addView(grid, glp);

        hexIn.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable e) {
                Integer c = parseHex(e.toString());
                if (c != null && c != chosen[0]) { chosen[0] = c; show.run(); }
            }
        });
        show.run();

        new AlertDialog.Builder(this, Theme.dialog())
                .setTitle(Theme.ROLE_NAMES[role] + (d ? " — тёмная тема" : " — светлая тема"))
                .setView(box)
                .setPositiveButton("Готово", (dlg, w) -> { Theme.setColor(this, d, role, chosen[0]); rebuild(); })
                .setNeutralButton("По умолчанию", (dlg, w) -> { Theme.setColor(this, d, role, null); rebuild(); })
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ================================================================ Система

    private TextView stBoard, stBig, stLittle, stKernel, stResult, stGpu, stGpuLim;
    private TextView v0, v1;
    private Switch bootSw;
    private final int[] want = new int[2];

    private void buildPerf() {
        LinearLayout[] col = columns();
        page = col[0];
        header("Троттлинг", "Прошивка рассчитана на телефон в руке: при нагреве платы до 50 °C урезаются частоты больших ядер, с 53 °C — и малых. " +
                "В машине бокс никто не держит, поэтому пороги можно поднять: проверка 28.11 с 65/70 °C — частоты полные, плата ≤ 55,8 °C.\n\n" +
                "Защиты самого процессора (отключение ядер при 105 °C, видеоядро при 95 °C) остаются всегда. " +
                "«Применять после перезагрузки» работает при установке в расширенном режиме (Magisk).");
        LinearLayout st = card();
        st.setPadding(px(18), px(12), px(18), px(12));
        stBoard = text("", 17, Theme.FG, false);
        stBig = text("", 16, Theme.FG, false);
        stLittle = text("", 16, Theme.FG, false);
        stKernel = text("", 15, Theme.DIM, false);
        for (TextView t : new TextView[]{ stBoard, stBig, stLittle, stKernel }) {
            t.setPadding(0, px(3), 0, px(3));
            st.addView(t);
        }
        page.addView(st, cardLp());

        int[] sv = ThermalCtl.saved(this);
        want[0] = sv[0]; want[1] = sv[1];

        LinearLayout pr = new LinearLayout(this);
        pr.setOrientation(LinearLayout.HORIZONTAL);
        TextView def = chip("Заводские 50 / 53", false);
        def.setOnClickListener(x -> setWant(ThermalCtl.DEF0, ThermalCtl.DEF1));
        TextView rec = chip("Рекомендуемые 65 / 70", false);
        rec.setOnClickListener(x -> setWant(ThermalCtl.REC0, ThermalCtl.REC1));
        pr.addView(def, chipLp());
        pr.addView(rec, chipLp());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, -2);
        plp.topMargin = px(14);
        page.addView(pr, plp);

        LinearLayout c = card();
        v0 = stepper(c, "Порог 1 — большие ядра", 0);
        v1 = stepper(c, "Порог 2 — малые ядра", 1);
        LinearLayout.LayoutParams clp = cardLp();
        clp.topMargin = px(12);
        page.addView(c, clp);

        LinearLayout act = new LinearLayout(this);
        act.setOrientation(LinearLayout.HORIZONTAL);
        act.setGravity(Gravity.CENTER_VERTICAL);
        bootSw = newSwitch();
        bootSw.setText("Применять после перезагрузки");
        bootSw.setTextColor(Theme.FG);
        bootSw.setTextSize(17);
        bootSw.setChecked(ThermalCtl.onBoot(this));
        bootSw.setPadding(px(4), px(8), px(20), px(8));
        act.addView(bootSw, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView apply = chip("Применить", true);
        apply.setOnClickListener(x -> applyThermal());
        act.addView(apply);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, -2);
        alp.topMargin = px(10);
        page.addView(act, alp);

        stResult = text("", 15, Theme.DIM, false);
        stResult.setPadding(px(4), px(8), 0, 0);
        page.addView(stResult);

        syncWant();
        ui.post(statusTick);

        page = col[1];
        header("Ядра и журнал", "Прошивка держит активными только 2 больших ядра из 4 и включает остальные при загрузке выше 60 % — " +
                "короткие задачи после касания ждут очереди. Проверка 28.11: медленных кадров 20 % → 0 %, 90-й перцентиль 32 → 22 мс; " +
                "простаивающие ядра почти не греются.\n\nsavelog — служба производителя, постоянно пишущая системный журнал на флеш-память " +
                "(~20 МБ каждые полчаса, ~9 % процессора).\n\nПосле перезагрузки применяются при установке в расширенном режиме (Magisk).");
        LinearLayout perf = card();
        final TextView perfState = text("", 14, Theme.DIM, false);
        perfState.setPadding(px(18), px(4), px(18), px(10));
        perfState.setLineSpacing(0, 1.15f);
        Switch big = newSwitch();
        big.setText("Все 4 больших ядра активны");
        big.setTextColor(Theme.FG);
        big.setTextSize(17);
        big.setPadding(px(18), px(14), px(18), px(6));
        big.setChecked(PerfCtl.bigCores());
        big.setOnCheckedChangeListener((b, on) -> {
            String err = PerfCtl.setBigCores(on);
            if (err != null) android.widget.Toast.makeText(this, err, android.widget.Toast.LENGTH_LONG).show();
            ui.postDelayed(() -> syncPerf(perfState), 400);
        });
        perf.addView(big);
        Switch nolog = newSwitch();
        nolog.setText("Не писать журнал на флеш (savelog)");
        nolog.setTextColor(Theme.FG);
        nolog.setTextSize(17);
        nolog.setPadding(px(18), px(6), px(18), px(6));
        nolog.setChecked(PerfCtl.noSavelog());
        nolog.setOnCheckedChangeListener((b, on) -> { PerfCtl.setNoSavelog(on); ui.postDelayed(() -> syncPerf(perfState), 600); });
        perf.addView(nolog);
        perf.addView(perfState);
        page.addView(perf, cardLp());
        syncPerf(perfState);

        header("Частоты процессора", "В режиме «Машина» прошивка при загрузке закрепляет частоты: малые ядра 1,6 ГГц, большие 1,8 ГГц, " +
                "и ядра не сбрасывают частоту даже в простое — бокс постоянно греется.\n\nПереключатель возвращает пределы по железу: " +
                "в простое частота снижается (меньше нагрев), под нагрузкой большие ядра поднимаются до 2,2 ГГц (+22 %). " +
                "От перегрева защищают пороги троттлинга слева.\n\nВозможно, производитель закрепил частоты ради стабильности картинки " +
                "на магнитоле: если в машине изображение начнёт подтормаживать или пропадать — выключите. Применяется сразу и после каждой загрузки.");
        LinearLayout fc = card();
        final TextView fState = text("", 14, Theme.DIM, false);
        fState.setPadding(px(18), px(4), px(18), px(10));
        fState.setLineSpacing(0, 1.15f);
        fc.addView(sw("Полные частоты в режиме «Машина»", PerfCtl.fullFreq(this), (b, on) -> {
            AppRepo r = AppRepo.get(this);
            r.save(r.prefs.edit().putBoolean(PerfCtl.K_FULL_FREQ, on));
            r.bg.execute(() -> {
                String err = PerfCtl.applyCarFreq(this);
                ui.post(() -> {
                    if (err != null) android.widget.Toast.makeText(this, "Не удалось: " + err, android.widget.Toast.LENGTH_LONG).show();
                    syncFreq(fState);
                });
            });
        }, true));
        fc.addView(fState);
        page.addView(fc, cardLp());
        syncFreq(fState);

        if (ThermalCtl.gpuLevels().length > 0) {
            header("Видеоядро", "Видеоядро рисует интерфейс, карту Навигатора и собирает кадр для магнитолы. Частоту выбирает " +
                    "прошивка (msm-adreno-tz) по загрузке: в простое — минимум, под нагрузкой — до максимума.\n\n" +
                    "«Ограничение» — ступень, на которую частоту срезала защита от перегрева (0 — без ограничения). " +
                    "Видеоядро ограничивается своими порогами (около 95 °C), пороги троттлинга слева на него не влияют.\n\n" +
                    "Высокая загрузка (> 80 %) при поездке с картой — причина задержек отклика: интерфейс ждёт, пока видеоядро " +
                    "дорисует карту. Облегчить — в настройках Навигатора (3D-здания, наклон карты). Проверка 30.11: " +
                    "поднятый минимум частоты (370 МГц) отклик не улучшил, поэтому здесь только показания.");
            LinearLayout gc = card();
            gc.setPadding(px(18), px(12), px(18), px(12));
            stGpu = text("", 16, Theme.FG, false);
            stGpuLim = text("", 14, Theme.DIM, false);
            stGpu.setPadding(0, px(3), 0, px(3));
            stGpuLim.setPadding(0, px(3), 0, px(3));
            gc.addView(stGpu);
            gc.addView(stGpuLim);
            page.addView(gc, cardLp());
        }
    }

    private void syncGpu() {
        if (stGpu == null) return;
        long[] lv = ThermalCtl.gpuLevels();
        if (lv.length == 0) return;
        long cur = ThermalCtl.gpuLong("devfreq/cur_freq"), busy = ThermalCtl.gpuLong("gpu_busy_percentage");
        long th = ThermalCtl.gpuLong("thermal_pwrlevel"), mx = ThermalCtl.gpuLong("max_pwrlevel");
        int capLv = (int) Math.max(0, Math.min(lv.length - 1, Math.max(th, mx)));
        stGpu.setText("Сейчас " + gpuMhz(cur) + " МГц, загрузка " + (busy < 0 ? "—" : busy + " %") + ", " + deg(ThermalCtl.gpuTemp()));
        stGpuLim.setText("Предел " + gpuMhz(lv[capLv]) + " из " + gpuMhz(lv[0]) + " МГц, ограничение " + Math.max(0, th) + " из "
                + (lv.length - 1) + " · минимум " + gpuMhz(ThermalCtl.gpuLong("devfreq/min_freq")) + " МГц");
    }

    private static String gpuMhz(long hz) { return hz < 0 ? "—" : String.valueOf(hz / 1_000_000); }

    private void syncFreq(TextView t) {
        Boolean car = BoxMode.carRunning();
        t.setText("Сейчас: " + PerfCtl.freqSummary() + "\nРежим бокса — " + (car == null ? "неизвестно"
                : car ? "«Машина»" : "«Отладка»: прошивка частоты не ограничивает"));
    }

    private void buildSys() {
        LinearLayout[] col = columns();
        page = col[0];
        buildHome();
        buildBoxMode();

        page = col[1];
        header("Системная панель", "Свайп сверху вниз в полноэкранных приложениях выводит системную строку состояния и шторку Android. " +
                "Когда они скрыты, свайп сверху ничего не открывает: шторка — свайпом вниз по боковой панели, открытые приложения — свайпом вверх по ней. " +
                "Всплывающие уведомления показываются как обычно.\n\nСтарая панель — навигационная панель прошивки с недавними приложениями, " +
                "мелькавшая при переходах; полностью убирается после перезагрузки. Жест «Назад» от правого края работает и без неё.");
        LinearLayout barsCard = card();
        Switch bars = newSwitch();
        bars.setText("Скрыть строку состояния и шторку");
        bars.setTextColor(Theme.FG);
        bars.setTextSize(17);
        bars.setPadding(px(18), px(14), px(18), px(8));
        bars.setChecked(DockService.hideSystemBars(this));
        bars.setOnCheckedChangeListener((b, on) -> DockService.setHideSystemBars(this, on));
        barsCard.addView(bars);
        Switch nav = newSwitch();
        nav.setText("Убрать старую навигационную панель");
        nav.setTextColor(Theme.FG);
        nav.setTextSize(17);
        nav.setPadding(px(18), px(8), px(18), px(14));
        nav.setChecked(NavHide.wanted(this));
        nav.setOnCheckedChangeListener((b, on) -> {
            NavHide.apply(this, on);
            android.widget.Toast.makeText(this, "Полностью применится после перезагрузки", android.widget.Toast.LENGTH_LONG).show();
        });
        barsCard.addView(nav);
        page.addView(barsCard, cardLp());

        header("Журнал диагностики", "HSCar ведёт журнал в файле: события лаунчера, раз в минуту — температуры, частоты, нагрузка и тема, " +
                "плюс нужные строки системного журнала (сигналы ночного режима магнитолы, зависания и падения). Нужен для поездок " +
                "в режиме «Машина», где adb недоступен. Хранится до 2 МБ (текущий файл и предыдущий).\n\nЗабрать дома в режиме «Отладка»:\n" +
                "adb pull /sdcard/Android/data/ru.tbox.lite/files/");
        LinearLayout lc = card();
        java.io.File lf = DiagLog.file();
        TextView lt = text((lf != null ? lf.getPath() : "—") + "\n" + String.format(java.util.Locale.ROOT, "%.0f КБ", DiagLog.size() / 1024f),
                14, Theme.DIM, false);
        lt.setPadding(px(18), px(12), px(18), px(12));
        lt.setLineSpacing(0, 1.15f);
        lc.addView(lt);
        page.addView(lc, cardLp());
        TextView clr = chip("Очистить журнал", false);
        clr.setOnClickListener(v -> { DiagLog.clear(); ui.postDelayed(() -> showSection(S_SYSTEM), 400); });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
        clp.topMargin = px(10);
        page.addView(clr, clp);
    }

    // ---------------------------------------------------------------- режим бокса (машина / отладка)

    private void buildBoxMode() {
        header("Режим бокса", "«Машина» — бокс представляется магнитоле как iPhone, и его экран показывается через CarPlay. " +
                "adb по USB при этом не работает: установщик HSCar и управление с компьютера (scrcpy) недоступны.\n\n" +
                "«Отладка» — бокс подключается к компьютеру как обычное Android-устройство с adb. Магнитола его не видит.\n\n" +
                "Режим переключает штатный скрипт прошивки при загрузке, поэтому нужна перезагрузка. " +
                "В режиме «Машина» прошивка закрепляет частоты процессора (их можно вернуть в «Производительности»).\n\n" +
                "Безопасность: в режиме «Отладка» любой, кто подключит кабель, получает полный доступ (root) к боксу — на сервисе, " +
                "на мойке, после кражи. В режиме «Машина» adb по USB нет. Поэтому в машине держите «Машину», а «Отладку» включайте " +
                "только для установки и обновления HSCar.");
        final boolean car = BoxMode.carSelected();
        Boolean running = BoxMode.carRunning();
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        for (final boolean m : new boolean[]{ true, false }) {
            TextView b = chip(m ? "Машина" : "Отладка", m == car);
            b.setOnClickListener(v -> { if (m != BoxMode.carSelected()) confirmBoxMode(m); });
            seg.addView(b, chipLp());
        }
        page.addView(seg);
        String now = running == null ? "неизвестно" : running ? "машина (CarPlay)" : "отладка (adb по USB)";
        boolean pending = running != null && running != car;
        TextView st = text("Сейчас работает: " + now + (pending ? ". Новый режим — после перезагрузки" : ""), 14,
                pending ? 0xFFFF9F0A : Theme.DIM, false);
        st.setPadding(px(4), px(10), px(4), 0);
        page.addView(st);
        if (pending) {
            TextView rb = chip("Перезагрузить", true);
            rb.setOnClickListener(v -> BoxMode.reboot(this));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = px(10);
            page.addView(rb, lp);
        }
        buildProtocol();
    }

    private void buildProtocol() {
        header("Протокол в машине", "Как бокс подключается к магнитоле в режиме «Машина»: как iPhone (CarPlay) или как Android-телефон " +
                "(Android Auto). Картинка в обоих случаях — экран бокса. Переключает штатная служба проекции, бокс перезагружается.\n\n" +
                "Android Auto включается на пробу: после загрузки на экране появится «Оставить Android Auto?». Если подтверждения " +
                "не будет 3 минуты (например, магнитола ничего не показывает), бокс сам вернётся к CarPlay.\n\n" +
                "Переключать можно только в режиме «Машина» — в «Отладке» служба проекции не запущена.\n\n" +
                "Сертификат Android Auto. Бокс представляется магнитоле сертификатом с ограниченным сроком; его проверяет магнитола, " +
                "и после срока Android Auto может перестать подключаться (CarPlay это не касается). За " + BoxMode.CERT_WARN_DAYS +
                " дней до срока строка ниже станет оранжевой. Новый сертификат выпускает производитель бокса, ставится с флешки.");
        final Boolean aa = BoxMode.aaSelected();
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        for (final boolean m : new boolean[]{ false, true }) {
            TextView b = chip(m ? "Android Auto" : "CarPlay", aa != null && m == aa);
            b.setOnClickListener(v -> {
                if (aa != null && m == aa) return;
                if (!BoxMode.canSwitchProtocol()) {
                    android.widget.Toast.makeText(this, "Переключается только в режиме «Машина»", android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                new android.app.AlertDialog.Builder(this, Theme.dialog())
                        .setTitle(m ? "Включить Android Auto?" : "Вернуть CarPlay?")
                        .setMessage(m ? "Бокс перезагрузится и подключится к магнитоле по Android Auto. Подтвердите на экране " +
                                "после загрузки, иначе через 3 минуты вернётся CarPlay." : "Бокс перезагрузится и подключится по CarPlay.")
                        .setPositiveButton("Переключить", (d, w) -> {
                            String err = BoxMode.switchProtocol(this, m);
                            if (err != null) android.widget.Toast.makeText(this, "Не удалось: " + err, android.widget.Toast.LENGTH_LONG).show();
                        })
                        .setNegativeButton("Отмена", null)
                        .show();
            });
            seg.addView(b, chipLp());
        }
        page.addView(seg);
        TextView st = text(aa == null ? "Сейчас «Отладка»: протокол виден и переключается в режиме «Машина»"
                : "Сейчас: " + (aa ? "Android Auto" : "CarPlay"), 14, Theme.DIM, false);
        st.setPadding(px(4), px(10), px(4), 0);
        page.addView(st);
        boolean[] warn = new boolean[1];
        String cert = BoxMode.aaCertSummary(warn);
        TextView ct = text(Character.toUpperCase(cert.charAt(0)) + cert.substring(1), 14, warn[0] ? 0xFFFF9F0A : Theme.DIM, false);
        ct.setPadding(px(4), px(6), px(4), 0);
        page.addView(ct);
    }

    private void confirmBoxMode(final boolean car) {
        String msg = car
                ? "После перезагрузки бокс будет работать с магнитолой через CarPlay. adb по USB перестанет работать: " +
                  "установщик HSCar и scrcpy будут недоступны. Вернуть режим «Отладка» можно здесь же."
                : "После перезагрузки бокс будет подключаться к компьютеру с adb по USB. Магнитола перестанет его видеть, " +
                  "пока не вернёте режим «Машина».";
        new AlertDialog.Builder(this, Theme.dialog())
                .setTitle(car ? "Режим «Машина»" : "Режим «Отладка»")
                .setMessage(msg)
                .setPositiveButton("Перезагрузить сейчас", (d, w) -> { if (applyBoxMode(car)) BoxMode.reboot(this); })
                .setNeutralButton("Позже", (d, w) -> applyBoxMode(car))
                .setNegativeButton("Отмена", null)
                .show();
    }

    private boolean applyBoxMode(boolean car) {
        String err = BoxMode.select(car);
        if (err != null) android.widget.Toast.makeText(this, "Не удалось: " + err, android.widget.Toast.LENGTH_LONG).show();
        showSection(S_SYSTEM);
        return err == null;
    }

    // ---------------------------------------------------------------- лаунчер по умолчанию

    /** Вернуть HSCar единственным лаунчером: снять аварийный режим, отключить другие лаунчеры, роль HOME, панель. */
    static void restoreHscar(android.content.Context c, Runnable done) {
        CrashGuard.clear(c);
        for (HomeCtl.Entry e : HomeCtl.others(c)) if (e.enabled) HomeCtl.setEnabled(c, e.pkg, false);
        HomeCtl.makeDefault(c, ok -> { DockService.ensureRunning(c); if (done != null) done.run(); });
    }

    private void buildHome() {
        header("Лаунчер по умолчанию", "Launcher3 обрабатывает системный жест «свайп снизу» и мелькает своим экраном при загрузке и при этом жесте. " +
                "После отключения мелькания не будет, жест снизу работать перестанет: «Домой» — кнопка внизу панели, открытые приложения — " +
                "свайп вверх по панели, «Назад» — свайп от правого края. Включить обратно можно здесь же.\n\n" +
                "Аварийный режим: если HSCar " + CrashGuard.LIMIT + " раза за 2 минуты закроется с ошибкой, он сам включит штатный лаунчер; " +
                "вернуть — «Сделать HSCar единственным».");
        if (CrashGuard.isSafeMode(this)) {
            LinearLayout sc = card();
            TextView w = text("Аварийный режим: HSCar " + CrashGuard.LIMIT + " раза подряд закрылся с ошибкой, включён штатный лаунчер. " +
                    "Ошибка: " + CrashGuard.safeReason(this), 15, 0xFFFF9F0A, false);
            w.setPadding(px(18), px(12), px(18), px(12));
            sc.addView(w);
            page.addView(sc, cardLp());
        }
        LinearLayout c = card();
        boolean def = HomeCtl.isDefault(this);
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(px(18), px(10), px(12), px(10));
        TextView st = text(def ? "HSCar — основной лаунчер" : "HSCar сейчас не основной лаунчер", 17,
                def ? Theme.GREEN : 0xFFFF9F0A, false);
        top.addView(st, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!def) {
            TextView mk = chip("Сделать основным", true);
            mk.setOnClickListener(x -> HomeCtl.makeDefault(this, ok -> rebuild()));
            top.addView(mk);
        }
        c.addView(top);

        List<HomeCtl.Entry> others = HomeCtl.others(this);
        for (final HomeCtl.Entry e : others) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(18), px(8), px(12), px(8));
            LinearLayout names = new LinearLayout(this);
            names.setOrientation(LinearLayout.VERTICAL);
            names.addView(text(e.label, 17, Theme.FG, false));
            names.addView(text(e.pkg + (e.pkg.equals(HomeCtl.QUICKSTEP) ? " · жест «свайп снизу»" : ""), 13, Theme.DIM, false));
            row.addView(names, new LinearLayout.LayoutParams(0, -2, 1f));
            Switch sw = newSwitch();
            sw.setChecked(e.enabled);
            sw.setOnCheckedChangeListener((b, on) -> {
                String err = HomeCtl.setEnabled(this, e.pkg, on);
                if (err != null) { b.setChecked(!on); android.widget.Toast.makeText(this, "Не удалось: " + err, android.widget.Toast.LENGTH_LONG).show(); }
                else ui.postDelayed(this::rebuild, 300);
            });
            row.addView(sw);
            c.addView(row);
        }
        page.addView(c, cardLp());

        boolean anyOn = false;
        for (HomeCtl.Entry e : others) anyOn |= e.enabled;
        if (anyOn || !def || CrashGuard.isSafeMode(this)) {
            TextView only = chip("Сделать HSCar единственным", true);
            only.setOnClickListener(x -> restoreHscar(this, this::rebuild));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = px(12);
            page.addView(only, lp);
        }
    }

    private void syncPerf(TextView t) {
        t.setText("Сейчас: большие ядра активны " + PerfCtl.bigActive() + " из 4 (минимум " + PerfCtl.bigMinCpus() + "), savelog "
                + (PerfCtl.savelogRunning() ? "работает" : "остановлен"));
    }

    private TextView stepper(LinearLayout parent, String label, final int i) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(18), px(8), px(12), px(8));
        row.addView(text(label, 17, Theme.FG, false), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView minus = inChip("−"), plus = inChip("+");
        TextView val = text("", 20, Theme.FG, true);
        val.setGravity(Gravity.CENTER);
        minus.setOnClickListener(x -> step(i, -1000));
        plus.setOnClickListener(x -> step(i, 1000));
        row.addView(minus, new LinearLayout.LayoutParams(px(56), px(48)));
        row.addView(val, new LinearLayout.LayoutParams(px(96), -2));
        row.addView(plus, new LinearLayout.LayoutParams(px(56), px(48)));
        parent.addView(row);
        return val;
    }

    private void step(int i, int d) {
        want[i] = Math.max(ThermalCtl.MIN, Math.min(ThermalCtl.MAX, want[i] + d));
        if (want[1] < want[0] + ThermalCtl.GAP) {
            if (i == 0) want[1] = Math.min(ThermalCtl.MAX, want[0] + ThermalCtl.GAP);
            else want[0] = Math.max(ThermalCtl.MIN, want[1] - ThermalCtl.GAP);
        }
        syncWant();
    }

    private void setWant(int a, int b) { want[0] = a; want[1] = b; syncWant(); }

    private void syncWant() {
        v0.setText(want[0] / 1000 + " °C");
        v1.setText(want[1] / 1000 + " °C");
    }

    private void applyThermal() {
        boolean boot = bootSw.isChecked();
        ThermalCtl.save(this, want[0], want[1], boot);
        String err = ThermalCtl.apply(want[0], want[1]);
        if (err == null) {
            stResult.setTextColor(Theme.GREEN);
            stResult.setText("Применено: " + want[0] / 1000 + " / " + want[1] / 1000 + " °C" +
                    (boot ? ". Сохранено для следующих загрузок." : ". До перезагрузки."));
        } else {
            stResult.setTextColor(0xFFFF9F0A);
            stResult.setText(err + ". Значения сохранены" + (boot ? " (persist.tbox.thermal.*)" : "") +
                    "; применить их может только обработчик с правами root.");
        }
        statusTick.run();
    }

    private final Runnable statusTick = new Runnable() {
        @Override public void run() {
            if (stBoard == null || sSection != S_PERF) return;
            int board = ThermalCtl.boardTemp(), cpu = ThermalCtl.cpuTemp();
            stBoard.setText(String.format(Locale.ROOT, "Плата: %s   ·   Процессор: %s", deg(board), deg(cpu)));
            int[] b = ThermalCtl.coolingState("thermal-cpufreq-4"), l = ThermalCtl.coolingState("thermal-cpufreq-0");
            stBig.setText("Большие ядра: " + mhz(ThermalCtl.freq(4, "scaling_max_freq")) + " из "
                    + mhz(ThermalCtl.freq(4, "cpuinfo_max_freq")) + " МГц, ограничение " + b[0] + " из " + b[1]);
            stLittle.setText("Малые ядра: " + mhz(ThermalCtl.freq(0, "scaling_max_freq")) + " из "
                    + mhz(ThermalCtl.freq(0, "cpuinfo_max_freq")) + " МГц, ограничение " + l[0] + " из " + l[1]);
            int[] k = ThermalCtl.current();
            stKernel.setText("Сейчас в ядре: " + k[0] / 1000 + " / " + k[1] / 1000 + " °C");
            syncGpu();
            ui.postDelayed(this, 2000);
        }
    };

    private static String deg(int milli) { return milli < 0 ? "—" : String.format(Locale.ROOT, "%.1f °C", milli / 1000f).replace('.', ','); }
    private static String mhz(int khz) { return khz < 0 ? "—" : String.valueOf(khz / 1000); }

    // ================================================================ элементы

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        // Целое число пикселей: на низкой плотности (магнитола 800×480, 120 dpi) дробный размер шрифта
        // меряется уже, чем рисуется, и TextView обрезал последнюю букву («Магнитола», «По расписанию»).
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.round(sp * getResources().getDisplayMetrics().scaledDensity));
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private void header(String s) { header(s, null); }

    /** Заголовок блока; info — пояснение по кнопке «?» (вместо длинного текста на экране). */
    private void header(final String s, final String info) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(4), page.getChildCount() == 0 ? 0 : px(22), 0, px(8));
        TextView t = text(s, 15, Theme.DIM, true);
        t.setAllCaps(true);
        t.setLetterSpacing(0.04f);
        row.addView(t);
        if (info != null) {
            TextView q = text("?", 15, Theme.FG, true);
            q.setGravity(Gravity.CENTER);
            q.setIncludeFontPadding(false);
            // Круглая кнопка с обводкой — чтобы «?» читался как кнопка, а не как сбой кодировки.
            GradientDrawable qb = new GradientDrawable();
            qb.setShape(GradientDrawable.OVAL);
            qb.setColor(Theme.CARD);
            qb.setStroke(Math.max(2, px(1.5f)), Theme.DIM);
            q.setBackground(qb);
            q.setContentDescription("Пояснение");
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(px(32), px(32));
            lp.leftMargin = px(12);
            row.addView(q, lp);
            // Касание — по всей строке заголовка (крупная цель).
            row.setOnClickListener(v -> new AlertDialog.Builder(this, Theme.dialog())
                    .setTitle(s).setMessage(info).setPositiveButton("Понятно", null).show());
        }
        row.setTag(HEADER);
        page.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private static final Object HEADER = new Object();

    /**
     * Блоки страницы с индекса from и дальше — неактивны (настройка сейчас не действует): приглушены и не нажимаются.
     * Заголовки остаются нажимаемыми — «?» объясняет, когда настройка заработает.
     */
    private void inactive(int from) {
        for (int i = from; i < page.getChildCount(); i++) {
            View v = page.getChildAt(i);
            if (v.getTag() == HEADER) { v.setAlpha(0.6f); continue; }
            v.setAlpha(0.35f);
            disableDeep(v);
        }
    }

    private static void disableDeep(View v) {
        v.setEnabled(false);
        v.setClickable(false);
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) disableDeep(g.getChildAt(i));
        }
    }

    /** Две колонки на странице раздела. */
    private LinearLayout[] columns() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout a = new LinearLayout(this), b = new LinearLayout(this);
        a.setOrientation(LinearLayout.VERTICAL);
        b.setOrientation(LinearLayout.VERTICAL);
        row.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, -2, 1f);
        blp.leftMargin = px(28);
        row.addView(b, blp);
        pageRoot.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return new LinearLayout[]{ a, b };
    }

    private void note(String s) {
        TextView t = text(s, 14, Theme.DIM, false);
        t.setPadding(px(4), px(8), px(4), 0);
        t.setLineSpacing(0, 1.15f);
        page.addView(t);
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(Theme.CARD, 18));
        c.setPadding(0, px(6), 0, px(6));
        return c;
    }

    private LinearLayout.LayoutParams cardLp() { return new LinearLayout.LayoutParams(-1, -2); }

    private TextView chip(String s, boolean on) {
        TextView t = text(s, 17, on ? 0xFFFFFFFF : Theme.FG, on);
        t.setGravity(Gravity.CENTER);
        t.setPadding(px(22), px(12), px(22), px(12));
        t.setBackground(round(on ? Theme.ACCENT : Theme.CARD, 24));
        Motion.press(t, 0.95f);
        return t;
    }

    /** Кнопка внутри карточки: фон темнее/светлее карточки, иначе она сливается с ней. */
    private TextView inChip(String s) {
        TextView t = chip(s, false);
        t.setBackground(round(Theme.BG, 24));
        return t;
    }

        private LinearLayout.LayoutParams chipLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = px(10);
        return lp;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(px(radiusDp));
        return g;
    }

    private static String hex(int c) { return String.format("#%06X", c & 0xFFFFFF); }

    private static Integer parseHex(String s) {
        s = s.trim();
        if (s.startsWith("#")) s = s.substring(1);
        if (s.length() != 6) return null;
        try { return 0xFF000000 | Integer.parseInt(s, 16); } catch (NumberFormatException e) { return null; }
    }
}
