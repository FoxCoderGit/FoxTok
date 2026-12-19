# Entry point is discovered by LSPatch from assets/xposed_init.
-keep class dev.foxtok.hook.FoxTokModule { *; }
# These names and signatures form the stable parent/child classloader ABI.
-keep class dev.foxtok.bootstrap.** { *; }
-keep class dev.foxtok.runtime.** { *; }
-repackageclasses dev.foxtok.internal
