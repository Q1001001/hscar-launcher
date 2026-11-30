package ru.tbox.lite;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.KeyEvent;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Музыка: текущий плеер для мини-плеера на панели и продолжение воспроизведения после запуска машины.
 *
 * Бокс без аккумулятора — питание пропадает вместе с зажиганием, и плеер не успевает ничего запомнить.
 * Поэтому HSCar сам помнит, какой плеер играл последним и играл ли он в момент выключения; после загрузки
 * подключается к нему (MediaBrowserService, как Android Auto) и даёт команду «play».
 * Штатный приёмник медиакнопок прошивки — компонент проекции (com.suding.speedplay), поэтому
 * «просто нажать play» нельзя: команда ушла бы в проекцию, а не в плеер.
 */
final class MediaCtl {
    static final String K_PLAYER = "media_player_bar", K_RESUME = "media_resume";
    private static final String K_LAST = "media_last_pkg", K_PLAYING = "media_was_playing", K_BOOT = "media_resumed_boot";

    /** Не плееры (или видео — его после запуска продолжать не нужно). */
    private static final Set<String> IGNORE = new HashSet<>(Arrays.asList(
            "android", "com.android.bluetooth", "com.android.server.telecom", "com.suding.speedplay",
            "com.google.android.youtube", "com.vk.vkvideo", "com.android.systemui", "com.google.android.googlequicksearchbox"));
    /** Видео: в мини-плеере показываем, но после запуска не продолжаем. */
    private static final Set<String> VIDEO = new HashSet<>(Arrays.asList("com.google.android.youtube", "com.vk.vkvideo"));

    interface Listener { void onMedia(MediaController c); }

