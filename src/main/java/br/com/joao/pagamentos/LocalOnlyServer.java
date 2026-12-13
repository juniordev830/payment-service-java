package br.com.joao.pagamentos;

import java.net.InetAddress;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.server.AbstractConfigurableWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

/** Enforces the demo's local-only boundary and keeps the database console disabled. */
@Component
final class LocalOnlyServer
        implements WebServerFactoryCustomizer<AbstractConfigurableWebServerFactory>, Ordered {

    private final boolean h2ConsoleEnabled;

    LocalOnlyServer(@Value("${spring.h2.console.enabled:false}") boolean h2ConsoleEnabled) {
        this.h2ConsoleEnabled = h2ConsoleEnabled;
    }

    @Override
    public int getOrder() {
        // Run after Spring Boot has applied server.address to the factory.
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void customize(AbstractConfigurableWebServerFactory factory) {
        if (h2ConsoleEnabled) {
            throw new IllegalStateException("The H2 console must remain disabled for Payment Service Java");
        }
        InetAddress address = factory.getAddress();
        if (address == null || !address.isLoopbackAddress()) {
            throw new IllegalStateException("A loopback network address is required for Payment Service Java");
        }
    }
}
