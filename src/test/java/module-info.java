module com.guicedee.microprofile.config.test {
    requires transitive com.guicedee.microprofile.config;
    requires com.guicedee.guicedinjection;

    provides com.guicedee.client.services.IGuiceDiscovery with
            com.guicedee.microprofile.config.test.ConfigOptInProbe.Index;
    provides org.eclipse.microprofile.config.spi.ConfigSource with
            com.guicedee.microprofile.config.test.ConfigOptInProbe.Source;
    provides org.eclipse.microprofile.config.spi.Converter with
            com.guicedee.microprofile.config.test.ConfigOptInProbe.ValueConverter;

    requires io.github.classgraph;
    requires org.junit.jupiter.api;
    requires static lombok;

    exports com.guicedee.microprofile.config.test to
            com.google.guice;

    opens com.guicedee.microprofile.config.test to
            org.junit.platform.commons,
            com.google.guice;
}
