package ru.tbox.lite;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.provider.Settings;
import android.telephony.ServiceState;
import android.telephony.SignalStrength;
import android.telephony.TelephonyManager;
import android.util.Log;

/**
 * Состояние Wi-Fi и мобильной сети для значков дока (опрос, без подписок — дёшево и без утечек).
 * OFF — выключено / нет SIM / мобильные данные выключены; SEARCH — включено, но не подключено; ON — подключено.
 */
final class NetStatus {
    static final int OFF = 0, SEARCH = 1, ON = 2;

    int wifi = OFF, wifiLevel = 0;      // уровень 0..4
    int cell = OFF, cellLevel = 0;
    /** Подписи под значками: тип мобильной сети (LTE, 3G…) и диапазон Wi-Fi (2,4 / 5 ГГц). */
    String cellType = "", wifiBand = "";

    private final Context c;
    private final WifiManager wm;
    private final ConnectivityManager cm;
    private final TelephonyManager tm;
    private boolean warned;

    NetStatus(Context c) {
        this.c = c;
        wm = c.getSystemService(WifiManager.class);
        cm = c.getSystemService(ConnectivityManager.class);
        tm = c.getSystemService(TelephonyManager.class);
    }

    /** @return true, если что-то изменилось. */
    boolean refresh() {
        int w = OFF, wl = 0, m = OFF, ml = 0;
        String ct = "", wb = "";
        try {
            boolean wifiNet = false, cellNet = false;
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities nc = cm.getNetworkCapabilities(n);
                if (nc == null || !nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) continue;
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifiNet = true;
                if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) cellNet = true;
            }

            if (wm != null && wm.isWifiEnabled()) {
                if (wifiNet) {
                    w = ON;
                    WifiInfo wi = wm.getConnectionInfo();
                    wl = wi == null ? 0 : wm.calculateSignalLevel(wi.getRssi());
                    int max = wm.getMaxSignalLevel();
                    if (max > 0 && max != 4) wl = Math.round(wl * 4f / max);
                    wb = band(wi == null ? 0 : wi.getFrequency());
                } else w = SEARCH;
            }

            boolean airplane = Settings.Global.getInt(c.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON, 0) == 1;
            if (tm != null && !airplane && tm.getSimState() == TelephonyManager.SIM_STATE_READY && tm.isDataEnabled()) {
                ServiceState ss = tm.getServiceState();
                boolean inService = ss != null && ss.getState() == ServiceState.STATE_IN_SERVICE;
                // При подключённом Wi-Fi Android часто гасит мобильные данные — тогда «подключено» = зарегистрирован в сети.
                if (cellNet || inService) {
                    m = ON;
                    SignalStrength s = tm.getSignalStrength();
                    ml = s == null ? 0 : s.getLevel();
                    int t = tm.getDataNetworkType();
                    if (t == TelephonyManager.NETWORK_TYPE_UNKNOWN) t = tm.getVoiceNetworkType();
                    ct = typeName(t);
                } else m = SEARCH;
            }
        } catch (RuntimeException e) {
            if (!warned) { Log.w(Hidden.TAG, "Состояние сети недоступно", e); warned = true; }
        }
        boolean changed = w != wifi || wl != wifiLevel || m != cell || ml != cellLevel
                || !ct.equals(cellType) || !wb.equals(wifiBand);
        wifi = w; wifiLevel = wl; cell = m; cellLevel = ml; cellType = ct; wifiBand = wb;
        return changed;
    }

    private static String band(int mhz) {
        if (mhz >= 5925) return "6 ГГц";
        if (mhz >= 4900) return "5 ГГц";
        if (mhz >= 2400) return "2,4 ГГц";
        return "";
    }

    private static String typeName(int t) {
        switch (t) {
            case TelephonyManager.NETWORK_TYPE_NR: return "5G";
            case TelephonyManager.NETWORK_TYPE_LTE:
            case 19 /* LTE_CA */: return "LTE";
            case TelephonyManager.NETWORK_TYPE_HSPAP: return "H+";
            case TelephonyManager.NETWORK_TYPE_HSPA:
            case TelephonyManager.NETWORK_TYPE_HSDPA:
            case TelephonyManager.NETWORK_TYPE_HSUPA: return "H";
            case TelephonyManager.NETWORK_TYPE_UMTS:
            case TelephonyManager.NETWORK_TYPE_TD_SCDMA:
            case TelephonyManager.NETWORK_TYPE_EVDO_0:
            case TelephonyManager.NETWORK_TYPE_EVDO_A:
            case TelephonyManager.NETWORK_TYPE_EVDO_B:
            case TelephonyManager.NETWORK_TYPE_EHRPD: return "3G";
            case TelephonyManager.NETWORK_TYPE_EDGE: return "E";
            case TelephonyManager.NETWORK_TYPE_GPRS: return "G";
            case TelephonyManager.NETWORK_TYPE_GSM:
            case TelephonyManager.NETWORK_TYPE_CDMA:
            case TelephonyManager.NETWORK_TYPE_1xRTT:
            case TelephonyManager.NETWORK_TYPE_IDEN: return "2G";
            default: return "";
        }
    }
}
