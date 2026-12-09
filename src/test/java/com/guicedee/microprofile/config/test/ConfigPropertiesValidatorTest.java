package com.guicedee.microprofile.config.test;

import com.guicedee.microprofile.config.ConfigPropertiesValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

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
    void reportsUtf16ByteOrderMark() throws IOException {
        Path properties = tempDirectory.resolve("utf16.properties");
        Files.write(properties, "test=value\n".getBytes(StandardCharsets.UTF_16));

        Optional<String> problem =
                ConfigPropertiesValidator.describeProblem(properties.toUri().toURL());

        assertTrue(problem.isPresent());
        assertTrue(problem.get().contains("UTF-16 byte order mark"));
    }
}
