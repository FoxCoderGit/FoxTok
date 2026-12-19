package dev.foxtok.bootstrap;

/** ABI 2. Implementations live in verified runtime APKs, never in the TikTok classloader. */
public interface FeatureRuntime extends WindowRuntime {
    void install(FeatureHost host, String configuration) throws Exception;
    void updateConfiguration(String configuration);
    /** JSON setting descriptors for features actually supported by this core. */
    String getCatalog();
    /** Local model/framework tests; never sends test events to TikTok servers. */
    String runDiagnostics();
    /** Remove only hooks/resources owned by this runtime, including partial initialization. */
    void close();
}