    private final Context ctx;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Listener listener;
    private MediaSessionManager msm;
    private MediaController current;
    private final MediaSessionManager.OnActiveSessionsChangedListener sessions = this::pick;
    private final MediaController.Callback cb = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState s) { remember(); listener.onMedia(current); }
        @Override public void onMetadataChanged(MediaMetadata m) { listener.onMedia(current); }
        @Override public void onSessionDestroyed() { ui.post(() -> pick(null)); }
    };

    MediaCtl(Context c, Listener l) {
        ctx = c;
        prefs = AppRepo.get(c).prefs;
        listener = l;
    }

    static boolean barEnabled(Context c) { return AppRepo.get(c).prefs.getBoolean(K_PLAYER, true); }
    static boolean resumeEnabled(Context c) { return AppRepo.get(c).prefs.getBoolean(K_RESUME, true); }
    static String lastPlayer(Context c) { return AppRepo.get(c).prefs.getString(K_LAST, null); }

    void start() {
        msm = ctx.getSystemService(MediaSessionManager.class);
        try {
            msm.addOnActiveSessionsChangedListener(sessions, null, ui);
            pick(msm.getActiveSessions(null));
        } catch (RuntimeException e) {
            Log.w(Hidden.TAG, "сессии плееров недоступны", e);
        }
    }

    void stop() {
        if (msm != null) try { msm.removeOnActiveSessionsChangedListener(sessions); } catch (RuntimeException ignored) { }
        if (current != null) current.unregisterCallback(cb);
        current = null;
    }

    MediaController current() { return current; }

    static boolean isPlaying(MediaController c) {
        PlaybackState s = c == null ? null : c.getPlaybackState();
        return s != null && (s.getState() == PlaybackState.STATE_PLAYING || s.getState() == PlaybackState.STATE_BUFFERING);
    }

    /** Плеер для панели: играющий, иначе самый свежий из приостановленных. */
    private void pick(List<MediaController> list) {
        if (list == null) try { list = msm.getActiveSessions(null); } catch (RuntimeException e) { list = null; }
        // Приоритет: музыка играет > музыка на паузе > видео играет > видео на паузе. Видео (VK, YouTube — часто
        // в живых окнах главной) показываем, только если музыкального плеера нет: иначе кнопки панели управляли бы
        // роликом в зоне, а не музыкой.
        MediaController best = null;
        int bestScore = 0;
        if (list != null) for (MediaController c : list) {
            if (IGNORE.contains(c.getPackageName()) && !VIDEO.contains(c.getPackageName())) continue;
            PlaybackState s = c.getPlaybackState();
            int st = s == null ? PlaybackState.STATE_NONE : s.getState();
            if (st == PlaybackState.STATE_NONE || st == PlaybackState.STATE_ERROR || st == PlaybackState.STATE_STOPPED) continue;
            int score = (VIDEO.contains(c.getPackageName()) ? 1 : 3) + (isPlaying(c) ? 1 : 0);
            if (score > bestScore) { best = c; bestScore = score; }
        }
        boolean same = best != null && current != null && best.getSessionToken().equals(current.getSessionToken());
        if (!same) {
            if (current != null) current.unregisterCallback(cb);
            current = best;
            if (current != null) current.registerCallback(cb, ui);
        }
        remember();
        listener.onMedia(current);
    }

    /** Запомнить последний музыкальный плеер и играет ли он (питание могут выключить в любую секунду). */
    private void remember() {
        if (current == null || VIDEO.contains(current.getPackageName())) return;
        String pkg = current.getPackageName();
        boolean playing = isPlaying(current);
        PlaybackState s = current.getPlaybackState();
        if (!playing && s != null && s.getState() == PlaybackState.STATE_BUFFERING) return;
        if (pkg.equals(prefs.getString(K_LAST, null)) && playing == prefs.getBoolean(K_PLAYING, false)) return;
        AppRepo.get(ctx).save(prefs.edit().putString(K_LAST, pkg).putBoolean(K_PLAYING, playing));
    }

    // ---------------------------------------------------------------- пауза при смене темы

    /*
     * При смене темы Android пересоздаёт окна приложений, и VK Видео после пересоздания сам запускает ролик,
     * даже если он стоял на паузе. Перед сменой темы запоминаем плееры на паузе; если в ближайшие секунды
     * какой-то из них заиграл — один раз ставим его обратно на паузу. Сессию сопоставляем по пакету:
     * после пересоздания она может быть новой.
     */
    private static final Set<String> held = new HashSet<>();
    private static long holdUntil;
    private static final Handler H = new Handler(Looper.getMainLooper());
    private static final long HOLD_MS = 8000;

    static void holdPaused(Context c, String why) {
        final Context app = c.getApplicationContext();
        List<MediaController> l = sessions(app);
        if (l == null) return;
        boolean was = !held.isEmpty() && SystemClock.uptimeMillis() < holdUntil;
        for (MediaController m : l) {
            PlaybackState s = m.getPlaybackState();
            int st = s == null ? PlaybackState.STATE_NONE : s.getState();
            // VK после команды «пауза» часто не обновляет сессию и продолжает сообщать «играет» — поэтому
            // главный признак паузы — нет звука от приложения.
            boolean paused = st == PlaybackState.STATE_PAUSED
                    || (isPlaying(m) && audioActive(app, m.getPackageName()) == Boolean.FALSE);
            if (paused && held.add(m.getPackageName()))
                DiagLog.i("пауза при смене темы (" + why + "): держу " + m.getPackageName());
        }
        if (held.isEmpty()) return;
        holdUntil = SystemClock.uptimeMillis() + HOLD_MS;
        if (!was) H.postDelayed(new Runnable() {
            @Override public void run() {
                if (SystemClock.uptimeMillis() > holdUntil) { held.clear(); return; }
                List<MediaController> now = sessions(app);
                if (now != null) for (MediaController m : now) {
                    String pkg = m.getPackageName();
                    if (!held.contains(pkg)) continue;
                    Boolean audio = audioActive(app, pkg);
                    if (audio != null ? audio : isPlaying(m)) {
                        m.getTransportControls().pause();
                        held.remove(pkg);
                        DiagLog.i("пауза при смене темы: " + pkg + " заиграл сам — снова пауза");
                    }
                }
                if (held.isEmpty()) return;
                H.postDelayed(this, 200);
            }
        }, 200);
    }

    /** Играет ли звук приложения (AudioTrack в состоянии started); null — узнать не удалось. */
    private static Boolean audioActive(Context c, String pkg) {
        try {
            int uid = c.getPackageManager().getPackageUid(pkg, 0);
            java.lang.reflect.Method getUid = android.media.AudioPlaybackConfiguration.class.getMethod("getClientUid");
            java.lang.reflect.Method getState = android.media.AudioPlaybackConfiguration.class.getMethod("getPlayerState");
            for (android.media.AudioPlaybackConfiguration p : c.getSystemService(android.media.AudioManager.class).getActivePlaybackConfigurations()) {
                if ((int) getUid.invoke(p) != uid) continue;
                if ((int) getState.invoke(p) == 2) return true;     // PLAYER_STATE_STARTED
            }
            return false;
        } catch (Exception e) {
            return null;
        }
    }

    private static List<MediaController> sessions(Context c) {
        try { return c.getSystemService(MediaSessionManager.class).getActiveSessions(null); }
        catch (RuntimeException e) { return null; }
    }

    // ---------------------------------------------------------------- управление

    void playPause() {
        if (current == null) return;
        if (isPlaying(current)) current.getTransportControls().pause();
        else current.getTransportControls().play();
    }

    void next() { if (current != null) current.getTransportControls().skipToNext(); }

    /** Открыть экран плеера. */
    void open() {
        if (current == null) return;
        try {
            if (current.getSessionActivity() != null) { current.getSessionActivity().send(); return; }
        } catch (Exception ignored) { }
        Intent i = ctx.getPackageManager().getLaunchIntentForPackage(current.getPackageName());
        if (i != null) try { Hidden.startOnDefaultDisplay(ctx, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (RuntimeException ignored) { }
    }

    // ---------------------------------------------------------------- продолжение после запуска

    /**
     * Вызывается при старте панели. Только в первые минуты после загрузки и один раз за загрузку; только если
     * при выключении музыка играла. Через 20 с (сеть и плеер успевают подняться), повтор через 20 с.
     */
    void maybeResume() {
        if (!resumeEnabled(ctx) || SystemClock.elapsedRealtime() > 5 * 60_000L) return;
        int boot = Settings.Global.getInt(ctx.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (boot == prefs.getInt(K_BOOT, -2)) return;
        final String pkg = prefs.getString(K_LAST, null);
        if (pkg == null || !prefs.getBoolean(K_PLAYING, false)) return;
        AppRepo.get(ctx).save(prefs.edit().putInt(K_BOOT, boot));
        ui.postDelayed(() -> resume(pkg, 1), 25_000);
    }

    private void resume(final String pkg, final int attempt) {
        if (isPlaying(current)) { Log.i(Hidden.TAG, "продолжение музыки: уже играет " + current.getPackageName()); return; }
        Log.i(Hidden.TAG, "продолжение музыки: " + pkg + ", попытка " + attempt);
        if (!viaBrowser(pkg)) viaButton(pkg);
        if (attempt < 2) ui.postDelayed(() -> resume(pkg, attempt + 1), 20_000);
    }

    /** MediaBrowserService плеера → сессия → play (так продолжают музыку Android Auto и магнитолы). */
    private boolean viaBrowser(String pkg) {
        List<ResolveInfo> l = ctx.getPackageManager().queryIntentServices(
                new Intent("android.media.browse.MediaBrowserService").setPackage(pkg), 0);
        if (l.isEmpty()) return false;
        final MediaBrowser[] mb = new MediaBrowser[1];
        mb[0] = new MediaBrowser(ctx, new ComponentName(pkg, l.get(0).serviceInfo.name), new MediaBrowser.ConnectionCallback() {
            @Override public void onConnected() {
                try {
                    new MediaController(ctx, mb[0].getSessionToken()).getTransportControls().play();
                    Log.i(Hidden.TAG, "продолжение музыки: play через MediaBrowser " + pkg);
                } catch (RuntimeException e) { Log.w(Hidden.TAG, "play через MediaBrowser", e); }
                ui.postDelayed(mb[0]::disconnect, 3000);
            }
            @Override public void onConnectionFailed() { Log.w(Hidden.TAG, "MediaBrowser " + pkg + ": нет подключения"); viaButton(pkg); }
        }, null);
        mb[0].connect();
        return true;
    }

    /** Запасной путь: медиакнопка «play» прямо приёмнику плеера. */
    private void viaButton(String pkg) {
        Intent q = new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg);
        List<ResolveInfo> l = ctx.getPackageManager().queryBroadcastReceivers(q, 0);
        if (l.isEmpty()) return;
        ComponentName cn = new ComponentName(pkg, l.get(0).activityInfo.name);
        for (int a : new int[]{ KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP })
            ctx.sendBroadcast(new Intent(Intent.ACTION_MEDIA_BUTTON).setComponent(cn)
                    .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(a, KeyEvent.KEYCODE_MEDIA_PLAY)));
        Log.i(Hidden.TAG, "продолжение музыки: медиакнопка → " + cn.flattenToShortString());
    }
}
