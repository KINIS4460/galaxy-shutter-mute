package com.shuttermute.app;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.provider.Settings;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Deque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.muntashirakon.adb.AdbStream;

public final class AdbHelper {
    public static final String TYPE_PAIRING = "_adb-tls-pairing._tcp";
    public static final String TYPE_CONNECT = "_adb-tls-connect._tcp";
    public static final String KEY = "csc_pref_camera_forced_shuttersound_key";
    private static final String HOST = "127.0.0.1";
    private static final String ADB_WIFI = "adb_wifi_enabled";
    private static final String SECURE_PERM = "android.permission.WRITE_SECURE_SETTINGS";

    public interface AdbTask<T> {
        T run(AdbManager m) throws Exception;
    }

    private AdbHelper() {
    }

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("app", Context.MODE_PRIVATE);
    }

    public static boolean isPaired(Context c) {
        return prefs(c).getBoolean("paired", false) || hasSecurePerm(c);
    }

    public static boolean hasSecurePerm(Context c) {
        return c.checkSelfPermission(SECURE_PERM) == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean isDevOptionsOn(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1;
    }

    public static boolean isOnWifi(Context c) {
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        Network n = cm.getActiveNetwork();
        NetworkCapabilities nc = n != null ? cm.getNetworkCapabilities(n) : null;
        return nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }

    private static int readGlobal(ContentResolver cr, String key) {
        try {
            return Settings.Global.getInt(cr, key, -1);
        } catch (Exception e) {
            return -1;
        }
    }

    public static String readValueDirect(Context c) {
        try {
            return Settings.System.getString(c.getContentResolver(), KEY);
        } catch (Exception e) {
            return null;
        }
    }

    public static String readValue(Context c) throws Exception {
        String v = readValueDirect(c);
        if (v != null) return v;
        return withAdb(c, m -> shellRaw(m, "settings get system " + KEY));
    }

    public static String setShutterMuted(Context c, boolean mute) throws Exception {
        return withAdb(c, m -> {
            shellRaw(m, "settings put system " + KEY + " " + (mute ? "0" : "1"));
            return shellRaw(m, "settings get system " + KEY);
        });
    }

    public static void pair(Context c, int port, String code) throws Exception {
        boolean ok = AdbManager.get(c).pair(HOST, port, code.trim());
        if (!ok) throw new Exception("코드가 맞지 않아요. 다시 입력해 주세요.");
    }

    public static synchronized <T> T withAdb(Context c, AdbTask<T> task) throws Exception {
        AdbManager m = AdbManager.get(c);
        ContentResolver cr = c.getContentResolver();
        boolean toggledWifi = false;
        int prevDev = -1;
        try {
            if (m.isConnected()) {
                try {
                    shellRaw(m, "echo ok");
                } catch (Exception e) {
                    try {
                        m.disconnect();
                    } catch (Exception ignored) {
                    }
                }
            }
            if (!m.isConnected()) {
                int wifiState = readGlobal(cr, ADB_WIFI);
                int port = discoverPort(c, TYPE_CONNECT, wifiState == 1 ? 8000 : 2500);
                if (port < 0 && wifiState != 1 && hasSecurePerm(c)) {
                    if (!isOnWifi(c)) throw new Exception("와이파이에 연결되어 있어야 해요.");
                    prevDev = Settings.Global.getInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0);
                    if (prevDev != 1) Settings.Global.putInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1);
                    Settings.Global.putInt(cr, ADB_WIFI, 1);
                    toggledWifi = true;
                    port = discoverPort(c, TYPE_CONNECT, 20000);
                }
                if (port < 0) {
                    if (toggledWifi) {
                        throw new Exception("무선 디버깅을 켜지 못했어요.\n이 와이파이에서 무선 디버깅을 ‘항상 허용’했는지 확인해 주세요.");
                    }
                    if (!isPaired(c)) throw new Exception("먼저 처음 설정(페어링)을 해주세요.");
                    throw new Exception("무선 디버깅이 꺼져 있어요.\n와이파이에 연결한 뒤 다시 시도해 주세요.");
                }
                boolean ok;
                try {
                    ok = m.connect(HOST, port);
                } catch (Exception e) {
                    ok = false;
                }
                if (!ok) {
                    prefs(c).edit().putBoolean("paired", false).apply();
                    throw new Exception("연결이 거부됐어요. 처음 설정(페어링)을 다시 해주세요.");
                }
                afterConnect(c, m);
            }
            return task.run(m);
        } finally {
            if (toggledWifi) {
                try {
                    m.disconnect();
                } catch (Exception ignored) {
                }
                try {
                    Settings.Global.putInt(cr, ADB_WIFI, 0);
                } catch (Exception ignored) {
                }
                if (prevDev == 0) {
                    try {
                        Settings.Global.putInt(cr, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
    }

    private static void afterConnect(Context c, AdbManager m) {
        prefs(c).edit().putBoolean("paired", true).apply();
        try {
            if (!hasSecurePerm(c)) {
                shellRaw(m, "pm grant " + c.getPackageName() + " " + SECURE_PERM);
            }
            shellRaw(m, "settings put global adb_allowed_connection_time 0");
        } catch (Exception ignored) {
        }
        GuardJobService.schedule(c);
    }

    private static String shellRaw(AdbManager m, String cmd) throws Exception {
        AdbStream stream = m.openStream("shell:" + cmd);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try {
            InputStream in = stream.openInputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
        } catch (IOException e) {
            String msg = e.getMessage();
            if (msg == null || !msg.toLowerCase().contains("closed")) throw e;
        } finally {
            try {
                stream.close();
            } catch (Exception ignored) {
            }
        }
        return bos.toString("UTF-8").trim();
    }

    public static int discoverPort(Context context, String type, long timeoutMs) throws InterruptedException {
        NsdManager nsd = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        WifiManager wifi = (WifiManager) context.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        WifiManager.MulticastLock lock = wifi.createMulticastLock("shuttermute");
        lock.setReferenceCounted(false);
        lock.acquire();
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger port = new AtomicInteger(-1);
        Deque<NsdServiceInfo> queue = new ArrayDeque<>();
        boolean[] resolving = {false};
        final Object guard = new Object();
        final Runnable[] next = new Runnable[1];
        NsdManager.DiscoveryListener discovery = new NsdManager.DiscoveryListener() {
            @Override
            public void onStartDiscoveryFailed(String t, int e) {
                done.countDown();
            }

            @Override
            public void onStopDiscoveryFailed(String t, int e) {
            }

            @Override
            public void onDiscoveryStarted(String t) {
            }

            @Override
            public void onDiscoveryStopped(String t) {
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {
            }

            @Override
            public void onServiceFound(NsdServiceInfo info) {
                synchronized (guard) {
                    queue.add(info);
                    if (!resolving[0]) next[0].run();
                }
            }
        };
        next[0] = () -> {
            NsdServiceInfo info = queue.poll();
            if (info == null) {
                resolving[0] = false;
                return;
            }
            resolving[0] = true;
            nsd.resolveService(info, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo i, int e) {
                    synchronized (guard) {
                        next[0].run();
                    }
                }

                @Override
                public void onServiceResolved(NsdServiceInfo i) {
                    if (isThisDevice(i.getHost())) {
                        port.set(i.getPort());
                        done.countDown();
                    }
                    synchronized (guard) {
                        next[0].run();
                    }
                }
            });
        };
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, discovery);
            done.await(timeoutMs, TimeUnit.MILLISECONDS);
        } finally {
            try {
                nsd.stopServiceDiscovery(discovery);
            } catch (Exception ignored) {
            }
            lock.release();
        }
        return port.get();
    }

    private static boolean isThisDevice(InetAddress host) {
        if (host == null) return false;
        if (host.isLoopbackAddress()) return true;
        try {
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress a : Collections.list(ni.getInetAddresses())) {
                    if (a.equals(host)) return true;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }
}
