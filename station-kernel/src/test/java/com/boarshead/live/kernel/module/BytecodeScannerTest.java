package com.boarshead.live.kernel.module;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BytecodeScannerTest {

    @TempDir
    Path tmp;

    @Test
    void threadStart_isFlagged() throws Exception {
        Path dir = tmp.resolve("v1");
        TestModules.jar(tmp, dir.resolve("lib/module-v1.jar"), Map.of("t.Spawner", """
                package t;
                public class Spawner {
                    public void go(Runnable r) { new Thread(r).start(); }
                }
                """));

        List<String> violations = BytecodeScanner.scan(dir);

        assertEquals(1, violations.size(), violations.toString());
        assertTrue(violations.getFirst().contains("java/lang/Thread.start"), violations.toString());
        assertTrue(violations.getFirst().contains("t/Spawner"), violations.toString());
    }

    @Test
    void javaUtilOnly_isClean() throws Exception {
        Path dir = tmp.resolve("v1");
        TestModules.jar(tmp, dir.resolve("lib/module-v1.jar"), Map.of("t.Clean", """
                package t;
                import java.util.*;
                public class Clean {
                    public List<String> go() { List<String> l = new ArrayList<>(); l.add("a"); Collections.sort(l); return l; }
                }
                """));

        assertEquals(List.of(), BytecodeScanner.scan(dir));
    }

    @Test
    void socketsShutdownHooksAndDriverManager_areFlagged() throws Exception {
        Path dir = tmp.resolve("v1");
        TestModules.jar(tmp, dir.resolve("lib/module-v1.jar"), Map.of("t.Bad", """
                package t;
                public class Bad {
                    public void a() throws Exception { new java.net.Socket("x", 1).close(); }
                    public void b() throws Exception { new java.net.ServerSocket(1).close(); }
                    public void c() { Runtime.getRuntime().addShutdownHook(new Thread(() -> { })); }
                    public void d() throws Exception { java.sql.DriverManager.getConnection("jdbc:x"); }
                    public void e() { Thread.ofPlatform().unstarted(() -> { }); }
                }
                """));

        String all = String.join("\n", BytecodeScanner.scan(dir));

        assertTrue(all.contains("java/net/Socket"), all);
        assertTrue(all.contains("java/net/ServerSocket"), all);
        assertTrue(all.contains("java/lang/Runtime.addShutdownHook"), all);
        assertTrue(all.contains("java/sql/DriverManager"), all);
        assertTrue(all.contains("java/lang/Thread.ofPlatform"), all);
    }

    @Test
    void dependencyJars_areNotScanned() throws Exception {
        Path dir = tmp.resolve("v1");
        TestModules.jar(tmp, dir.resolve("lib/some-library.jar"), Map.of("lib.Pool", """
                package lib;
                public class Pool {
                    public void go(Runnable r) { new Thread(r).start(); }
                }
                """));

        assertEquals(List.of(), BytecodeScanner.scan(dir));
    }
}
