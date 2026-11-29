package ru.tbox.lite;

import android.animation.TimeInterpolator;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;

/**
 * Плавность интерфейса HSCar.
 *
 * На боксе в системных настройках выключены все анимации (animator_duration_scale = 0), поэтому любые переходы
 * в лаунчере срабатывали мгновенно — интерфейс выглядел дёрганым. Масштаб длительности включается только в процессе
 * лаунчера (скрытый ValueAnimator.setDurationScale, доступен приложению с подписью платформы); остальные приложения
 * и системные окна живут по системной настройке.
 *
 * Экран бокса обновляется 30 раз в секунду (картинка кодируется в видео для магнитолы), поэтому переходы короткие
 * (≈6–7 кадров) и с плавным замедлением — так их глаз воспринимает как плавные.
 */
final class Motion {
    /** Длительности для 30 Гц: смена экранов, нажатие, листание. */
    static final int SCREEN_MS = 220, PRESS_MS = 90, PAGE_MS = 240;
    /** «Стандартная» кривая Material: быстрый старт, долгое замедление. */
    static final TimeInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
    static final TimeInterpolator DECEL = new DecelerateInterpolator(1.6f);

    private Motion() { }

    /** Включить анимации в процессе лаунчера (системная настройка не меняется). */
    static void enable() {
        try {
            android.animation.ValueAnimator.class.getMethod("setDurationScale", float.class).invoke(null, 1f);
            Log.i(Hidden.TAG, "анимации в лаунчере включены (системный масштаб не меняется)");
        } catch (Throwable t) {
            Log.w(Hidden.TAG, "setDurationScale недоступен", t);
        }
    }

    /**
     * Отклик на касание: элемент чуть «проседает» и возвращается. Не мешает нажатию и удержанию —
     * слушатель возвращает false. Анимируются только scale (свойство RenderNode, без перерисовки).
     */
    static void press(View v) { press(v, 0.92f); }

    static void press(final View v, final float scale) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(scale).scaleY(scale).setDuration(PRESS_MS).setInterpolator(DECEL).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).setDuration(PRESS_MS * 2).setInterpolator(EASE).start();
                    break;
                default:
            }
            return false;
        });
    }
}
