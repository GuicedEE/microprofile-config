module com.guicedee.microprofile.config.test {
    requires transitive com.guicedee.microprofile.config;
    requires com.guicedee.guicedinjection;

    provides com.guicedee.client.services.IGuiceDiscovery with
            com.guicedee.microprofile.config.test.ConfigOptInProbe.Index,
            com.guicedee.microprofile.config.test.ConfigRestartProbe.Index;
    provides org.eclipse.microprofile.config.spi.ConfigSource with
            com.guicedee.microprofile.config.test.ConfigOptInProbe.Source,
            com.guicedee.microprofile.config.test.ConfigRestartProbe.RestartSource;
    provides org.eclipse.microprofile.config.spi.Converter with
            com.guicedee.microprofile.config.test.ConfigOptInProbe.ValueConverter,
            com.guicedee.microprofile.config.test.ConfigRestartProbe.RestartConverter;
    provides io.smallrye.config.ConfigSourceInterceptorFactory with
            com.guicedee.microprofile.config.test.ConfigRestartProbe.RestartInterceptorFactory;

    requires io.github.classgraph;
    requires jakarta.inject;
    requires java.management;
    requires org.junit.jupiter.api;
    requires static lombok;

    exports com.guicedee.microprofile.config.test to
            com.google.guice,
            io.smallrye.config.core;

    opens com.guicedee.microprofile.config.test to
            org.junit.platform.commons,
            com.google.guice,
            io.smallrye.config.core;

    uses com.google.inject.gee.NamedAnnotationProvider;
}
