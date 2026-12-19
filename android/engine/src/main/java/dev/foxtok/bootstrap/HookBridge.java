package dev.foxtok.bootstrap;

import java.lang.reflect.Method;

/** Runtime-facing hook API without linking the executable module to an Xposed implementation. */
public interface HookBridge {
    interface Handle { void remove(); }
    interface Invocation {
        Method getMethod();
        Object getReceiver();
        Object[] getArguments();
        Object getResult();
        Throwable getThrowable();
        void returnWith(Object result);
    }
    interface Interceptor {
        default void before(Invocation invocation) throws Throwable {}
        default void after(Invocation invocation) throws Throwable {}
    }
    Handle hook(Method method, Interceptor interceptor);
}
