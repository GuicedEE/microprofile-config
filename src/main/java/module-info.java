import com.guicedee.client.services.lifecycle.IGuiceConfigurator;
import com.guicedee.client.services.lifecycle.IGuiceModule;
import com.guicedee.client.services.lifecycle.IGuicePreDestroy;
import com.guicedee.client.services.lifecycle.IGuicePreStartup;
import com.guicedee.microprofile.config.*;
import com.guicedee.microprofile.config.implementations.*;

module com.guicedee.microprofile.config {
    exports com.guicedee.microprofile.config;

    requires transitive io.smallrye.config.core;
    requires static lombok;
    requires jakarta.inject;
    requires static jakarta.cdi;
    requires transitive com.guicedee.vertx;

    provides io.smallrye.config.ConfigMappingHandler with ConfigPropertiesMapping;
    provides IGuicePreStartup with
            MicroProfileConfigContext;
    provides IGuicePreDestroy with
            MicroProfileConfigContext;
    provides IGuiceModule with
            MicroProfileConfigBinder;
    provides com.google.inject.gee.InjectionPointProvider with
            InjectionPointProvision;
    provides com.google.inject.gee.BindingAnnotationProvider with
            ConfigPropertyBindingAnnotationProvider;
    provides com.google.inject.gee.NamedAnnotationProvider with
            ConfigPropertyNamedProvider;
    provides IGuiceConfigurator with
            ScanConfig;

    opens com.guicedee.microprofile.config.implementations to
            com.google.guice;
}
