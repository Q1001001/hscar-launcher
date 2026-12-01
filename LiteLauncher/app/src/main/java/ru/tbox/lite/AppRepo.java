package ru.tbox.lite;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Общий для лаунчера и дока список приложений, значки и настройки (один процесс). */
final class AppRepo {

    static final String PREFS = "lite";
    static final String K_FAVS = "favs";
    static final String K_ZONE = "zone";
    static final String K_ZONES_V3 = "zones_v3";
    /** Сколько избранных помещается в док — настраивается (разные экраны в разных машинах). */
    static final int FAV_MIN = 3, FAV_LIMIT = 9, FAV_DEFAULT = 7;
    static final String K_FAV_MAX = "fav_max";
    static final String[] DEFAULT_FAVS = {
            "ru.yandex.yandexnavi", "ru.yandex.music", "com.vk.vkvideo",
            "com.google.android.youtube", "com.microsoft.teams", "ru.more.play"
    };
    static final String[] DEFAULT_ZONES = { "ru.yandex.yandexnavi", "ru.yandex.music", "com.vk.vkvideo" };

    static final class App {
        final String key, label, pkg;
        final ComponentName cn;
        Bitmap icon, iconBig;
        App(String label, ComponentName cn) {
            this.label = label; this.cn = cn; this.pkg = cn.getPackageName();
            this.key = cn.flattenToShortString();
        }
    }

    private static AppRepo sInstance;

    static synchronized AppRepo get(Context c) {
        if (sInstance == null) sInstance = new AppRepo(c.getApplicationContext());
        return sInstance;
    }

    final Context ctx;
    final SharedPreferences prefs;
    final ExecutorService bg = Executors.newSingleThreadExecutor();
    final Handler ui = new Handler(Looper.getMainLooper());
    final List<App> sorted = new ArrayList<>();
    final Map<String, App> byKey = new HashMap<>();
    private final List<Runnable> listeners = new ArrayList<>();
    private final int iconPx;
    private boolean loaded, loading;

    boolean isLoaded() { return loaded; }

