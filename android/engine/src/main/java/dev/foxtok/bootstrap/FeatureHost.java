package dev.foxtok.bootstrap;

import android.content.Context;

/** Stable parent-owned services; no analytics identifiers or server credentials. */
public interface FeatureHost {
    Context getContext();
    ClassLoader getHostClassLoader();
    HookBridge getHooks();
    /** Fixed diagnostic codes; raw arguments, URLs, and account information are forbidden. */
    void report(String featureId, String state, int installedHooks);
}
