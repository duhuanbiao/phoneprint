package com.phoneprint.app.print;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 打印机发现：mDNS（_ipp._tcp / _ipps._tcp）为主，当前网段 631 端口探测为辅。
 * 两条路径结果去重后回调。
 */
public class Discovery {

    public interface Listener {
        void onPrinter(Printer printer, boolean resolved);

        void onStatus(String message, int percent);

        void onFinished();
    }

    private final Context context;
    private final Set<String> seen = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());
    private final Queue<NsdServiceInfo> resolveQueue = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean resolving = new AtomicBoolean(false);
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final List<NsdManager.DiscoveryListener> listeners = new ArrayList<>();
    private NsdManager nsdManager;
    private ExecutorService pool;
    private WifiManager.MulticastLock multicastLock;

    public Discovery(Context context) {
        this.context = context.getApplicationContext();
    }

    public void start(final Listener listener) {
        stopped.set(false);
        pool = Executors.newFixedThreadPool(24);
        nsdManager = (NsdManager) context.getSystemService(Context.NSD_SERVICE);
        try {
            WifiManager wifi = (WifiManager) context.getApplicationContext()
                    .getSystemService(Context.WIFI_SERVICE);
            if (wifi != null) {
                multicastLock = wifi.createMulticastLock("phoneprint");
                multicastLock.setReferenceCounted(false);
                multicastLock.acquire();
            }
        } catch (Exception ignored) {
        }

        startMdns("_ipp._tcp.", listener);
        startMdns("_ipps._tcp.", listener);

        pool.execute(() -> scanSubnet(listener));
    }

    private void startMdns(final String type, final Listener listener) {
        if (nsdManager == null) return;
        NsdManager.DiscoveryListener dl = new NsdManager.DiscoveryListener() {
            @Override
            public void onDiscoveryStarted(String serviceType) {
                listener.onStatus("正在搜索 " + type + " 打印机…", 5);
            }

            @Override
            public void onServiceFound(NsdServiceInfo info) {
                if (stopped.get()) return;
                resolveQueue.add(info);
                pumpResolve(listener);
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {
            }

            @Override
            public void onDiscoveryStopped(String serviceType) {
            }

            @Override
            public void onStartDiscoveryFailed(String serviceType, int errorCode) {
            }

            @Override
            public void onStopDiscoveryFailed(String serviceType, int errorCode) {
            }
        };
        listeners.add(dl);
        try {
            nsdManager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, dl);
        } catch (Exception ignored) {
        }
    }

    private void pumpResolve(final Listener listener) {
        if (!resolving.compareAndSet(false, true)) return;
        final NsdServiceInfo info = resolveQueue.poll();
        if (info == null) {
            resolving.set(false);
            return;
        }
        try {
            nsdManager.resolveService(info, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
                    resolving.set(false);
                    pumpResolve(listener);
                }

                @Override
                public void onServiceResolved(NsdServiceInfo serviceInfo) {
                    resolving.set(false);
                    handleResolved(serviceInfo, listener);
                    pumpResolve(listener);
                }
            });
        } catch (Exception e) {
            resolving.set(false);
        }
    }

    private void handleResolved(NsdServiceInfo info, Listener listener) {
        if (stopped.get()) return;
        InetAddress address = info.getHost();
        if (address == null) return;
        String host = address.getHostAddress();
        if (host == null) return;
        int port = info.getPort() > 0 ? info.getPort() : 631;
        boolean tls = info.getServiceType() != null && info.getServiceType().contains("_ipps");
        String key = Printer.key(host, port);
        if (!seen.add(key)) return;

        Printer printer = new Printer();
        printer.host = host;
        printer.port = port;
        printer.tls = tls;
        printer.path = "/ipp/print";
        printer.id = key;
        printer.discovered = true;
        printer.name = info.getServiceName();
        printer.online = true;

        Map<String, byte[]> txt = info.getAttributes();
        if (txt != null) {
            String ty = str(txt.get("ty"));
            String note = str(txt.get("note"));
            String rp = str(txt.get("rp"));
            if (!ty.isEmpty()) printer.model = ty;
            if (!note.isEmpty()) printer.location = note;
            if (!rp.isEmpty()) printer.path = rp.startsWith("/") ? rp : "/" + rp;
            String air = str(txt.get("air"));
            if (!air.isEmpty() && printer.model.isEmpty()) printer.model = air;
        }

        listener.onPrinter(printer, false);
        // 补充真实型号、状态与能力
        pool.execute(() -> {
            if (stopped.get()) return;
            IppClient client = new IppClient(printer, 3500, 6000);
            IppClient.Result r = client.getPrinterAttributes();
            if (stopped.get()) return;
            if (r.ok) {
                IppClient.enrich(printer, r);
                printer.online = true;
            } else {
                printer.online = false;
                printer.stateText = "无法读取状态";
            }
            listener.onPrinter(printer, true);
        });
    }

    private static String str(byte[] value) {
        if (value == null) return "";
        try {
            return new String(value, "UTF-8").trim();
        } catch (Exception e) {
            return "";
        }
    }

    // ---------------- 网段扫描 ----------------

    private void scanSubnet(final Listener listener) {
        String local = localIpv4();
        if (local == null) {
            listener.onStatus("未连接 Wi-Fi，无法搜索网络打印机", 100);
            finish(listener);
            return;
        }
        int dot = local.lastIndexOf('.');
        if (dot <= 0) {
            finish(listener);
            return;
        }
        final String prefix = local.substring(0, dot + 1);
        listener.onStatus("正在扫描网段 " + prefix + "0/24…", 8);

        final int total = 254;
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(total);
        for (int i = 1; i <= 254; i++) {
            final String host = prefix + i;
            pool.execute(() -> {
                try {
                    if (stopped.get()) return;
                    if (!host.equals(local) && portOpen(host, 631, 320)) {
                        Printer p = IppClient.probe(host, 631, false);
                        if (p != null && !stopped.get()) {
                            String key = Printer.key(p.host, p.port);
                            if (seen.add(key)) {
                                p.id = key;
                                p.discovered = true;
                                p.online = true;
                                listener.onPrinter(p, true);
                            }
                        }
                    }
                } finally {
                    latch.countDown();
                    int n = total - (int) latch.getCount();
                    if (n % 20 == 0) {
                        listener.onStatus("已扫描 " + n + " / " + total + " 个地址…", 8 + n * 80 / total);
                    }
                }
            });
        }
        pool.execute(() -> {
            try {
                latch.await(45, java.util.concurrent.TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
            }
            finish(listener);
        });
    }

    private void finish(Listener listener) {
        if (stopped.compareAndSet(false, true)) {
            listener.onStatus("搜索完成", 100);
            listener.onFinished();
        }
    }

    private static boolean portOpen(String host, int port, int timeoutMs) {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try {
                socket.close();
            } catch (Exception ignored) {
            }
        }
    }

    public static String localIpv4() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                String name = nif.getName() == null ? "" : nif.getName();
                if (name.startsWith("rmnet") || name.startsWith("tun") || name.startsWith("ppp")) continue;
                Enumeration<InetAddress> addresses = nif.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        String host = address.getHostAddress();
                        if (host != null && !host.startsWith("169.254")) return host;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    public void stop() {
        stopped.set(true);
        for (NsdManager.DiscoveryListener dl : listeners) {
            try {
                nsdManager.stopServiceDiscovery(dl);
            } catch (Exception ignored) {
            }
        }
        listeners.clear();
        if (pool != null) pool.shutdownNow();
        if (multicastLock != null && multicastLock.isHeld()) {
            try {
                multicastLock.release();
            } catch (Exception ignored) {
            }
        }
    }
}
