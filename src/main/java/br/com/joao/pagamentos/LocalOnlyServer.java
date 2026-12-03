package br.com.joao.pagamentos;

import java.net.InetAddress;

import org.springframework.boot.web.server.AbstractConfigurableWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

/** Protects the demo's local-only boundary before the embedded server binds. */
@Component
final class LocalOnlyServer
        implements WebServerFactoryCustomizer<AbstractConfigurableWebServerFactory>, Ordered {

    @Override
    public int getOrder() {
        // Run after Spring Boot has applied server.address to the factory.
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void customize(AbstractConfigurableWebServerFactory factory) {
        InetAddress address = factory.getAddress();
        if (address == null || !address.isLoopbackAddress()) {
            throw new IllegalStateException("A loopback network address is required for Payment Service Java");
        }
    }
}
