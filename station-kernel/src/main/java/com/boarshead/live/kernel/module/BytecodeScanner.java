package com.boarshead.live.kernel.module;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class BytecodeScanner {

    private static final Set<String> FORBIDDEN_CLASSES = Set.of(
            "java/sql/DriverManager", "java/net/Socket", "java/net/ServerSocket");
    private static final Set<String> FORBIDDEN_METHODS = Set.of(
            "java/lang/Thread.start", "java/lang/Thread.ofPlatform", "java/lang/Thread.ofVirtual",
            "java/lang/Thread.startVirtualThread", "java/lang/Runtime.addShutdownHook");

    private BytecodeScanner() {
    }

    public static List<String> scan(Path moduleDir) throws IOException {
        List<String> violations = new ArrayList<>();
        Path lib = moduleDir.resolve("lib");
        if (!Files.isDirectory(lib)) {
            return violations;
        }
        try (Stream<Path> jars = Files.list(lib)) {
            for (Path jar : jars.filter(BytecodeScanner::isModuleJar).sorted().toList()) {
                scanJar(jar, violations);
            }
        }
        return violations;
    }

    private static boolean isModuleJar(Path p) {
        String name = p.getFileName().toString();
        return name.startsWith("module-") && name.endsWith(".jar");
    }

    private static void scanJar(Path jar, List<String> violations) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().endsWith(".class")) {
                    continue;
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    violations.addAll(check(ClassFile.of().parse(in.readAllBytes())));
                }
            }
        }
    }

    private static Set<String> check(ClassModel cls) {
        String self = cls.thisClass().asInternalName();
        Set<String> found = new TreeSet<>();
        if (cls.superclass().map(s -> s.asInternalName().equals("java/lang/Thread")).orElse(false)) {
            found.add(self + ": extends java/lang/Thread");
        }
        for (PoolEntry entry : cls.constantPool()) {
            if (entry instanceof MemberRefEntry ref) {
                String member = ref.owner().asInternalName() + "." + ref.name().stringValue();
                if (FORBIDDEN_METHODS.contains(member)) {
                    found.add(self + ": calls " + member);
                }
            } else if (entry instanceof ClassEntry c && FORBIDDEN_CLASSES.contains(c.asInternalName())) {
                found.add(self + ": uses " + c.asInternalName());
            }
        }
        return found;
    }
}
