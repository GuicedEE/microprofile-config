package com.guicedee.microprofile.config.test;

import com.guicedee.client.Environment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Drives {@link ConfigRestartProbe}: configuration cycles A, B and A again with different sources, profiles,
 * precedence and removed properties, a failed startup, class loader reclamation and custom resolvers.
 *
 * <p>Raw class-path scanning needs a named application module, so that row is covered (as an expected
 * refusal) by {@link ConfigOptInLifecycleTest} and is not repeated here.
 */
class ConfigRestartLifecycleTest {
    @TempDir
    Path temporary;

    @Test
    void modulePathSpiRestartsWithFreshConfiguration() throws Exception {
        probe("spi", false);
    }

    @Test
    void classpathSpiRestartsWithFreshConfiguration() throws Exception {
        probe("spi", true);
    }

    @Test
    void modulePathScanRestartsWithFreshConfigurationAndSwitchesToSpi() throws Exception {
        probe("scan", false);
    }

    private void probe(String mode, boolean classpath) throws Exception {
        Path output = Path.of("target/config-restart-" + mode + (classpath ? "-classpath" : "-modulepath") + ".log")
                .toAbsolutePath();
        Files.createDirectories(output.getParent());
        var command = new ArrayList<String>();
        command.add(Path.of(Environment.getSystemPropertyOrEnvironment("java.home", null), "bin/java").toString());
        ProbeCoverage.addAgent(command);
        // Most verbose logging: the credential assertions below must hold at trace level too.
        command.add("-Dguicedee.trace=true");
        command.add("-Dguicedee.debug=true");
        // Lets the probe tell a Vert.x-owned class loader retention from a Config-owned one.
        if (!classpath)
            command.addAll(List.of(
                    "--add-opens", "com.guicedee.vertx/com.guicedee.vertx.spi=com.guicedee.microprofile.config.test"));
        command.add(classpath ? "-cp" : "--module-path");
        command.add(path());
        if (!classpath) command.addAll(List.of("--add-modules", "ALL-MODULE-PATH", "--module"));
        command.add((classpath ? "" : "com.guicedee.microprofile.config.test/") + ConfigRestartProbe.class.getName());
        command.add(mode);
        command.add(classpath ? "classpath" : "modulepath");
        var builder = new ProcessBuilder(command)
                .directory(temporary.toFile())
                .redirectErrorStream(true)
                .redirectOutput(output.toFile());
        builder.environment()
                .keySet()
                .removeIf(key -> !Set.of("SYSTEMROOT", "WINDIR", "TEMP", "TMP").contains(key.toUpperCase(Locale.ROOT)));
        var process = builder.start();
        try {
            assertTrue(process.waitFor(90, TimeUnit.SECONDS), "Probe timed out: " + output);
            String log = Files.readString(output);
            assertEquals(0, process.exitValue(), "Probe failed: " + output + "\n" + tail(log));
            assertTrue(log.contains("CONFIG_RESTART_OK " + mode), log);
            assertFalse(log.contains("FAKE-"), "A fake credential reached the process output: " + output);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
                process.waitFor(5, TimeUnit.SECONDS);
            }
        }
    }

    /**
     * The module path of this test run. With {@code -Dpackaged.jar=target/config-2.7.0-SNAPSHOT.jar} the
     * packaged artifact replaces {@code target/classes}, so the same probe checks the JAR's descriptor and
     * {@code META-INF/services} instead of the build directory.
     */
    private static String path() {
        String path = Environment.getSystemPropertyOrEnvironment("jdk.module.path", null);
        String packaged = System.getProperty("packaged.jar");
        if (packaged == null) return path;
        var entries = new ArrayList<>(List.of(path.split(java.io.File.pathSeparator)));
        boolean[] replaced = {false};
        entries.replaceAll(entry -> {
            if (!entry.replace('\\', '/').endsWith("/target/classes")) return entry;
            replaced[0] = true;
            return Path.of(packaged).toAbsolutePath().toString();
        });
        assertTrue(replaced[0], "No target/classes entry to replace: " + path);
        return String.join(java.io.File.pathSeparator, entries);
    }

    private static String tail(String log) {
        return log.length() > 6000 ? log.substring(log.length() - 6000) : log;
    }
}
