package ru.tbox.lite;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Значки дока, нарисованные кодом. */
final class Glyphs {
    static final float PHI = 0.618f;

    private Glyphs() { }

    /** «Домой»: сетка 3×3 (откроет список приложений) или схема трёх зон (вернёт на главную). */
    static final class Home extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private boolean grid = true;

        Home(Context c) {
            super(c);
            setClickable(true);
            setContentDescription("Домой");
        }

        private boolean editing;

        void showGrid(boolean g) {
            if (grid == g) return;
            grid = g;
            // Короткое «моргание» вместо резкой смены значка.
            animate().cancel();
            setAlpha(0.3f);
            animate().alpha(1f).setDuration(180).start();
            invalidate();
        }

        /** В режиме настройки значок синий: нажатие завершит настройку. */
        void setEditing(boolean e) { if (editing != e) { editing = e; invalidate(); } }

        @Override
        protected void onDraw(Canvas c) {
            p.setColor(editing ? Theme.ACCENT : Theme.ICON);
            float s = Math.min(getWidth(), getHeight()) * 0.72f;
            float ox = (getWidth() - s) / 2f, oy = (getHeight() - s) / 2f;
            if (grid) {
                float cell = s / 3.6f, gap = (s - cell * 3) / 2f;
                for (int r = 0; r < 3; r++)
                    for (int col = 0; col < 3; col++) {
                        float x = ox + col * (cell + gap), y = oy + r * (cell + gap);
                        rf.set(x, y, x + cell, y + cell);
                        c.drawRoundRect(rf, cell * 0.28f, cell * 0.28f, p);
                    }
            } else {
                float gap = s * 0.08f, rad = s * 0.08f;
                float wA = (s - gap) * PHI, hB = (s - gap) * PHI;
                rf.set(ox, oy, ox + wA, oy + s);                       c.drawRoundRect(rf, rad, rad, p);
                rf.set(ox + wA + gap, oy, ox + s, oy + hB);           c.drawRoundRect(rf, rad, rad, p);
                rf.set(ox + wA + gap, oy + hB + gap, ox + s, oy + s); c.drawRoundRect(rf, rad, rad, p);
            }
        }
    }

    static final int BLUE = 0xFF0A84FF;

    /** Значок сети: столбики (мобильная) или дуги (Wi-Fi). Цвет — по состоянию NetStatus. */
    static final class Net extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();
        private final boolean wifi;
        private int state = NetStatus.OFF, level = 0;
        private boolean blinkOn = true;

        Net(Context c, boolean wifi) {
            super(c);
            this.wifi = wifi;
            setContentDescription(wifi ? "Wi-Fi" : "Мобильная сеть");
        }

        void set(int state, int level) {
            if (this.state != state || this.level != level) { this.state = state; this.level = level; invalidate(); }
        }

        /** Мигание при поиске. */
        void blink(boolean on) { if (state == NetStatus.SEARCH && blinkOn != on) { blinkOn = on; invalidate(); } }

        private int colorFor(int i) {
            switch (state) {
                case NetStatus.ON:     return i < Math.max(level, 1) ? Theme.GREEN : Theme.EMPTY;
                case NetStatus.SEARCH: return blinkOn ? BLUE : Theme.EMPTY;
                default:               return Theme.GRAY;
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()) * 0.8f;
            float ox = (getWidth() - s) / 2f, oy = (getHeight() - s) / 2f;
            if (wifi) {
                // Точка + 3 дуги снизу вверх; уровень 0..4 → 1..4 элемента.
                float cx = ox + s / 2f, cy = oy + s * 0.92f;
                p.setStyle(Paint.Style.FILL);
                p.setColor(colorFor(0));
                c.drawCircle(cx, cy - s * 0.04f, s * 0.08f, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(s * 0.1f);
                for (int i = 1; i <= 3; i++) {
                    float r = s * (0.08f + 0.26f * i);
                    rf.set(cx - r, cy - r, cx + r, cy + r);
                    p.setColor(colorFor(i));
                    c.drawArc(rf, 225, 90, false, p);
                }
            } else {
                // 4 столбика растущей высоты.
                p.setStyle(Paint.Style.FILL);
                float gap = s * 0.08f, w = (s - gap * 3) / 4f, rad = w * 0.3f;
                for (int i = 0; i < 4; i++) {
                    float h = s * (0.3f + 0.7f * i / 3f);
                    float x = ox + i * (w + gap);
                    rf.set(x, oy + s - h, x + w, oy + s);
                    p.setColor(colorFor(i));
                    c.drawRoundRect(rf, rad, rad, p);
                }
            }
        }
    }

    /** Переключатель темы: солнце (светлая) или луна (тёмная); в режиме «авто» — с буквой A. */
    /** Кнопки мини-плеера: воспроизведение/пауза и «следующий трек». */
    static final class Media extends View {
        static final int PLAY = 0, PAUSE = 1, NEXT = 2;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private int kind;

        Media(Context c, int kind) {
            super(c);
            this.kind = kind;
            setClickable(true);
            setContentDescription(kind == NEXT ? "Следующий трек" : "Воспроизведение");
        }

        void set(int k) { if (kind != k) { kind = k; setContentDescription(k == PAUSE ? "Пауза" : k == PLAY ? "Воспроизведение" : "Следующий трек"); invalidate(); } }

        @Override
        protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()) * 0.46f;
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            p.setColor(Theme.ICON);
            p.setStyle(Paint.Style.FILL);
            path.reset();
            if (kind == PAUSE) {
                float w = s * 0.3f, h = s * 0.9f, g = s * 0.16f;
                c.drawRoundRect(cx - g - w, cy - h / 2, cx - g, cy + h / 2, w * 0.25f, w * 0.25f, p);
                c.drawRoundRect(cx + g, cy - h / 2, cx + g + w, cy + h / 2, w * 0.25f, w * 0.25f, p);
            } else if (kind == PLAY) {
                float h = s * 0.95f, w = h * 0.86f, x0 = cx - w * 0.4f;
                path.moveTo(x0, cy - h / 2); path.lineTo(x0 + w, cy); path.lineTo(x0, cy + h / 2); path.close();
                c.drawPath(path, p);
            } else {
                float h = s * 0.8f, w = h * 0.62f, x0 = cx - w;
                path.moveTo(x0, cy - h / 2); path.lineTo(x0 + w, cy); path.lineTo(x0, cy + h / 2); path.close();
                path.moveTo(x0 + w, cy - h / 2); path.lineTo(x0 + 2 * w, cy); path.lineTo(x0 + w, cy + h / 2); path.close();
                c.drawPath(path, p);
                c.drawRect(x0 + 2 * w, cy - h / 2, x0 + 2 * w + s * 0.13f, cy + h / 2, p);
            }
        }
    }

    static final class ThemeBtn extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path moon = new Path(), cut = new Path();

        ThemeBtn(Context c) {
            super(c);
            setClickable(true);
            setContentDescription("Тема");
        }

        @Override
        protected void onDraw(Canvas c) {
            float s = Math.min(getWidth(), getHeight()) * 0.62f;
            float cx = getWidth() / 2f, cy = getHeight() / 2f;
            p.setColor(Theme.ICON);
            p.setStyle(Paint.Style.FILL);
            if (Theme.dark) {
                // Луна: круг минус смещённый круг.
                moon.reset(); cut.reset();
                moon.addCircle(cx, cy, s * 0.45f, Path.Direction.CW);
                cut.addCircle(cx + s * 0.28f, cy - s * 0.2f, s * 0.38f, Path.Direction.CW);
                moon.op(cut, Path.Op.DIFFERENCE);
                c.drawPath(moon, p);
            } else {
                // Солнце: круг и 8 лучей.
                c.drawCircle(cx, cy, s * 0.24f, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(s * 0.09f);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI / 4 * i;
                    float r1 = s * 0.36f, r2 = s * 0.5f;
                    c.drawLine(cx + (float) Math.cos(a) * r1, cy + (float) Math.sin(a) * r1,
                            cx + (float) Math.cos(a) * r2, cy + (float) Math.sin(a) * r2, p);
                }
            }
            if (Theme.mode(getContext()) == Theme.AUTO) {
                p.setStyle(Paint.Style.FILL);
                p.setColor(Theme.ACCENT);
                float br = s * 0.24f, bx = cx + s * 0.42f, by = cy + s * 0.38f;
                c.drawCircle(bx, by, br, p);
                p.setColor(0xFFFFFFFF);
                p.setTextSize(br * 1.4f);
                p.setTextAlign(Paint.Align.CENTER);
                p.setFakeBoldText(true);
                c.drawText("A", bx, by + br * 0.5f, p);
            }
        }
    }
}
