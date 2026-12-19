package dev.foxtok.runtime;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import org.json.JSONException;
import org.json.JSONObject;

/** Process-local routing. Does not touch Android's network settings, credentials or TLS. */
final class ProxyRoute {
    private final CoreOptions.Policy policy;
    private final Function<String, String> text;
    private Method readConfig;
    private Selector selector;
    boolean installed;

    ProxyRoute(CoreOptions.Policy policy, Function<String, String> text) {
        this.policy = policy;
        this.text = text;
    }

    static final class Route {
        final Proxy proxy;
        final String rules;
        Route(boolean socks, String host, int port) {
            proxy = new Proxy(socks ? Proxy.Type.SOCKS : Proxy.Type.HTTP,
                    InetSocketAddress.createUnresolved(host, port));
            String endpoint = host + ":" + port;
            rules = socks ? "socks5://" + endpoint : "http=" + endpoint + ";https=" + endpoint;
        }
    }

    static Route parse(String type, String address) {
        if (!("http".equals(type) || "socks5".equals(type)) || address.length() > 259) return null;
        int colon = address.lastIndexOf(':');
        if (colon <= 0 || colon > 253) return null;
        String port = address.substring(colon + 1);
        if (!port.matches("[1-9][0-9]{0,4}") || Integer.parseInt(port) > 65535) return null;
        String host = address.substring(0, colon).toLowerCase(Locale.ROOT);
        String[] labels = host.split("\\.", -1);
        boolean numeric = host.matches("[0-9.]+");
        if (numeric && labels.length != 4) return null;
        for (String label : labels) {
            if (!label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")) return null;
            if (numeric && (!label.matches("0|[1-9][0-9]{0,2}") || Integer.parseInt(label) > 255))
                return null;
        }
        return new Route("socks5".equals(type), host, Integer.parseInt(port));
    }

    private Route selected() {
        return policy.enabled("proxy-enabled", false) ?
                parse(text.apply("proxy-type"), text.apply("proxy-address")) : null;
    }

    static final class Selector extends ProxySelector {
        final ProxySelector original;
        final Route route;
        Selector(ProxySelector original, Route route) {
            this.original = original;
            this.route = route;
        }
        @Override public List<Proxy> select(URI uri) {
            String host = uri.getHost();
            if (host != null && ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) &&
                    !host.equalsIgnoreCase("localhost") && !host.startsWith("127.") && !host.equals("[::1]"))
                return Collections.singletonList(route.proxy);
            return original == null ? Collections.singletonList(Proxy.NO_PROXY) : original.select(uri);
        }
        @Override public void connectFailed(URI uri, SocketAddress address, IOException error) {
            if (original != null && !route.proxy.address().equals(address))
                original.connectFailed(uri, address, error);
        }
    }

    void install(FeatureHost host, List<HookBridge.Handle> hooks) {
        int start = hooks.size();
        try {
            readConfig = configReader(host.getHostClassLoader().loadClass("X.0AM0"));
            if (!Modifier.isStatic(readConfig.getModifiers()) || readConfig.getReturnType() != String.class) return;
            hooks.add(host.getHooks().hook(readConfig, new HookBridge.Interceptor() {
                @Override public void after(HookBridge.Invocation call) {
                    if (call.getThrowable() != null) return;
                    Route current = selected();
                    if (current == null) return;
                    try {
                        String raw = (String) call.getResult();
                        JSONObject config = raw == null || raw.isEmpty() ? new JSONObject() : new JSONObject(raw);
                        call.returnWith(config.put("ttnet_proxy", current.rules).toString());
                    } catch (JSONException ignored) {
                        // An unfamiliar TTNet configuration must remain intact.
                    }
                }
            }));
            Route route = selected();
            if (route != null) {
                selector = new Selector(ProxySelector.getDefault(), route);
                ProxySelector.setDefault(selector);
            } else if (policy.enabled("proxy-enabled", false)) {
                new Handler(Looper.getMainLooper()).post(() -> {
                    try {
                        Toast.makeText(host.getContext(), "Прокси не применён. Нужен адрес вида example.org:8080.",
                                Toast.LENGTH_LONG).show();
                    } catch (RuntimeException ignored) {}
                });
            }
            installed = true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
            while (hooks.size() > start) hooks.remove(hooks.size() - 1).remove();
        }
    }

    void close() {
        try {
            if (selector != null && ProxySelector.getDefault() == selector)
                ProxySelector.setDefault(selector.original);
        } catch (SecurityException ignored) {}
    }

    private static Method configReader(Class<?> owner) throws NoSuchMethodException {
        return owner.getDeclaredMethod("LIZ", Context.class);
    }

    boolean check(Context context, boolean socks) throws Exception {
        Route route = selected();
        if (!installed || route == null) return false;
        String applied = new JSONObject((String) readConfig.invoke(null, context)).getString("ttnet_proxy");
        Selector test = new Selector(null, route);
        return applied.equals(socks ? "socks5://example.org:1080" : "http=example.org:1080;https=example.org:1080") &&
                test.select(URI.create("https://example.net/")).get(0).type() == (socks ? Proxy.Type.SOCKS : Proxy.Type.HTTP) &&
                test.select(URI.create("http://127.0.0.1/")).get(0) == Proxy.NO_PROXY &&
                parse("http", "bad@host:123") == null && parse("http", "a:5000;bad:99") == null &&
                parse("socks5", "example.org:65536") == null && parse("http", "127.0.0.1:8080") != null;
    }
}
