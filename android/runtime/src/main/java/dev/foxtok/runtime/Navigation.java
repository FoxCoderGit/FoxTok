package dev.foxtok.runtime;

import dev.foxtok.bootstrap.FeatureHost;
import dev.foxtok.bootstrap.HookBridge;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 48.1.3 serves both protocol lists and the corresponding tab nodes. Never edit its caches. */
final class Navigation {
    private final CoreOptions.Policy policy;
    private Method top, bottom, node;
    private ClassLoader loader;
    boolean installed;

    Navigation(CoreOptions.Policy policy) { this.policy = policy; }

    private Method method(String owner, String name, Class<?> result) throws ReflectiveOperationException {
        Method m = loader.loadClass(owner).getDeclaredMethod(name);
        if (m.getReturnType() != result || Modifier.isStatic(m.getModifiers()) ||
                !Modifier.isPublic(m.getModifiers())) throw new NoSuchMethodException(name);
        return m;
    }

    void install(FeatureHost host, List<HookBridge.Handle> hooks) {
        int start = hooks.size();
        loader = host.getHostClassLoader();
        try {
            String base = "com.bytedance.tiktok.homepage.mainfragment.";
            top = method(base + "TopTabProtocol", "getTag", String.class);
            bottom = method(base + "BottomTabProtocol", "getTag", String.class);
            node = method("X.04DP", "tag", String.class);
            attach(host, hooks, "U7", true, top);
            attach(host, hooks, "eB", false, bottom);
            attach(host, hooks, "BK2", true, node);
            attach(host, hooks, "mp1", false, node);
            installed = true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            while (hooks.size() > start) hooks.remove(hooks.size() - 1).remove();
        }
    }

    private void attach(FeatureHost host, List<HookBridge.Handle> hooks, String name, boolean upper, Method tag)
            throws ReflectiveOperationException {
        Method list = method("com.ss.android.ugc.aweme.main.assems.tabs.TabAbilityAssem", name, List.class);
        hooks.add(host.getHooks().hook(list, new HookBridge.Interceptor() {
            @Override public void after(HookBridge.Invocation call) {
                if (call.getThrowable() != null || !(call.getResult() instanceof List<?> original)) return;
                try {
                    List<?> result = filter(original, upper, tag);
                    if (result != original) call.returnWith(result);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // An unexpected model must leave the entire navigation surface intact.
                }
            }
        }));
    }

    private boolean on(String id) { return policy.enabled("nav-" + id, false); }

    private boolean hide(String tag, boolean upper) {
        return switch (tag) {
            case "Shop", "SHOP_MALL", "GoDeals" -> on("shop");
            case "FRIENDS_FEED", "FRIENDS_TAB" -> on("friends");
            case "Live" -> on("live");
            case "Following" -> upper && on("following");
            case "Nearby" -> upper && on("nearby");
            case "Stem" -> upper && on("stem");
            case "PUBLISH" -> !upper && on("publish");
            case "NOTIFICATION" -> !upper && on("inbox");
            default -> false;
        };
    }

    private List<?> filter(List<?> original, boolean upper, Method accessor) throws ReflectiveOperationException {
        if (original.size() < 2 || original.size() > 48 || !(on("shop") || on("friends") || on("live") ||
                (upper ? on("following") || on("nearby") || on("stem") : on("publish") || on("inbox"))))
            return original;
        Object[] snapshot = original.toArray();
        List<Object> kept = new ArrayList<>(snapshot.length);
        boolean home = false, profile = false;
        for (Object entry : snapshot) {
            if (!accessor.getDeclaringClass().isInstance(entry)) return original;
            String tag = (String) accessor.invoke(entry);
            if (tag == null || tag.isEmpty()) return original;
            if ((upper ? "For You" : "HOME").equals(tag)) home = true;
            if ("USER".equals(tag)) profile = true;
            if (!hide(tag, upper)) kept.add(entry);
        }
        if (!home || (!upper && !profile) || kept.size() == snapshot.length) return original;
        return new CopyOnWriteArrayList<>(kept);
    }

    private Object protocol(String name) throws ReflectiveOperationException {
        return loader.loadClass("com.ss.android.ugc.aweme." + name).getConstructor().newInstance();
    }

    boolean checkTop(boolean enabled) throws ReflectiveOperationException {
        if (!installed) return false;
        Object main = protocol("feed.ui.foryoutab.ForYouTabProtocol");
        Object shop = protocol("ecommerce.mall.ShopTopTabProtocol");
        Object follow = protocol("feed.ui.FollowTabProtocol");
        Object stem = protocol("stemfeed.ui.tab.StemTabProtocol");
        List<?> list = Arrays.asList(follow, main, shop, stem);
        List<?> result = filter(list, true, top);
        List<?> incomplete = Arrays.asList(shop, stem);
        return filter(incomplete, true, top) == incomplete && list.get(2) == shop && list.size() == 4 &&
                (enabled ? result.size() == 2 && result.get(0) == follow && result.get(1) == main : result == list);
    }

    boolean checkBottom() throws ReflectiveOperationException {
        if (!installed) return false;
        String shop = (String) bottom.invoke(protocol("ecommerce.mall.ShopBottomTabProtocol"));
        return hide(shop, false) && hide("NOTIFICATION", false) && hide("PUBLISH", false) &&
                !hide("HOME", false) && !hide("USER", false) && !hide("future-tab", false) &&
                !hide("FRIENDS_TAB", false);
    }
}
