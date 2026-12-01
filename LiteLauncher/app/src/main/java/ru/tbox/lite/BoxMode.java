package ru.tbox.lite;

import android.content.Context;
import android.os.PowerManager;
import android.util.Log;

/**
 * Режим USB бокса — переключатель прошивки persist.sdcarplay.reverse.disable, который читает при загрузке
 * скрипт производителя /system/bin/sd-reverse.sh:
 * <ul>
 * <li>0 — «Машина»: бокс представляется магнитоле как iPhone (USB-функции Apple, sdCarplaySvc), экран идёт через CarPlay.
 *     adb по USB не работает. Скрипт закрепляет частоты процессора (1612 / 1804 МГц).</li>
 * <li>1 — «Отладка»: обычное Android-устройство с adb по USB (установщик HSCar, scrcpy); магнитола бокс не видит.</li>
 * </ul>
 * Применяется только после перезагрузки. Режим, который работает сейчас, — persist.carplay.auto, его выставляет тот же
 * скрипт при загрузке (0 — отладка, 1/2 — CarPlay/Android Auto).
 */
final class BoxMode {
    static final String P_DISABLE = "persist.sdcarplay.reverse.disable", P_RUNNING = "persist.carplay.auto";

    private BoxMode() { }

    /** Выбранный режим (действует со следующей загрузки): true — машина. */
    static boolean carSelected() { return !"1".equals(PerfCtl.prop(P_DISABLE)); }

    /** Режим, в котором бокс загрузился: true — машина, false — отладка, null — неизвестно. */
    static Boolean carRunning() {
        String v = PerfCtl.prop(P_RUNNING);
        if (v == null || v.isEmpty()) return null;
        return !"0".equals(v);
    }

    /** @return null — записано, иначе текст ошибки. */
    static String select(boolean car) {
        String want = car ? "0" : "1";
        PerfCtl.setProp(P_DISABLE, want);
        String now = PerfCtl.prop(P_DISABLE);
        Log.i(Hidden.TAG, "режим бокса: " + (car ? "машина" : "отладка") + " (" + P_DISABLE + "=" + now + ")");
        return want.equals(now) ? null : "прошивка не дала изменить " + P_DISABLE;
    }

    // ---------------------------------------------------------------- протокол: CarPlay / Android Auto

    /**
     * Протокол, которым бокс подключается к магнитоле в режиме «Машина». Хранит драйвер qpdata: 1000 — CarPlay
     * (sd-reverse.sh запускает sdCarplaySvc), 2000 — Android Auto (sdAutoReverse). Меняет его служба проекции по
     * команде «AT#CS1» / «AT#CS2» в свой порт /dev/carplaySvc_serial (так делает штатное com.carsyso.main,
     * RevertConnectTypeSwitchActivity) и сама перезагружает бокс. Порт есть только пока служба работает — в «Машине».
     */
    static final String CP_AA = "/sys/devices/platform/soc/soc:qpdata_driver/cp_aa", SERIAL = "/dev/carplaySvc_serial";
    /** Пробный запуск Android Auto: время переключения; не подтвердили на экране — возврат к CarPlay. */
    static final String K_AA_TRIAL = "aa_trial";
    static final long TRIAL_MS = 180_000;

    /**
     * Протокол, в котором бокс работает: true — Android Auto, false — CarPlay, null — режим «Отладка» или неизвестно.
     * cp_aa драйвер отдаёт только root («Bad file descriptor» для uid system), поэтому — по persist.carplay.auto,
     * который sd-reverse.sh выставляет при загрузке (1 — CarPlay, 2 — Android Auto, 0 — отладка).
     */
    static Boolean aaSelected() {
        String v = PerfCtl.prop(P_RUNNING);
        return "2".equals(v) ? Boolean.TRUE : "1".equals(v) ? Boolean.FALSE : null;
    }

    static boolean canSwitchProtocol() { return new java.io.File(SERIAL).exists(); }