    private AppRepo(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        iconPx = Math.round(76 * c.getResources().getDisplayMetrics().density);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        c.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) { reload(); }
        }, f);
    }

    void addListener(Runnable r) { listeners.add(r); }
    void removeListener(Runnable r) { listeners.remove(r); }
    void notifyChanged() { for (Runnable r : new ArrayList<>(listeners)) r.run(); }

    void ensureLoaded() { if (loaded) notifyChanged(); else if (!loading) reload(); }

    void reload() {
        loading = true;
        final PackageManager pm = ctx.getPackageManager();
        final String self = ctx.getPackageName();
        bg.execute(() -> {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(i, 0);
            final List<App> list = new ArrayList<>(ris.size());
            for (ResolveInfo ri : ris) {
                if (ri.activityInfo.packageName.equals(self)) continue;
                App a = new App(String.valueOf(ri.loadLabel(pm)),
                        new ComponentName(ri.activityInfo.packageName, ri.activityInfo.name));
                try { a.icon = renderIcon(ri.loadIcon(pm), iconPx); } catch (RuntimeException e) { a.icon = null; }
                list.add(a);
            }
            final Collator col = Collator.getInstance(Locale.getDefault());
            Collections.sort(list, (x, y) -> col.compare(x.label, y.label));
            ui.post(() -> {
                sorted.clear();
                sorted.addAll(list);
                byKey.clear();
                for (App a : list) byKey.put(a.key, a);
                applyDefaultsOnce();
                loaded = true;
                loading = false;
                notifyChanged();
            });
        });
    }

    App firstByPkg(String pkg) {
        for (App a : sorted) if (a.pkg.equals(pkg)) return a;
        return null;
    }

    private void applyDefaultsOnce() {
        SharedPreferences.Editor e = prefs.edit();
        if (!prefs.contains(K_FAVS)) {
            List<String> f = new ArrayList<>();
            for (String pkg : DEFAULT_FAVS) { App a = firstByPkg(pkg); if (a != null && f.size() < favMax()) f.add(a.key); }
            e.putString(K_FAVS, TextUtils.join("|", f));
        }
        // auto: — главная сама выберет живое окно или виджет (MainActivity.resolveAuto).
        boolean migrate = !prefs.getBoolean(K_ZONES_V3, false);
        for (int z = 0; z < 3; z++) {
            String cur = prefs.getString(K_ZONE + z, null);
            if (cur == null) {
                App a = firstByPkg(DEFAULT_ZONES[z]);
                e.putString(K_ZONE + z, a != null ? "auto:" + a.key : "");
            } else if (migrate && cur.startsWith("tile:")) {
                // Прежние версии ставили значки по умолчанию — переводим в живое окно/виджет один раз.
                e.putString(K_ZONE + z, "auto:" + cur.substring(5));
            }
        }
        e.putBoolean(K_ZONES_V3, true);
        save(e);
    }

    // ---------------------------------------------------------------- избранное

    List<String> favs() { return getList(K_FAVS); }

    int favMax() { return Math.max(FAV_MIN, Math.min(FAV_LIMIT, prefs.getInt(K_FAV_MAX, FAV_DEFAULT))); }

    void setFavMax(int n) {
        save(prefs.edit().putInt(K_FAV_MAX, Math.max(FAV_MIN, Math.min(FAV_LIMIT, n))));
        notifyChanged();
    }

    void setFavs(List<String> f) { putList(K_FAVS, f); notifyChanged(); }

    /** @return false, если места нет */
    boolean toggleFav(App a) {
        List<String> f = favs();
        if (f.contains(a.key)) f.remove(a.key);
        else if (f.size() >= favMax()) return false;
        else f.add(a.key);
        setFavs(f);
        return true;
    }

    // ---------------------------------------------------------------- prefs

    List<String> getList(String k) {
        String s = prefs.getString(k, "");
        List<String> out = new ArrayList<>();
        if (!s.isEmpty()) out.addAll(Arrays.asList(s.split("\\|")));
        return out;
    }

    void putList(String k, List<String> v) { save(prefs.edit().putString(k, TextUtils.join("|", v))); }

    /**
     * Надёжная запись настроек. У бокса нет аккумулятора: питание пропадает мгновенно, а /data смонтирован
     * с noauto_da_alloc — асинхронный apply() и неподтверждённое переименование файла могут потеряться,
     * и после включения главная вернётся к умолчаниям. Поэтому: commit() (файл + fsync) и fsync каталога.
     */
    void save(SharedPreferences.Editor e) {
        e.commit();
        final java.io.File dir = new java.io.File(ctx.getApplicationInfo().dataDir, "shared_prefs");
        bg.execute(() -> {
            java.io.FileDescriptor fd = null;
            try {
                fd = android.system.Os.open(dir.getPath(), android.system.OsConstants.O_RDONLY, 0);
                android.system.Os.fsync(fd);
            } catch (Exception ex) {
                android.util.Log.w(Hidden.TAG, "fsync настроек не удался", ex);
            } finally {
                if (fd != null) try { android.system.Os.close(fd); } catch (Exception ignored) { }
            }
        });
    }

    // ---------------------------------------------------------------- значки

    /** Значок — скруглённый квадрат. */
    static Bitmap renderIcon(Drawable d, int size) {
        Bitmap raw = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(raw);
        if (d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable a = (AdaptiveIconDrawable) d;
            int pad = size / 4;   // слой 108dp при видимой части 72dp
            Drawable back = a.getBackground(), fore = a.getForeground();
            if (back != null) { back.setBounds(-pad, -pad, size + pad, size + pad); back.draw(c); }
            if (fore != null) { fore.setBounds(-pad, -pad, size + pad, size + pad); fore.draw(c); }
        } else {
            c.drawColor(0xFF2C2C2E);
            int in = size / 8;
            d.setBounds(in, in, size - in, size - in);
            d.draw(c);
        }
        Bitmap out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setShader(new BitmapShader(raw, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        float r = size * 0.225f;
        new Canvas(out).drawRoundRect(new RectF(0, 0, size, size), r, r, p);
        raw.recycle();
        return out;
    }
}
