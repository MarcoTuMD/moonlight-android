package com.limelight.utils;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import android.os.Build;

import java.net.InetAddress;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NetHelper {
    public static boolean isActiveNetworkVpn(Context context) {
        ConnectivityManager connMgr = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Network activeNetwork = connMgr.getActiveNetwork();
            if (activeNetwork != null) {
                NetworkCapabilities netCaps = connMgr.getNetworkCapabilities(activeNetwork);
                if (netCaps != null) {
                    return netCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                            !netCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN);
                }
            }
        }
        else {
            NetworkInfo activeNetworkInfo = connMgr.getActiveNetworkInfo();
            if (activeNetworkInfo != null) {
                return activeNetworkInfo.getType() == ConnectivityManager.TYPE_VPN;
            }
        }

        return false;
    }

    public static final String TAILSCALE_PACKAGE = "com.tailscale.ipn";

    private static final Pattern IPV4_LITERAL = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.\\d{1,3}\\.\\d{1,3}$");

    // Tailscale gives devices addresses in 100.64.0.0/10 and fd7a:115c:a1e0::/48, and MagicDNS
    // names under ts.net. Only literals and names are checked, so this never touches the network.
    public static boolean isTailscaleAddress(String address) {
        if (address == null) {
            return false;
        }

        String addr = address.trim().toLowerCase(Locale.ROOT);
        if (addr.startsWith("[") && addr.endsWith("]")) {
            addr = addr.substring(1, addr.length() - 1);
        }

        if (addr.endsWith(".ts.net") || addr.endsWith(".ts.net.")) {
            return true;
        }
        if (addr.startsWith("fd7a:115c:a1e0:")) {
            return true;
        }

        Matcher m = IPV4_LITERAL.matcher(addr);
        if (m.matches()) {
            int first = Integer.parseInt(m.group(1));
            int second = Integer.parseInt(m.group(2));
            return first == 100 && second >= 64 && second <= 127;
        }

        return false;
    }

    private static boolean isTailscaleAddress(InetAddress address) {
        byte[] b = address.getAddress();
        if (b.length == 4) {
            return (b[0] & 0xFF) == 100 && (b[1] & 0xC0) == 64;
        }
        return b.length == 16 && (b[0] & 0xFF) == 0xfd && (b[1] & 0xFF) == 0x7a &&
                (b[2] & 0xFF) == 0x11 && (b[3] & 0xFF) == 0x5c &&
                (b[4] & 0xFF) == 0xa1 && (b[5] & 0xFF) == 0xe0;
    }

    // True if a VPN with a Tailscale address is up, whatever app provides it
    public static boolean isTailscaleConnected(Context context) {
        ConnectivityManager connMgr = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
        for (Network network : connMgr.getAllNetworks()) {
            NetworkCapabilities netCaps = connMgr.getNetworkCapabilities(network);
            if (netCaps == null || !netCaps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                continue;
            }

            LinkProperties linkProperties = connMgr.getLinkProperties(network);
            if (linkProperties == null) {
                continue;
            }

            for (LinkAddress linkAddress : linkProperties.getLinkAddresses()) {
                if (isTailscaleAddress(linkAddress.getAddress())) {
                    return true;
                }
            }
        }

        return false;
    }

    // The launcher intent for the Tailscale app, or null if it isn't installed
    public static Intent getTailscaleLaunchIntent(Context context) {
        PackageManager pm = context.getPackageManager();
        Intent intent = null;
        if (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
            intent = pm.getLeanbackLaunchIntentForPackage(TAILSCALE_PACKAGE);
        }
        if (intent == null) {
            intent = pm.getLaunchIntentForPackage(TAILSCALE_PACKAGE);
        }
        return intent;
    }
}