    /** @return null — команда отправлена, иначе текст ошибки. */
    static String sendProtocol(boolean aa) {
        String cmd = "AT#CS" + (aa ? "2" : "1");
        try (java.io.FileOutputStream o = new java.io.FileOutputStream(SERIAL)) {
            o.write((cmd + "\r\n").getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            o.flush();
            DiagLog.i("протокол: отправлено " + cmd + " (" + (aa ? "Android Auto" : "CarPlay") + ")");
            return null;
        } catch (java.io.IOException | SecurityException e) {
            DiagLog.i("протокол: не удалось отправить " + cmd + ": " + e.getMessage());
            return e.getMessage();
        }
    }

    /**
     * Переключить протокол: команда службе проекции; если через 8 с бокс не перезагрузился сам — перезагрузить
     * (не принятая службой команда просто вернёт прежний протокол). aa=true ставит пробный запуск (см. {@link #K_AA_TRIAL}).
     */
    static String switchProtocol(Context c, boolean aa) {
        AppRepo r = AppRepo.get(c);
        if (aa) r.save(r.prefs.edit().putLong(K_AA_TRIAL, System.currentTimeMillis()));
        else r.save(r.prefs.edit().remove(K_AA_TRIAL));
        boolean mark = markCarplay(!aa && Boolean.TRUE.equals(aaSelected()));
        String err = sendProtocol(aa);
        // Команду не приняли, но отметка стоит — перезагрузка, и CarPlay вернёт скрипт Magisk.
        if (err != null && !mark) return err;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            DiagLog.i("протокол: служба не перезагрузила бокс за 8 с — перезагружаю");
            reboot(c);
        }, 8000);
        return null;
    }

    /** Срок подтверждения пробного Android Auto (uptime, мс), 0 — пробы нет. */
    static volatile long trialDeadline;

    /**
     * При старте панели: если включали Android Auto на пробу и бокс загрузился в нём — ждать подтверждения на экране
     * {@link #TRIAL_MS}; не подтвердили (картинки на магнитоле нет — некому нажать) — вернуть CarPlay.
     */
    static void trialOnBoot(Context c) {
        AppRepo r = AppRepo.get(c);
        if (r.prefs.getLong(K_AA_TRIAL, 0) == 0) return;
        Boolean aa = aaSelected(), car = carRunning();
        if (!Boolean.TRUE.equals(car) || !Boolean.TRUE.equals(aa)) {
            DiagLog.i("пробный Android Auto: бокс загрузился не в нём (" + P_RUNNING + "=" + PerfCtl.prop(P_RUNNING) + ") — проба снята");
            r.save(r.prefs.edit().remove(K_AA_TRIAL));
            return;
        }
        trialDeadline = android.os.SystemClock.uptimeMillis() + TRIAL_MS;
        DiagLog.i("пробный Android Auto: жду подтверждения на экране " + TRIAL_MS / 1000 + " с, иначе возврат к CarPlay");
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
            if (!trialActive(c)) return;
            DiagLog.i("пробный Android Auto не подтверждён — возвращаю CarPlay");
            trialDeadline = 0;
            String err = switchProtocol(c, false);
            if (err != null) DiagLog.i("возврат CarPlay не удался: " + err);
        }, TRIAL_MS);
    }

    static boolean trialActive(Context c) {
        return trialDeadline > 0 && AppRepo.get(c).prefs.getLong(K_AA_TRIAL, 0) != 0;
    }

    static void trialConfirm(Context c) {
        trialDeadline = 0;
        AppRepo r = AppRepo.get(c);
        r.save(r.prefs.edit().remove(K_AA_TRIAL));
        DiagLog.i("Android Auto подтверждён на экране — остаётся");
    }

    /**
     * Отметка для скрипта Magisk (service.d/tbox-boot.sh): при следующей загрузке он сам запишет cp_aa=1000, если
     * служба проекции не вернула CarPlay. Ставится при уходе из Android Auto, снимается при включении Android Auto.
     * @return true — отметка стоит.
     */
    static boolean markCarplay(boolean on) {
        java.io.File f = new java.io.File("/data/system/hscar/proto_carplay");
        try {
            if (!on) { f.delete(); return false; }
            java.io.File dir = f.getParentFile();
            if (dir != null && !dir.isDirectory()) dir.mkdirs();
            boolean ok = f.exists() || f.createNewFile();
            DiagLog.i("протокол: отметка возврата к CarPlay " + (ok ? "поставлена" : "не поставлена"));
            return ok;
        } catch (java.io.IOException | SecurityException e) {
            DiagLog.i("протокол: отметка возврата к CarPlay не поставлена: " + e.getMessage());
            return false;
        }
    }

    // ---------------------------------------------------------------- сертификат Android Auto

    /**
     * Сертификат, которым бокс представляется магнитоле в Android Auto (подписан корневым Google Automotive Link).
     * Срок проверяет магнитола по своим часам: после него Android Auto может перестать подключаться
     * (STATUS_AUTHENTICATION_FAILURE_CERT_EXPIRED). Новые файлы штатно ставятся с флешки (com.carsyso.main копирует
     * AndroidAuto.crt, Client.crt, Client.privatekey в /mnt/vendor/qcache) — их выпускает производитель бокса.
     */
    static final String AA_CERT = "/mnt/vendor/qcache/Client.crt";
    static final int CERT_WARN_DAYS = 14;

    /** Окончание срока сертификата (мс) или 0 — не прочитать. */
    static long aaCertNotAfter() {
        try (java.io.FileInputStream in = new java.io.FileInputStream(AA_CERT)) {
            java.security.cert.X509Certificate x = (java.security.cert.X509Certificate)
                    java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(in);
            return x.getNotAfter().getTime();
        } catch (Exception e) {
            return 0;
        }
    }

    /** Дней до окончания (отрицательно — истёк), Integer.MIN_VALUE — не прочитать. */
    static int aaCertDaysLeft() {
        long t = aaCertNotAfter();
        if (t == 0) return Integer.MIN_VALUE;
        return (int) Math.floor((t - System.currentTimeMillis()) / 86_400_000.0);
    }

    /** Строка для настроек и журнала; warn[0] = true — пора предупреждать. */
    static String aaCertSummary(boolean[] warn) {
        long t = aaCertNotAfter();
        if (t == 0) { if (warn != null) warn[0] = false; return "сертификат Android Auto: не прочитать (" + AA_CERT + ")"; }
        String date = new java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", new java.util.Locale("ru")).format(new java.util.Date(t));
        int left = aaCertDaysLeft();
        boolean w = left < CERT_WARN_DAYS;
        if (warn != null) warn[0] = w;
        if (left < 0) return "сертификат Android Auto истёк " + date + " — магнитола может не подключать Android Auto; новый — у производителя бокса";
        if (w) return "сертификат Android Auto истекает " + date + " (через " + left + " дн.) — запросите новый у производителя бокса";
        return "сертификат Android Auto до " + date;
    }

    static void reboot(Context c) {
        try { c.getSystemService(PowerManager.class).reboot(null); }
        catch (RuntimeException e) { Log.w(Hidden.TAG, "перезагрузка", e); }
    }
}
