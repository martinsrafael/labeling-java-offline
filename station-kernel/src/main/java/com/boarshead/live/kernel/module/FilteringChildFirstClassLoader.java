package com.boarshead.live.kernel.module;

import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

// The application class path is never consulted, so kernel libraries stay invisible to the module.
final class FilteringChildFirstClassLoader extends URLClassLoader {

    static {
        registerAsParallelCapable();
    }

    private static final List<String> JDK = List.of(
            "java.", "javax.", "jdk.", "sun.", "com.sun.", "org.w3c.", "org.xml.", "org.ietf.");
    private static final List<String> SHARED = List.of("com.boarshead.live.api.");
    private static final List<String> DENIED = List.of("com.boarshead.live.kernel.");

    private final ClassLoader platform = ClassLoader.getPlatformClassLoader();

    FilteringChildFirstClassLoader(String version, URL[] urls, ClassLoader kernel) {
        super("module-" + version, urls, kernel);
    }

    @Override
    protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
        synchronized (getClassLoadingLock(name)) {
            Class<?> c = findLoadedClass(name);
            if (c == null) {
                c = lookup(name);
            }
            if (resolve) {
                resolveClass(c);
            }
            return c;
        }
    }

    private Class<?> lookup(String name) throws ClassNotFoundException {
        if (matches(name, DENIED)) {
            throw new ClassNotFoundException(name + " is kernel-internal");
        }
        if (matches(name, SHARED)) {
            return getParent().loadClass(name);
        }
        if (matches(name, JDK)) {
            try {
                return platform.loadClass(name);
            } catch (ClassNotFoundException notInJdk) {
                return findClass(name);
            }
        }
        return findClass(name);
    }

    @Override
    public URL getResource(String name) {
        URL url = findResource(name);
        return url != null ? url : platform.getResource(name);
    }

    @Override
    public Enumeration<URL> getResources(String name) throws IOException {
        List<URL> all = new ArrayList<>(Collections.list(findResources(name)));
        all.addAll(Collections.list(platform.getResources(name)));
        return Collections.enumeration(all);
    }

    private static boolean matches(String name, List<String> prefixes) {
        for (String p : prefixes) {
            if (name.startsWith(p)) {
                return true;
            }
        }
        return false;
    }
}
