package ru.tbox.lite;

import android.animation.LayoutTransition;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Открытые приложения: карточки со снимками окон. Смахнуть карточку вверх — закрыть приложение,
 * нажать — вернуться в него. Открывается свайпом вверх по доку.
 */
public class RecentsActivity extends Activity {

    static void open(Context c) {
        Intent i = new Intent(c, RecentsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        ActivityOptions o = ActivityOptions.makeCustomAnimation(c, android.R.anim.fade_in, android.R.anim.fade_out);
        o.setLaunchDisplayId(Display.DEFAULT_DISPLAY);
        try { c.startActivity(i, o.toBundle()); }
        catch (RuntimeException e) { Log.w(Hidden.TAG, "Не удалось открыть список приложений", e); }
    }

    private static final class Item {
        int taskId;
        String label;
        Bitmap icon, shot;
    }

    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private float dp;
    private LinearLayout row;
    private TextView empty, closeAll, hint;
    private int thumbW, thumbH;
    private int generation;

    private int px(float v) { return Math.round(v * dp); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        geometry = DockService.geometry(this);
        Hidden.edgeToEdge(this);
        Theme.update(this);
        dp = getResources().getDisplayMetrics().density;

        // Карточка повторяет пропорции области приложений.
        android.graphics.Rect area = getWindowManager().getCurrentWindowMetrics().getBounds();
        thumbH = Math.round(area.height() * 0.46f);
        thumbW = Math.round(thumbH * (float) area.width() / Math.max(1, area.height()));

        FrameLayout root = new FrameLayout(this);
        root.setBackground(Theme.listBackground());
        root.setOnClickListener(v -> finishFade());

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        root.addView(col, new FrameLayout.LayoutParams(-1, -1));

        TextView title = new TextView(this);
        title.setText("Открытые приложения");
        title.setTextColor(Theme.FG);
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(px(32), px(24), px(32), 0);
        col.addView(title, new LinearLayout.LayoutParams(-2, -2));

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        hsv.setFillViewport(true);
        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(20), 0, px(20), 0);
        LayoutTransition lt = new LayoutTransition();
        lt.disableTransitionType(LayoutTransition.APPEARING);
        lt.setDuration(220);
        row.setLayoutTransition(lt);
        row.setOnClickListener(v -> finishFade());
        hsv.addView(row, new FrameLayout.LayoutParams(-2, -1));
        col.addView(hsv, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(0, 0, 0, px(28));
        closeAll = new TextView(this);
        closeAll.setText("Закрыть все");
        closeAll.setTextColor(Theme.FG);
        closeAll.setTextSize(18);
        closeAll.setGravity(Gravity.CENTER);
        closeAll.setPadding(px(36), px(12), px(36), px(12));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(Theme.CARD);
        pill.setCornerRadius(px(28));
        closeAll.setBackground(pill);
        closeAll.setOnClickListener(v -> closeAll());
        bottom.addView(closeAll, new LinearLayout.LayoutParams(-2, -2));
        hint = new TextView(this);
        hint.setText("Смахните карточку вверх, чтобы закрыть приложение");
        hint.setTextColor(Theme.DIM);
        hint.setTextSize(14);
        hint.setPadding(0, px(10), 0, 0);
        bottom.addView(hint, new LinearLayout.LayoutParams(-2, -2));
        col.addView(bottom, new LinearLayout.LayoutParams(-1, -2));

        empty = new TextView(this);
        empty.setText("Нет открытых приложений");
        empty.setTextColor(Theme.DIM);
        empty.setTextSize(20);
        empty.setGravity(Gravity.CENTER);
        empty.setVisibility(View.GONE);
        root.addView(empty, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Motion.enable();
        load();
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

    /** Смена темы или размера экрана, пока экран открыт: перестроить (живых окон здесь нет). */
    @Override
    public void onConfigurationChanged(android.content.res.Configuration nc) {
        super.onConfigurationChanged(nc);
        boolean resized = !DockService.geometry(this).equals(geometry);
        if (resized || Theme.isNight(nc) != Theme.dark) { Theme.update(this); recreate(); }
    }

    /** Размер экрана и плотность при создании: прошивка меняет их на ходу под экран магнитолы. */
    private String geometry;

    @Override
    protected void onDestroy() {
        bg.shutdown();   // дождаться закрытия задач, уже поставленных в очередь
        super.onDestroy();
    }

    @Override
    public void onBackPressed() { finishFade(); }

    private void finishFade() {
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    // ---------------------------------------------------------------- данные

    private void load() {
        final int gen = ++generation;
        final PackageManager pm = getPackageManager();
        final int iconPx = px(36);
        final int shotW = thumbW;
        bg.execute(() -> {
            List<Item> items = new ArrayList<>();
            for (ActivityManager.RecentTaskInfo t : Hidden.runningTasks(this)) {
                Item it = new Item();
                it.taskId = t.taskId;
                String pkg = Hidden.taskPackage(t);
                try {
                    it.label = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
                    it.icon = AppRepo.renderIcon(pm.getApplicationIcon(pkg), iconPx);
                } catch (PackageManager.NameNotFoundException | RuntimeException e) {
                    it.label = pkg;
                }
                it.shot = Hidden.taskSnapshot(t.taskId);
                items.add(it);
            }
            if (shotW > 0) runOnUiThread(() -> { if (gen == generation && !isFinishing()) show(items); });
        });
    }

    private void show(List<Item> items) {
        row.removeAllViews();
        for (Item it : items) row.addView(makeCard(it));
        syncEmpty();
    }

    private void syncEmpty() {
        boolean none = row.getChildCount() == 0;
        empty.setVisibility(none ? View.VISIBLE : View.GONE);
        closeAll.setVisibility(none ? View.GONE : View.VISIBLE);
        hint.setVisibility(none ? View.GONE : View.VISIBLE);
    }

    // ---------------------------------------------------------------- карточки

    private View makeCard(final Item it) {
        final Card card = new Card(this, it);
        card.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(px(4), 0, px(4), px(10));
        ImageView ic = new ImageView(this);
        if (it.icon != null) ic.setImageBitmap(it.icon);
        head.addView(ic, new LinearLayout.LayoutParams(px(36), px(36)));
        TextView name = new TextView(this);
        name.setText(it.label);
        name.setTextColor(Theme.FG);
        name.setTextSize(17);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(px(10), 0, 0, 0);
        head.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(head, new LinearLayout.LayoutParams(thumbW, -2));

        FrameLayout frame = new FrameLayout(this);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Theme.CARD);
        g.setCornerRadius(px(20));
        frame.setBackground(g);
        frame.setClipToOutline(true);
        frame.setElevation(px(6));
        if (it.shot != null) {
            ImageView shot = new ImageView(this);
            shot.setScaleType(ImageView.ScaleType.CENTER_CROP);
            shot.setImageBitmap(it.shot);
            frame.addView(shot, new FrameLayout.LayoutParams(-1, -1));
        } else if (it.icon != null) {
            ImageView big = new ImageView(this);
            big.setImageBitmap(it.icon);
            frame.addView(big, new FrameLayout.LayoutParams(px(96), px(96), Gravity.CENTER));
        }
        card.addView(frame, new LinearLayout.LayoutParams(thumbW, thumbH));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = lp.rightMargin = px(14);
        card.setLayoutParams(lp);
        return card;
    }

    /** Карточка: вертикальный жест — закрыть, нажатие — открыть, горизонтальный — листать список. */
    private final class Card extends LinearLayout {
        private final Item it;
        private final int slop;
        private float x0, y0;
        private boolean vertical, moved, gone;
        private VelocityTracker vt;

        Card(Context c, Item it) {
            super(c);
            this.it = it;
            slop = ViewConfiguration.get(c).getScaledTouchSlop();
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (gone) return true;
            if (vt == null) vt = VelocityTracker.obtain();
            vt.addMovement(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    x0 = e.getRawX(); y0 = e.getRawY(); vertical = false; moved = false;
                    animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - x0, dy = e.getRawY() - y0;
                    if (!moved && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                        moved = true;
                        vertical = Math.abs(dy) > Math.abs(dx);
                        if (vertical) getParent().requestDisallowInterceptTouchEvent(true);
                        animate().scaleX(1f).scaleY(1f).setDuration(90).start();
                    }
                    if (vertical) {
                        float ty = Math.min(dy, dy * 0.25f);        // вниз — с сопротивлением
                        setTranslationY(ty);
                        setAlpha(1f - Math.min(0.6f, Math.max(0f, -ty) / getHeight()));
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    vt.computeCurrentVelocity(1000);
                    float vy = vt.getYVelocity();
                    release();
                    animate().scaleX(1f).scaleY(1f).setDuration(90).start();
                    if (!moved) { open(it); return true; }
                    if (vertical && (getTranslationY() < -getHeight() / 3f || vy < -px(900))) dismiss(this, it);
                    else animate().translationY(0).alpha(1f).setDuration(180).start();
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    release();
                    animate().translationY(0).alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start();
                    return true;
                default:
                    return true;
            }
        }

        private void release() { if (vt != null) { vt.recycle(); vt = null; } }
    }

    private void open(Item it) {
        if (Hidden.openTask(this, it.taskId)) finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void dismiss(final Card card, final Item it) {
        card.gone = true;
        card.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        bg.execute(() -> Hidden.removeTask(it.taskId));
        card.animate().translationY(-card.getHeight() * 1.3f).alpha(0f).setDuration(200).withEndAction(() -> {
            row.removeView(card);
            syncEmpty();
            if (row.getChildCount() == 0) row.postDelayed(this::finishFade, 450);
        }).start();
    }

    private void closeAll() {
        closeAll.setEnabled(false);
        int n = row.getChildCount();
        for (int i = 0; i < n; i++) {
            final View v = row.getChildAt(i);
            if (!(v instanceof Card)) continue;
            final Card c = (Card) v;
            c.gone = true;
            bg.execute(() -> Hidden.removeTask(c.it.taskId));
            v.animate().translationY(-v.getHeight() * 1.3f).alpha(0f).setStartDelay(i * 50L).setDuration(220).start();
        }
        row.postDelayed(this::finishFade, 300 + n * 50L);
    }
}
