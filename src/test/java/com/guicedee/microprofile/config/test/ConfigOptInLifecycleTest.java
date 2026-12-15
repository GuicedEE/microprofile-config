package com.guicedee.microprofile.config.test;

import com.guicedee.client.Environment;
import com.guicedee.microprofile.config.MicroProfileConfigContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.jar.*;
import static org.junit.jupiter.api.Assertions.*;

class ConfigOptInLifecycleTest {
    @TempDir
    Path temporary;

    @Test
    void modulePathConfigUsesSpiWithoutScanning() throws Exception {
        probe("spi", false);
    }

    @Test
    void classpathConfigUsesSpiWithoutScanning() throws Exception {
        probe("spi", true);
    }

    @Test
    void modulePathConfigPreservesScanDiscovery() throws Exception {
        probe("scan", false);
    }

    @Test
    void classpathScanRequiresANamedModule() throws Exception {
        probe("scan", true);
    }

    @Test
    void serviceFilesMatchModuleProviders() throws Exception {
        var module = MicroProfileConfigContext.class.getModule();
        for (var provider : module.getDescriptor().provides()) {
            try (var resource = module.getResourceAsStream("META-INF/services/" + provider.service())) {
                assertNotNull(resource, provider.service());
                var lines = new String(resource.readAllBytes(), StandardCharsets.UTF_8)
                        .lines()
                        .map(line -> line.split("#", 2)[0].trim())
                        .filter(line -> !line.isEmpty())
                        .toList();
                assertEquals(Set.copyOf(provider.providers()), Set.copyOf(lines), provider.service());
            }
        }
    }

    private void probe(String mode, boolean classpath) throws Exception {
        Files.createDirectories(temporary.resolve("config"));
        Files.writeString(
                temporary.resolve("config/application.properties"),
                "config.source.filesystem=filesystem\nconfig.source.precedence=filesystem\n");
        Files.createDirectories(temporary.resolve("base"));
        Files.writeString(
                temporary.resolve("base/application.properties"), "config_ordinal=300\nconfig.pair=base-high\n");
        Files.writeString(temporary.resolve("base/application-develop.properties"), "config.pair=profile-high\n");
        Files.createDirectories(temporary.resolve("orphan"));
        Files.writeString(
                temporary.resolve("orphan/application-develop.properties"),
                "config_ordinal=9999\nconfig.orphan=bad\nconfig.pair=orphan\n");
        try (var jar = new JarOutputStream(Files.newOutputStream(temporary.resolve("companion.jar")))) {
            for (var entry : Map.of(
                            "application.properties",
                            "config_ordinal=100\nconfig.pair=base-low\n",
                            "application-develop.properties",
                            "config.pair=profile-low\nconfig.jar.profile=jar-profile\n")
                    .entrySet()) {
                jar.putNextEntry(new JarEntry(entry.getKey()));
                jar.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                jar.closeEntry();
            }
        }
        Path output = Path.of("target/config-optin-" + mode + (classpath ? "-classpath" : "-modulepath") + ".log")
                .toAbsolutePath();
        var command = new ArrayList<String>();
        command.add(Path.of(Environment.getSystemPropertyOrEnvironment("java.home", null), "bin/java")
                .toString());
        ProbeCoverage.addAgent(command);
        command.add(classpath ? "-cp" : "--module-path");
        command.add(Environment.getSystemPropertyOrEnvironment("jdk.module.path", null));
        if (!classpath) command.addAll(List.of("--add-modules", "ALL-MODULE-PATH", "--module"));
        command.add((classpath ? "" : "com.guicedee.microprofile.config.test/") + ConfigOptInProbe.class.getName());
        command.add(mode);
        var builder = new ProcessBuilder(command)
                .directory(temporary.toFile())
                .redirectErrorStream(true)
                .redirectOutput(output.toFile());
        builder.environment()
                .keySet()
                .removeIf(key -> !Set.of("SYSTEMROOT", "WINDIR", "TEMP", "TMP").contains(key.toUpperCase(Locale.ROOT)));
        var process = builder.start();
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Probe timed out: " + output);
            String log = Files.readString(output);
            if (classpath && mode.equals("scan")) {
                assertNotEquals(0, process.exitValue(), "Unnamed classpath unexpectedly scanned");
                assertTrue(log.contains("Register a named application module"), log);
            } else {
                assertEquals(0, process.exitValue(), "Probe failed: " + output);
                assertTrue(log.contains("CONFIG_OPT_IN_OK " + mode));
                assertTrue(log.contains("CONFIG_RESET_OK " + mode), log);
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }
}
