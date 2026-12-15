package com.guicedee.microprofile.config.test;

import com.guicedee.microprofile.config.ConfigPropertiesValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigPropertiesValidatorTest {
    @TempDir
    Path tempDirectory;

    @Test
    void reportsMalformedUnicodeEscapeWithLocation() throws IOException {
        Path properties = tempDirectory.resolve("malformed.properties");
        Files.writeString(properties, "valid=true\nbase.dir=C:\\users\\dev\n", StandardCharsets.ISO_8859_1);

        Optional<String> problem =
                ConfigPropertiesValidator.describeProblem(properties.toUri().toURL());

        assertTrue(problem.isPresent());
        assertTrue(problem.get().contains(properties.toUri().toURL().toString()));
        assertTrue(problem.get().contains("line 2, column 12"));
        assertTrue(problem.get().contains("invalid \\uXXXX escape"));
    }


    @Test
    void neverEchoesTheMalformedValue() throws IOException {
        Path properties = tempDirectory.resolve("secret.properties");
        Files.writeString(
                properties,
                "db.password=FAKE-PASSWORD-ONE\\uZZ\nplain=ok\nwrapped=FAKE-FIRST\\\nFAKE-SECOND\\uZZ\n",
                StandardCharsets.ISO_8859_1);

        Optional<String> problem =
                ConfigPropertiesValidator.describeProblem(properties.toUri().toURL());

        assertTrue(problem.isPresent());
        assertTrue(problem.get().contains("line 1, column 30"), problem.get());
        assertTrue(problem.get().contains("db.password = <value hidden>"), problem.get());
        assertFalse(problem.get().contains("FAKE-"), problem.get());

        Files.writeString(properties, "wrapped=FAKE-FIRST\\\nFAKE-SECOND\\uZZ\n", StandardCharsets.ISO_8859_1);
        problem = ConfigPropertiesValidator.describeProblem(properties.toUri().toURL());
        assertTrue(problem.isPresent());
        assertTrue(problem.get().contains("line 2"), problem.get());
        assertFalse(problem.get().contains("FAKE-"), problem.get());
    }

    @Test
    void showsAKeyThatItselfIsMalformed() throws IOException {
        Path properties = tempDirectory.resolve("key.properties");
        Files.writeString(properties, "bad\\uZZkey=value-is-hidden\n", StandardCharsets.ISO_8859_1);

        Optional<String> problem =
                ConfigPropertiesValidator.describeProblem(properties.toUri().toURL());

        assertTrue(problem.isPresent());
        assertTrue(problem.get().contains("invalid \\uXXXX escape in the key"), problem.get());
        assertFalse(problem.get().contains("value-is-hidden"), problem.get());
    }

    @Test
    void acceptsEscapedWindowsPath() throws IOException {
        Path properties = tempDirectory.resolve("valid.properties");
        Files.writeString(properties, "base.dir=C:\\\\users\\\\dev\n", StandardCharsets.ISO_8859_1);

        assertTrue(ConfigPropertiesValidator.describeProblem(properties.toUri().toURL())
                .isEmpty());
    }

    @Test
    void skipsCommentEscapesAndLocatesMalformedContinuation() throws IOException {
        Path properties = tempDirectory.resolve("continued.properties");
        Files.writeString(properties, "# ignored \\uZZ\r\n"
                + "valid=\\u0041\\\\\r\n"
                + "wrapped=first\\\r\n"
                + "  #continued \\uZZ\r\n", StandardCharsets.ISO_8859_1);

        String problem = ConfigPropertiesValidator.describeProblem(properties.toUri().toURL()).orElseThrow();
        assertTrue(problem.contains("line 4, column 14"), problem);
        assertTrue(problem.contains("<continuation of the previous value> = <value hidden>"), problem);
        assertFalse(problem.contains("#continued"), problem);
    }

    @Test
    void validatesDistinctResourcesInDiscoveryOrderWithoutHashingUrls() throws IOException {
        String resource = "validator-discovery-test.properties";
        URLStreamHandler handler = new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL url) {
                return new URLConnection(url) {
                    @Override
                    public void connect() {
                        connected = true;
                    }

                    @Override
                    public InputStream getInputStream() {
                        return new ByteArrayInputStream("property=\\uZZ".getBytes(StandardCharsets.ISO_8859_1));
                    }
                };
            }

            @Override
            protected int hashCode(URL url) {
                throw new AssertionError("Resource discovery hashed a URL");
            }
        };
        URL first = URL.of(URI.create("fixture://one/" + resource), handler);
        URL second = URL.of(URI.create("fixture://two/" + resource), handler);
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        thread.setContextClassLoader(new ClassLoader(original) {
            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                return resource.equals(name)
                        ? Collections.enumeration(List.of(second, first, second))
                        : super.getResources(name);
            }
        });
        try {
            List<String> problems = ConfigPropertiesValidator.validate(resource);
            assertEquals(2, problems.size());
            assertTrue(problems.get(0).startsWith(second.toExternalForm()), problems::toString);
            assertTrue(problems.get(1).startsWith(first.toExternalForm()), problems::toString);
        } finally {
            thread.setContextClassLoader(original);
        }
    }

    @Test
    void standaloneValidatorWritesResultsToStdoutAndFailsOnMalformedInput() throws Exception {
        Files.writeString(tempDirectory.resolve("valid.properties"), "property=valid\n");
        Files.writeString(tempDirectory.resolve("invalid.properties"), "property=\\uZZ\n");
        Path stdout = tempDirectory.resolve("stdout.txt");
        Path stderr = tempDirectory.resolve("stderr.txt");
        String validatorClasses = Path.of(ConfigPropertiesValidator.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI()).toString();
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        ProbeCoverage.addAgent(command);
        command.addAll(List.of(
                "-cp", validatorClasses + java.io.File.pathSeparator + tempDirectory,
                ConfigPropertiesValidator.class.getName(), "valid.properties", "invalid.properties"));
        var process = new ProcessBuilder(command)
                .redirectOutput(stdout.toFile())
                .redirectError(stderr.toFile())
                .start();
        try {
            assertTrue(process.waitFor(20, TimeUnit.SECONDS), "Standalone validator timed out");
            String output = Files.readString(stdout, StandardCharsets.ISO_8859_1);
            assertEquals(1, process.exitValue(), () -> output + System.lineSeparator() + stderr);
            assertTrue(output.contains("Scanning 1 occurrence(s) of valid.properties"), output);
            assertTrue(output.contains("[ ok] "), output);
            assertTrue(output.contains("Scanning 1 occurrence(s) of invalid.properties"), output);
            assertTrue(output.contains("[BAD] "), output);
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    @Test
    void reportsUtf16ByteOrderMark() throws IOException {
        Path properties = tempDirectory.resolve("utf16.properties");
        Files.write(properties, "test=value\n".getBytes(StandardCharsets.UTF_16));

        Optional<String> problem =
                ConfigPropertiesValidator.describeProblem(properties.toUri().toURL());

        assertTrue(problem.isPresent());
        assertTrue(problem.get().contains("UTF-16 byte order mark"));
    }
}
