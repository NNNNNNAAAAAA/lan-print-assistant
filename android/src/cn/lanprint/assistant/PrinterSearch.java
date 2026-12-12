package cn.lanprint.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Foreground-only DNS-SD. Resolve one advertised service at a time for Android 8–13. */
@SuppressWarnings("deprecation")
final class PrinterSearch {
    interface Listener {
        void changed();
        void networkChanged();
    }

    private static final String[] TYPES = {"_ipps._tcp","_ipp._tcp","_pdl-datastream._tcp","_printer._tcp"};
    private final Handler main = new Handler(Looper.getMainLooper());
    private final NsdManager nsd;
    private final ConnectivityManager network;
    private final SharedPreferences prefs;
    private final Listener listener;
    private final ExecutorService probes = Executors.newFixedThreadPool(3);
    private final Set<Network> connected = new HashSet<>();
    private final Set<String> seen = new HashSet<>();
    private final List<NsdManager.DiscoveryListener> active = new ArrayList<>();
    private final ArrayDeque<NsdServiceInfo> pending = new ArrayDeque<>();
    private final Map<String,Printer> found = new LinkedHashMap<>();
    private NsdManager.ResolveListener resolving;
    private volatile int generation;
    private int errors;
    private boolean foreground, running, registered;
    private String status = "等待连接局域网";
    private PrintOptions options;
    private final Runnable timeout = () -> stop(false);
    private final Runnable refresh = this::search;
    private final ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(Network n) { main.post(() -> update(n,true)); }
        @Override public void onLost(Network n) { main.post(() -> update(n,false)); }
    };

    PrinterSearch(Context context,SharedPreferences prefs,Listener listener) {
        this.nsd = context.getSystemService(NsdManager.class);
        this.network = context.getSystemService(ConnectivityManager.class);
        this.prefs = prefs;
        this.listener = listener;
    }

    void start() {
        foreground = true;
        if (!registered) {
            try {
                NetworkRequest request = new NetworkRequest.Builder()
                        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                        .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build();
                network.registerNetworkCallback(request,callback);
                registered = true;
            } catch (RuntimeException ignored) { }
        }
        main.removeCallbacks(refresh);
        main.postDelayed(refresh,350);
    }

    void pause() {
        foreground = false;
        main.removeCallbacks(refresh);
        stop(true);
    }

    void close() {
        pause();
        if (registered) try { network.unregisterNetworkCallback(callback); } catch (Exception ignored) { }
        registered = false;
        probes.shutdownNow();
    }

    private void update(Network n, boolean available) {
        if (!registered || (available ? !connected.add(n) : !connected.remove(n))) return;
        stop(true);
        found.clear();
        listener.networkChanged();
        main.removeCallbacks(refresh);
        if (foreground) main.postDelayed(refresh,450);
    }

    String status() { return status; }
    boolean scanning() { return running; }

    List<Printer> list() {
        Map<String,Printer> unique = new LinkedHashMap<>();
        for (Printer p : found.values()) {
            String id = Printer.IPPS.equals(p.protocol) && !p.usable() ? p.key()
                    : p.isIpp() ? (p.uuid.isEmpty() ? p.host : p.uuid) + "#" + p.path : p.key();
            Printer old = unique.get(id);
            if (old == null || (!old.usable() && p.usable()) ||
                    (p.usable() && Printer.IPPS.equals(p.protocol))) unique.put(id,p);
        }
        return new ArrayList<>(unique.values());
    }

    private void notifyList() {
        int n = list().size();
        if (running) status = "正在搜索局域网 · 已发现 " + n + " 项";
        else if (n > 0) status = "发现 " + n + " 项打印服务";
        else status = errors >= TYPES.length ? "系统搜索不可用，可手动添加" : "未找到设备，可刷新或手动添加";
        listener.changed();
    }

    void search() {
        if (!foreground) return;
        main.removeCallbacks(refresh);
        stop(true);
        found.clear(); seen.clear(); errors = 0;
        if (registered && connected.isEmpty()) {
            status = "请连接打印机所在的 Wi-Fi 或有线网络";
            listener.changed();
            return;
        }
        if (nsd == null) {
            status = "系统不支持搜索，可手动添加";
            listener.changed();
            return;
        }
        options = new PrintOptions(prefs);
        final int request = generation;
        running = true;
        notifyList();
        main.postDelayed(timeout,options.scanMs);
        for (String type : TYPES) {
            NsdManager.DiscoveryListener watcher = new NsdManager.DiscoveryListener() {
                @Override public void onDiscoveryStarted(String s) { }
                @Override public void onDiscoveryStopped(String s) { }
                @Override public void onStartDiscoveryFailed(String s, int error) {
                    main.post(() -> { if (request == generation) { active.remove(this); errors++; } });
                }
                @Override public void onStopDiscoveryFailed(String s, int error) { }
                @Override public void onServiceFound(NsdServiceInfo info) {
                    main.post(() -> {
                        if (request != generation || !running || seen.size() >= 64 || !seen.add(key(info))) return;
                        pending.add(info);
                        resolveNext(request);
                    });
                }
                @Override public void onServiceLost(NsdServiceInfo info) {
                    main.post(() -> {
                        if (request != generation || !running) return;
                        seen.remove(key(info)); found.remove(key(info)); notifyList();
                    });
                }
            };
            try {
                nsd.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,watcher);
                active.add(watcher);
            } catch (RuntimeException e) { errors++; }
        }
    }

    private static String key(NsdServiceInfo info) {
        return info.getServiceType().replace(".","") + "/" + info.getServiceName();
    }

    private void stop(boolean discard) {
        main.removeCallbacks(timeout);
        running = false;
        generation++;
        pending.clear();
        if (resolving != null && Build.VERSION.SDK_INT >= 34) {
            try { nsd.stopServiceResolution(resolving); } catch (RuntimeException ignored) { }
        }
        resolving = null;
        for (NsdManager.DiscoveryListener watcher : active) {
            try { nsd.stopServiceDiscovery(watcher); } catch (Exception ignored) { }
        }
        active.clear();
        if (!discard) found.replaceAll((id,p) -> p.isIpp() && p.note.startsWith("正在识别")
                ? new Printer(p.protocol,p.host,p.port,p.path,p.model,p.uuid,"",null,"识别超时，请重新搜索或用系统打印")
                : p);
        if (!discard) notifyList();
    }

    private void resolveNext(int request) {
        if (request != generation || resolving != null || pending.isEmpty()) return;
        NsdServiceInfo entry = pending.remove();
        String id = key(entry);
        resolving = new NsdManager.ResolveListener() {
            @Override public void onResolveFailed(NsdServiceInfo info, int error) {
                main.post(() -> {
                    if (request != generation || resolving != this) return;
                    resolving = null;
                    if (error == NsdManager.FAILURE_ALREADY_ACTIVE) {
                        pending.addLast(entry);
                        main.postDelayed(() -> resolveNext(request),400);
                    } else resolveNext(request);
                });
            }
            @Override public void onServiceResolved(NsdServiceInfo info) {
                main.post(() -> {
                    if (request != generation || resolving != this) return;
                    resolving = null;
                    if (seen.contains(id)) {
                        try { process(info,id,request); } catch (RuntimeException ignored) { }
                    }
                    resolveNext(request);
                });
            }
        };
        try { nsd.resolveService(entry,resolving); }
        catch (RuntimeException ignored) { resolving = null; main.post(() -> resolveNext(request)); }
    }

    static Printer advertised(String type, String model, String host, int port, Map<String,String> txt) {
        type = type.toLowerCase(Locale.ROOT);
        String label = txt.getOrDefault("ty",model);
        String path = txt.getOrDefault("rp","");
        String uuid = txt.getOrDefault("uuid","");
        if (type.contains("_ipp")) {
            path = path.isEmpty() ? "/ipp/print" : path.startsWith("/") ? path : "/" + path;
            return new Printer(type.contains("_ipps") ? Printer.IPPS : Printer.IPP,host,port,path,
                    label,uuid,"",null,"正在识别型号与打印能力…");
        }
        boolean lpd = type.contains("_printer");
        String[] formats = txt.getOrDefault("pdl","").toLowerCase(Locale.ROOT).split("\\s*,\\s*");
        String format = Printer.choose(Arrays.asList(formats),false);
        if (format.isEmpty() && label.toLowerCase(Locale.ROOT).matches(".*\\b(laserjet\\s*1320[nt]*|hp\\s*1320n)\\b.*"))
            format = Printer.PS;
        String note = format.isEmpty() ? "请核实打印语言，或使用系统打印" : "";
        if (lpd && path.isEmpty()) { path = "lp"; note = "未公布队列，请手动核对队列名"; }
        Map<String,List<String>> attrs = new LinkedHashMap<>();
        if ("f".equalsIgnoreCase(txt.get("duplex"))) attrs.put("duplex",Collections.singletonList("false"));
        return new Printer(lpd ? Printer.LPD : Printer.RAW,host,port,lpd ? path : "",label,uuid,format,attrs,note);
    }

    private void process(NsdServiceInfo info,String id,int request) {
        InetAddress address = info.getHost();
        if (Build.VERSION.SDK_INT >= 34) {
            for (InetAddress a : info.getHostAddresses()) if (a instanceof java.net.Inet4Address) { address = a; break; }
        }
        if (!local(address)) return;
        Map<String,String> txt = new LinkedHashMap<>();
        for (Map.Entry<String,byte[]> entry : info.getAttributes().entrySet()) {
            if (entry.getValue() != null)
                txt.put(entry.getKey().toLowerCase(Locale.ROOT),new String(entry.getValue(),StandardCharsets.UTF_8).trim());
        }
        Printer p = advertised(info.getServiceType(),info.getServiceName(),address.getHostAddress(),info.getPort(),txt);
        found.put(id,p); notifyList();
        if (!p.isIpp()) return;
        PrintOptions options = this.options;
        probes.execute(() -> {
            if (request != generation) return;
            Printer result;
            try { result = IppClient.identify(p,options); }
            catch (Exception e) {
                result = new Printer(p.protocol,p.host,p.port,p.path,p.model,p.uuid,"",null,
                        Printer.IPPS.equals(p.protocol) ? "无法验证加密连接，点“核对”检查地址和证书" : "无法读取 IPP 能力，可手动添加或用系统打印");
            }
            Printer answer = result;
            main.post(() -> {
                if (request == generation && found.get(id) == p) { found.put(id,answer); notifyList(); }
            });
        });
    }

    static boolean local(InetAddress address) {
        if (address == null || address.isAnyLocalAddress() || address.isMulticastAddress() || address.isLoopbackAddress()) return false;
        return address.isSiteLocalAddress() || address.isLinkLocalAddress() ||
                (address.getAddress().length == 16 && (address.getAddress()[0] & 0xfe) == 0xfc);
    }
}
