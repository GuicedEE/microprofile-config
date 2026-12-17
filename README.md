# Guiced MicroProfile Config

[![Build](https://github.com/GuicedEE/microprofile-config/actions/workflows/build.yml/badge.svg)](https://github.com/GuicedEE/Guiced-MicroProfileConfig/actions/workflows/build.yml)
[![Maven Central](https://img.shields.io/maven-central/v/com.guicedee/config)](https://central.sonatype.com/artifact/com.guicedee/config)
[![License](https://img.shields.io/badge/License-Apache%202.0-blue)](https://www.apache.org/licenses/LICENSE-2.0)

![Java 25+](https://img.shields.io/badge/Java-25%2B-green)
![Guice 7](https://img.shields.io/badge/Guice-7%2B-green)
![Vert.X 5](https://img.shields.io/badge/Vert.x-5%2B-green)

MicroProfile Config implementation for [Guiced](https://github.com/GuicedEE) applications using **SmallRye Config** and **Google Guice**.
Inject configuration values with `@ConfigProperty`, resolve from environment variables, system properties, and `META-INF/microprofile-config.properties` — all wired automatically through SPI discovery and Guice bindings.

Built on [SmallRye Config](https://smallrye.io/smallrye-config/) · [MicroProfile Config](https://github.com/eclipse/microprofile-config) · [Google Guice](https://github.com/google/guice) · [Vert.x](https://vertx.io/) · JPMS module `com.guicedee.microprofile.config` · Java 25+

## 📦 Installation

Configuration is an opt-in integration. `com.guicedee:inject` does not depend on this module, `config-core`, or the MicroProfile Config API. Add the dependency below only to applications that need MicroProfile Config; its configurator, startup task and Guice bindings are discovered through the existing client lifecycle SPIs. Providers are registered for both JPMS and `META-INF/services` launches.

```xml
<dependency>
  <groupId>com.guicedee</groupId>
  <artifactId>config</artifactId>
</dependency>
```

<details>
<summary>Gradle (Kotlin DSL)</summary>

```kotlin
implementation("com.guicedee:config:2.7.0")
```
</details>

For JPMS applications, also declare `requires com.guicedee.microprofile.config;`.

### SPI-only application discovery

With `GUICEDEE_DISCOVERY_MODE=spi`, register configuration beans and classes containing annotated injection points through the client-owned `IGuiceDiscovery` SPI:

```java
public final class ApplicationDiscovery implements IGuiceDiscovery<ApplicationDiscovery> {
    public Collection<Class<?>> classes() { return List.of(ApplicationSettings.class); }
}
```

Register the provider in `module-info.java` (`provides com.guicedee.client.services.IGuiceDiscovery with my.app.ApplicationDiscovery;`) and `META-INF/services/com.guicedee.client.services.IGuiceDiscovery`. Open the injected classes' packages to `com.google.guice` as usual.

Discovery then uses the registered classes and default property resources are loaded directly through the application classloader, without creating ClassGraph. Profile files remain paired with their own base resource, including resources in JARs. Custom `ConfigSource` and `Converter` implementations retain their standard MicroProfile service registrations. The default `scan` mode continues to support annotation discovery and ClassGraph-backed resource lookup.

## ✨ Features

- **CDI-style injection** — `@ConfigProperty(name = "key")` with SmallRye conversion for scalar, optional, array, and collection values
- **Standards-compliant** — implements `org.eclipse.microprofile.config` APIs and annotations via SmallRye Config
- **Deterministic source ordering** — environment variables (highest), system properties, and classpath `META-INF/microprofile-config.properties` (lowest)
- **Custom converters** — register `Converter<T>` implementations via `ServiceLoader` for application-specific types
- **Profile support** — profile-specific properties (e.g. `%dev.key=value`) resolved by SmallRye Config
- **Guice-native** — `SmallRyeConfig` is bound as a singleton via `SmallRyeConfigProvider`; `@ConfigProperty` injection points are discovered and bound at startup
- **Vert.x-aware initialization** — config is built on a Vert.x worker thread to avoid blocking the event loop
- **JPMS-ready** — named module with proper exports, provides, and opens directives

## 🚀 Quick Start

**Step 1** — Add a `microprofile-config.properties` file:

```properties
# src/main/resources/META-INF/microprofile-config.properties
messaging.enabled=true
messaging.bootstrap.servers=localhost:9092
liveness.port=8081
```

**Step 2** — Inject configuration values:

```java
import org.eclipse.microprofile.config.inject.ConfigProperty;

public class MessagingService {

    @ConfigProperty(name = "messaging.enabled", defaultValue = "true")
    boolean enabled;
    
    @ConfigProperty(name = "messaging.bootstrap.servers")
    String bootstrapServers;

    public void start() {
        if (enabled) {
            // use bootstrapServers
        }
    }
}
```

**Step 3** — Register via JPMS:

```java
module my.app {
    requires com.guicedee.microprofile.config;
}
```

The `MicroProfileConfigContext` initializes SmallRye Config automatically during `IGuicePreStartup`, and `MicroProfileConfigBinder` binds discovered configuration fields and injection parameters into Guice.

After `destroy()`, the next explicit startup builds a fresh SmallRye configuration from the current sources and profile. Teardown releases the classloader registration created by GuicedEE and clears the injector's reference, including during startup rollback. A configuration already registered with SmallRye, or supplied through a custom resolver, remains under the caller's ownership. In that case the caller manages registration and replacement before the next startup. Reacquire injected configuration and mappings from the new injector.

## 📐 Architecture

```mermaid
flowchart TD
    n1["IGuiceContext.instance()"]
    n2["IGuiceConfigurator hooks"]
    n1 --> n2
    n3["ScanConfig<br/>enables class and member scanning"]
    n2 --> n3
    n4["IGuicePreStartup hooks"]
    n1 --> n4
    n5["MicroProfileConfigContext<br/>builds SmallRyeConfig on Vert.x worker thread"]
    n4 --> n5
    n6["addDefaultSources()<br/>env vars, system props, microprofile-config.properties"]
    n5 --> n6
    n7["addDiscoveredSources()<br/>ServiceLoader-discovered ConfigSource SPIs"]
    n5 --> n7
    n8["addDiscoveredConverters()<br/>ServiceLoader-discovered Converter<T> SPIs"]
    n5 --> n8
    n9["addDiscoveredInterceptors()<br/>ConfigSourceInterceptor SPIs"]
    n5 --> n9
    n10["IGuiceModule hooks"]
    n1 --> n10
    n11["MicroProfileConfigBinder<br/>Guice AbstractModule"]
    n10 --> n11
    n12["bind SmallRyeConfig via SmallRyeConfigProvider<br/>singleton"]
    n11 --> n12
    n13["discover configuration fields and parameters"]
    n11 --> n13
    n14["bind typed providers using SmallRye converters"]
    n11 --> n14
    n15["InjectionPointProvider"]
    n1 --> n15
    n16["InjectionPointProvision<br/>registers @ConfigProperty as a Guice injection point"]
    n15 --> n16
```

## ⚙️ Configuration Sources and Resolution

MicroProfile Config defines a composite of sources with numeric ordinals. Higher ordinal wins when keys overlap:

| Source | Ordinal | Example |
|---|---|---|
| Environment variables | 300 | `MESSAGING_ENABLED=true` |
| System properties | 200 | `-Dmessaging.enabled=true` |
| `META-INF/microprofile-config.properties` | 100 | `messaging.enabled=true` |

### Key mapping

Environment variable names follow MicroProfile Config rules:
- Dots (`.`) and hyphens (`-`) are replaced with underscores (`_`)
- Names are uppercased
- e.g. `messaging.bootstrap.servers` → `MESSAGING_BOOTSTRAP_SERVERS`

### Profiles

SmallRye Config supports profile-specific properties using the `%profile.` prefix:

```properties
# META-INF/microprofile-config.properties
db.url=jdbc:postgresql://prod-host:5432/mydb

# Profile-specific override
%dev.db.url=jdbc:postgresql://localhost:5432/mydb
```

Activate a profile with `mp.config.profile=dev` (system property or environment variable).

## 🔄 Programmatic Access

Inject the `SmallRyeConfig` instance directly for programmatic lookups:

```java
import jakarta.inject.Inject;
import io.smallrye.config.SmallRyeConfig;

public class HealthProbe {

    @Inject
    SmallRyeConfig config;

    public int livenessPort() {
        return config.getOptionalValue("liveness.port", Integer.class).orElse(8081);
    }
}
```

Or use the standard MicroProfile `Config` interface:

```java
import org.eclipse.microprofile.config.Config;
import org.eclipse.microprofile.config.ConfigProvider;

Config config = ConfigProvider.getConfig();
String value = config.getValue("messaging.enabled", String.class);
```

## 🔁 Restart Behavior

Every startup builds a new `SmallRyeConfig` and every destroy (or failed startup) clears the current reference and releases the registration GuicedEE made. Sources, converters and interceptors discovered through SPI are instantiated again, profiles and precedence are re-evaluated, and a property removed between runs is gone in the next run. A configuration you registered yourself with `ConfigProviderResolver` is left in place.

Limits to be aware of:

- In scan mode, `application.properties` and `META-INF/microprofile-config.properties` locations come from the ClassGraph scan scope. In SPI mode they come from the context class loader, so a class loader that adds a file only takes effect in SPI mode. SPI-registered sources and converters use the context class loader in both modes.
- A `ConfigProviderResolver` that is not a `SmallRyeConfigProviderResolver` owns its own caching. GuicedEE cannot tell whether it created the cached configuration, so it never releases it; release it yourself or a later startup reads the cached one.
- Neither SmallRye Config nor GuicedEE closes a `ConfigSource` when a configuration is released. A source that holds a thread, file or connection must be closed from your own `IGuicePreDestroy`.
- A malformed `META-INF/microprofile-config.properties` is reported with its URL, line, column and key. The value is never included in the message or the log.

## 🔌 Supported Injection Types

Guiced resolves `@ConfigProperty` on fields and injection parameters using the application's SmallRye Config converters. An omitted name on a field defaults to its declaring class's canonical name followed by a dot and the field name.

| Injection type | Value supplied |
|---|---|
| Scalars, arrays, `List<T>`, `Set<T>` | The converted property value |
| `Optional<T>`, `OptionalInt`, `OptionalLong`, `OptionalDouble` | An optional value |
| `jakarta.inject.Provider<T>`, `Supplier<T>` | The current property value on each `get()` |
| `ConfigValue` | The property value and its source metadata |

Use `@ConfigProperty(defaultValue = "...")` for an injection-site default. Use `@ConfigProperties(prefix = "...")` on a bean to map a group of properties, and supply a prefix at its injection point to override the bean's prefix.

## 🧩 Custom Converters

Register custom `Converter<T>` implementations via `ServiceLoader` for application-specific types:

```java
import org.eclipse.microprofile.config.spi.Converter;
import java.time.Duration;

public class DurationConverter implements Converter<Duration> {

    @Override
    public Duration convert(String value) {
        if (value.endsWith("ms")) return Duration.ofMillis(Long.parseLong(value.replace("ms", "")));
        if (value.endsWith("s")) return Duration.ofSeconds(Long.parseLong(value.replace("s", "")));
        throw new IllegalArgumentException("Unsupported duration format: " + value);
    }
}
```

Register via `META-INF/services/org.eclipse.microprofile.config.spi.Converter`:

```
com.example.DurationConverter
```

And then with JPMS:

```java
module my.app {
    provides org.eclipse.microprofile.config.spi.Converter
        with com.example.DurationConverter;
}
```

## 🔧 SPI Extension Points

All SPIs are discovered via `ServiceLoader`. Register implementations with JPMS `provides...with` or `META-INF/services`.

| SPI | Purpose |
|---|---|
| `IGuicePreStartup` | `MicroProfileConfigContext` — builds the `SmallRyeConfig` instance |
| `IGuicePreDestroy` | `MicroProfileConfigContext` releases the configuration registration owned by GuicedEE |
| `IGuiceModule` | `MicroProfileConfigBinder` — binds discovered Config injection points |
| `IGuiceConfigurator` | `ScanConfig` — enables class, field, and method scanning |
| `InjectionPointProvider` | `InjectionPointProvision` — registers `@ConfigProperty` as an injection point |
| `ConfigSource` (MicroProfile) | Add custom config sources with custom ordinals |
| `Converter<T>` (MicroProfile) | Register custom type converters |
| `ConfigSourceInterceptor` (SmallRye) | Intercept and transform config values |

## 🗺️ Module Graph

```mermaid
flowchart LR
    com_guicedee_microprofile_config["com.guicedee.microprofile.config"]
    com_guicedee_microprofile_config --> io_smallrye_config_core["io.smallrye.config.core<br/>SmallRye Config — MicroProfile Config implementation"]
    com_guicedee_microprofile_config --> com_guicedee_vertx["com.guicedee.vertx<br/>Vert.x lifecycle — worker thread initialization"]
    com_guicedee_microprofile_config --> com_guicedee_client["com.guicedee.client<br/>Guiced client — SPI contracts, IGuiceContext"]
    com_guicedee_microprofile_config --> com_google_guice["com.google.guice<br/>Guice DI — injection bindings"]
```

## 🏗️ Key Classes

| Class | Package | Role |
|---|---|---|
| `MicroProfileConfigContext` | `config` | `IGuicePreStartup` — builds `SmallRyeConfig` on a Vert.x worker thread at startup |
| `MicroProfileConfigBinder` | `implementations` | `IGuiceModule` — binds Config properties and prefixed configuration beans |
| `SmallRyeConfigProvider` | `implementations` | Guice `Provider<SmallRyeConfig>` — returns the shared config instance |
| `InjectionPointProvision` | `implementations` | `InjectionPointProvider` — registers `@ConfigProperty` for Guice injection point processing |
| `ScanConfig` | `implementations` | `IGuiceConfigurator` — enables class, field, and method scanning |

## 🧩 JPMS

Module name: **`com.guicedee.microprofile.config`**

The module:
- **exports** `com.guicedee.microprofile.config`
- **requires transitive** `io.smallrye.config.core`, `com.guicedee.vertx`
- **provides** `IGuicePreStartup` with `MicroProfileConfigContext`
- **provides** `IGuicePreDestroy` with `MicroProfileConfigContext`
- **provides** `IGuiceModule` with `MicroProfileConfigBinder`
- **provides** `InjectionPointProvider` with `InjectionPointProvision`
- **provides** `IGuiceConfigurator` with `ScanConfig`
- **opens** `com.guicedee.microprofile.config.implementations` to `com.google.guice`

In non-JPMS environments, `META-INF/services` discovery still works.

## 🧪 Testing

```java
import com.guicedee.client.IGuiceContext;
import com.google.inject.Injector;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ConfigTest {

    @Test
    void configPropertyFieldsAreInjected() {
        Injector injector = IGuiceContext.getContext().inject();
        MyConfigBean bean = injector.getInstance(MyConfigBean.class);
        assertNotNull(bean.getServerHost());
    }
}
```

Provide test configuration in `src/test/resources/META-INF/microprofile-config.properties`:

```properties
server.host=localhost
server.port=8080
```

## 🤝 Contributing

Issues and pull requests are welcome — please add tests for new type converters, config sources, or binding changes.

## 📄 License

[Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0)
