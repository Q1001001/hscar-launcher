package ru.tbox.lite;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.provider.Settings;
import android.util.Log;

import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Автоматическая смена темы по своему расписанию (вместо встроенного в прошивку «день 06:00–18:59»).
 * В режиме «авто» HSCar сам выставляет системный режим (setting_key_daynight_mode = 0/1) на границах диапазона.
 *
 * Диапазон светлой темы задаётся вручную или, если включено «по восходу и закату», пересчитывается раз в сутки
 * (и при смене места) из координат бокса: светлая — с восхода + {@link #AFTER_SUNRISE} мин,
 * тёмная — с заката − {@link #BEFORE_SUNSET} мин. Восход/закат считаются на устройстве (алгоритм NOAA, ±1–2 мин),
 * без интернета. Координаты — последняя известная точка (GPS бокса; её обновляет и Навигатор), без активного запроса.
 */
final class ThemeAuto {
    /** Солнце на 3–4° над горизонтом: в салоне уже светло (утром) / ещё светло (вечером). */
    static final int AFTER_SUNRISE = 20, BEFORE_SUNSET = 20;

    static final String K_START = "light_start", K_END = "light_end", K_SUN = "sun_auto";
    static final String K_LAT = "sun_lat", K_LON = "sun_lon", K_RISE = "sun_rise", K_SET = "sun_set", K_DAY = "sun_day", K_FIX = "sun_fix_time";

    private ThemeAuto() { }

    private static SharedPreferences p(Context c) { return AppRepo.get(c).prefs; }

    static int start(Context c) { return p(c).getInt(K_START, 6 * 60); }
    static int end(Context c) { return p(c).getInt(K_END, 19 * 60); }
    static boolean sunAuto(Context c) { return p(c).getBoolean(K_SUN, false); }

    /** Задать диапазон вручную (выключает «по восходу и закату»). */
    static void setRange(Context c, int start, int end) {
        AppRepo.get(c).save(p(c).edit().putInt(K_START, start).putInt(K_END, end).putBoolean(K_SUN, false));
        evaluate(c);
    }

    static void setSunAuto(Context c, boolean on) {
        AppRepo.get(c).save(p(c).edit().putBoolean(K_SUN, on).remove(K_DAY));
        evaluate(c);
    }

    /** Раз в минуту (TIME_TICK) и при смене времени/пояса: обновить диапазон и при необходимости переключить тему. */
    static void evaluate(Context c) {
        if (Theme.mode(c) != Theme.AUTO || Theme.carSource(c)) return;   // источник — магнитола: расписание не вмешивается
        if (sunAuto(c)) updateFromSun(c, false);
        Calendar now = Calendar.getInstance();
        int m = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE);
        int s = start(c), e = end(c);
        boolean light = s <= e ? (m >= s && m < e) : (m >= s || m < e);
        int want = light ? Theme.LIGHT : Theme.DARK;
        int cur = Settings.System.getInt(c.getContentResolver(), Theme.SYS_KEY, -1);
        boolean night = Theme.isNight(c.getResources().getConfiguration());
        if (cur != want || night != (want == Theme.DARK)) {
            Log.i(Hidden.TAG, "автотема: " + (light ? "светлая" : "тёмная") + " (" + hhmm(s) + "–" + hhmm(e) + ")");
            Theme.applySystem(c, want);
        }
    }

    /** Пересчитать диапазон по солнцу. force — даже если сегодня уже считали. @return true — данные есть. */
    static boolean updateFromSun(Context c, boolean force) {
        Location loc = lastLocation(c);
        Calendar now = Calendar.getInstance();
        int day = now.get(Calendar.YEAR) * 1000 + now.get(Calendar.DAY_OF_YEAR);
        SharedPreferences pr = p(c);
        if (loc != null) {
            boolean moved = Math.abs(loc.getLatitude() - pr.getFloat(K_LAT, 999f)) > 0.5 || Math.abs(loc.getLongitude() - pr.getFloat(K_LON, 999f)) > 0.5;
            if (!force && !moved && pr.getInt(K_DAY, 0) == day) return true;
            int[] rs = sunTimes(loc.getLatitude(), loc.getLongitude(), now);
            SharedPreferences.Editor ed = pr.edit().putFloat(K_LAT, (float) loc.getLatitude()).putFloat(K_LON, (float) loc.getLongitude())
                    .putLong(K_FIX, loc.getTime()).putInt(K_DAY, day);
            if (rs != null) {
                ed.putInt(K_RISE, rs[0]).putInt(K_SET, rs[1])
                  .putInt(K_START, Math.min(rs[0] + AFTER_SUNRISE, 23 * 60 + 59))
                  .putInt(K_END, Math.max(rs[1] - BEFORE_SUNSET, 0));
                Log.i(Hidden.TAG, "солнце: восход " + hhmm(rs[0]) + ", закат " + hhmm(rs[1]));
            } else {
                ed.remove(K_RISE).remove(K_SET);   // полярный день/ночь — диапазон не трогаем
            }
            AppRepo.get(c).save(ed);
            return true;
        }
        return pr.contains(K_RISE);
    }

    /** Самая свежая из последних известных точек (GPS, сеть, пассивный провайдер). Без активного запроса. */
    static Location lastLocation(Context c) {
        LocationManager lm = c.getSystemService(LocationManager.class);
        Location best = null;
        if (lm == null) return null;
        for (String prov : new String[]{ LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, "fused", LocationManager.PASSIVE_PROVIDER }) {
            try {
                Location l = lm.getLastKnownLocation(prov);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (RuntimeException ignored) { }
        }
        return best;
    }

    /**
     * Восход и закат (минуты местного времени) — алгоритм NOAA (Almanac for Computers), зенит 90°50′.
     * null — солнце сегодня не восходит или не заходит.
     */
    static int[] sunTimes(double lat, double lon, Calendar date) {
        Double r = sunEvent(lat, lon, date, true), s = sunEvent(lat, lon, date, false);
        if (r == null || s == null) return null;
        return new int[]{ (int) Math.round(r * 60) % 1440, (int) Math.round(s * 60) % 1440 };
    }

    private static Double sunEvent(double lat, double lon, Calendar date, boolean rising) {
        int n = date.get(Calendar.DAY_OF_YEAR);
        double lngHour = lon / 15.0;
        double t = n + ((rising ? 6 : 18) - lngHour) / 24.0;
        double M = 0.9856 * t - 3.289;
        double L = norm360(M + 1.916 * sin(M) + 0.020 * sin(2 * M) + 282.634);
        double RA = norm360(Math.toDegrees(Math.atan(0.91764 * tan(L))));
        RA += Math.floor(L / 90) * 90 - Math.floor(RA / 90) * 90;
        RA /= 15.0;
        double sinDec = 0.39782 * sin(L), cosDec = Math.cos(Math.asin(sinDec));
        double cosH = (cos(90.833) - sinDec * sin(lat)) / (cosDec * cos(lat));
        if (cosH > 1 || cosH < -1) return null;
        double H = rising ? 360 - Math.toDegrees(Math.acos(cosH)) : Math.toDegrees(Math.acos(cosH));
        H /= 15.0;
        double T = H + RA - 0.06571 * t - 6.622;
        double UT = ((T - lngHour) % 24 + 24) % 24;
        TimeZone tz = TimeZone.getDefault();
        double offset = tz.getOffset(date.getTimeInMillis()) / 3600000.0;
        return ((UT + offset) % 24 + 24) % 24;
    }

    private static double sin(double d) { return Math.sin(Math.toRadians(d)); }
    private static double cos(double d) { return Math.cos(Math.toRadians(d)); }
    private static double tan(double d) { return Math.tan(Math.toRadians(d)); }
    private static double norm360(double d) { return ((d % 360) + 360) % 360; }

    static String hhmm(int m) { return String.format(Locale.ROOT, "%02d:%02d", (m / 60) % 24, m % 60); }
}
