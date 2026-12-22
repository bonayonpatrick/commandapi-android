package com.jiroriyuma.commandapi;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.Enumeration;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okio.BufferedSource;

final class NetworkHelper {

    private static final String TAG = "NetworkHelper";

    private static final int PUBLIC_IP_TIMEOUT_MS = 5000;
    /** Answers with nothing but the caller's public address as plain text. */
    private static final String PUBLIC_IP_URL = "https://api.ipify.org";

    private static final Pattern IPV4 = Pattern.compile("(?:(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(?:25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)");
    private static final Pattern IPV6 = Pattern.compile("[0-9a-fA-F:.]{2,45}"); // must also contain ':' (checked in code)

    private static final OkHttpClient HTTP = TlsCompat.apply(new OkHttpClient.Builder()
            .connectTimeout(PUBLIC_IP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(PUBLIC_IP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(PUBLIC_IP_TIMEOUT_MS, TimeUnit.MILLISECONDS))
            .build();

    private NetworkHelper() {}

    /**
     * "addresses": every non-loopback IP address on every network interface (Wi-Fi, mobile data, VPN...), as before.
     * Plus one more entry, interface "public": the address the internet sees (from api.ipify.org). Left out if the phone is offline.
     */
    static JSONObject getIpAddresses() throws JSONException {
        JSONArray list = new JSONArray();
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            for (NetworkInterface iface : Collections.list(interfaces)) {
                if (!iface.isUp() || iface.isLoopback()) continue;
                for (InetAddress addr : Collections.list(iface.getInetAddresses())) {
                    String type = addr instanceof Inet4Address ? "IPv4" : addr instanceof Inet6Address ? "IPv6" : "?";
                    list.put(new JSONObject().put("interface", iface.getName()).put("address", addr.getHostAddress()).put("type", type));
                }
            }
        } catch (SocketException e) {
            return JsonUtils.error(e);
        }

        JSONObject publicAddress = fetchPublicAddress();
        if (publicAddress != null) list.put(publicAddress);
        return new JSONObject().put("addresses", list);
    }

    /** The public address in the same shape as the local ones: {"interface":"public","address":...,"type":...}, or null if it could not be read. */
    private static JSONObject fetchPublicAddress() throws JSONException {
        String text = fetchText(PUBLIC_IP_URL);
        if (text == null) return null;
        boolean ipv4 = IPV4.matcher(text).matches();
        boolean ipv6 = !ipv4 && text.indexOf(':') >= 0 && IPV6.matcher(text).matches();
        if (!ipv4 && !ipv6) return null;
        return new JSONObject().put("interface", "public").put("address", text).put("type", ipv4 ? "IPv4" : "IPv6");
    }

    /** The trimmed body of a small HTTPS response, or null on any failure. Never throws. */
    private static String fetchText(String url) {
        Request request = new Request.Builder().url(url).header("Accept", "text/plain").build();
        try (Response response = HTTP.newCall(request).execute()) {
            if (!response.isSuccessful() || response.body() == null) return null;
            BufferedSource source = response.body().source();
            source.request(64); // reads up to 64 bytes: an address is at most 45 characters, and a longer answer is not an address
            String text = source.buffer().readUtf8(Math.min(64, source.buffer().size())).trim();
            return text.isEmpty() ? null : text;
        } catch (Exception e) {
            Log.w(TAG, "Public IP lookup at " + url + " failed: " + e.getMessage());
            return null;
        }
    }
}
