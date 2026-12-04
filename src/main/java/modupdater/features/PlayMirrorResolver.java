package modupdater.features;

import arc.func.Cons;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 镜像地址运行时解析工具。
 * 镜像服务即将迁移,play.mindustry.men 的 A 记录届时指向新服务器;
 * 镜像服务器只接受以 IP 作为 authority 的 HTTP 请求(不接受域名 Host 头,会被拦截页拒绝),
 * 所以客户端必须自己解析域名取 IPv4、把 IP 填充进 URL 后再请求。
 * 解析在后台守护线程异步执行并带 TTL 缓存,避免阻塞主线程;解析失败时回退原 URL。
 */
public final class PlayMirrorResolver{
    private static final String mirrorHost = "play.mindustry.men";
    private static final long cacheTtlMs = 5L * 60L * 1000L;

    private static volatile String cachedIp;
    private static volatile long cachedAtMs;
    private static final AtomicBoolean refreshing = new AtomicBoolean(false);

    private PlayMirrorResolver(){
    }

    /** 异步解析 URL 中的 play.mindustry.men 为 IPv4 并回调结果,不阻塞调用线程。 */
    public static void resolveHostAsync(String url, Cons<String> callback){
        if(callback == null) return;
        if(!isMirrorUrl(url)){
            callback.get(url);
            return;
        }

        String freshIp = getFreshCachedIp();
        if(freshIp != null){
            callback.get(replaceHost(url, freshIp));
            return;
        }

        Thread worker = new Thread(() -> {
            String ip = resolveAndCacheIpv4();
            callback.get(ip != null ? replaceHost(url, ip) : url);
        }, "modupdater-dns-resolver");
        worker.setDaemon(true);
        worker.start();
    }

    /**
     * 非阻塞获取解析后的 URL:命中 TTL 缓存时立即替换 host,否则触发后台异步刷新并返回缓存/原 URL。
     */
    public static String resolveHost(String url){
        if(!isMirrorUrl(url)) return url;

        String freshIp = getFreshCachedIp();
        if(freshIp != null){
            return replaceHost(url, freshIp);
        }

        triggerBackgroundRefresh();
        String staleIp = cachedIp;
        return staleIp != null ? replaceHost(url, staleIp) : url;
    }

    private static String getFreshCachedIp(){
        String ip = cachedIp;
        if(ip == null || ip.isEmpty()) return null;
        if(System.currentTimeMillis() - cachedAtMs > cacheTtlMs) return null;
        return ip;
    }

    private static void triggerBackgroundRefresh(){
        if(!refreshing.compareAndSet(false, true)) return;
        Thread worker = new Thread(() -> {
            try{
                resolveAndCacheIpv4();
            }finally{
                refreshing.set(false);
            }
        }, "modupdater-dns-refresh");
        worker.setDaemon(true);
        worker.start();
    }

    private static String resolveAndCacheIpv4(){
        String ip = resolveIpv4();
        if(ip != null && !ip.isEmpty()){
            cachedIp = ip;
            cachedAtMs = System.currentTimeMillis();
            return ip;
        }
        return cachedIp;
    }

    private static boolean isMirrorUrl(String url){
        if(url == null || url.isEmpty()) return false;
        try{
            URI uri = new URI(url);
            return uri.getHost() != null && uri.getHost().equalsIgnoreCase(mirrorHost);
        }catch(Throwable ignored){
            return false;
        }
    }

    private static String replaceHost(String url, String ip){
        if(ip == null || ip.isEmpty()) return url;
        try{
            URI uri = new URI(url);
            if(uri.getHost() == null || !uri.getHost().equalsIgnoreCase(mirrorHost)) return url;
            return new URI(uri.getScheme(), uri.getUserInfo(), ip, uri.getPort(), uri.getPath(), uri.getQuery(), uri.getFragment()).toString();
        }catch(Throwable t){
            return url;
        }
    }

    /** 在后台线程执行 DNS 解析;取第一个 IPv4,拿不到返回 null。 */
    private static String resolveIpv4(){
        try{
            for(InetAddress address : InetAddress.getAllByName(mirrorHost)){
                if(address instanceof Inet4Address) return address.getHostAddress();
            }
        }catch(Throwable ignored){
        }
        return null;
    }
}
