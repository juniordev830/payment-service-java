package br.com.joao.pagamentos;

import java.net.InetAddress;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.web.server.AbstractConfigurableWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizerBeanPostProcessor;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalOnlyServerTests {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"0.0.0.0", "::", "192.0.2.1"})
    void refusesUnspecifiedOrNonLoopbackAddresses(String address) throws Exception {
        var configuredAddress = address == null ? null : InetAddress.getByName(address);
        assertThatThrownBy(() -> customizeFactory(configuredAddress))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .hasStackTraceContaining("loopback network address is required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"127.0.0.1", "::1"})
    void acceptsLoopbackAddresses(String address) throws Exception {
        var configuredAddress = InetAddress.getByName(address);
        assertThatCode(() -> customizeFactory(configuredAddress)).doesNotThrowAnyException();
    }

    private static void customizeFactory(InetAddress address) {
        // Spring applies the customizer to the factory without creating a web server or binding a socket.
        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(WebServerFactoryCustomizerBeanPostProcessor.class);
            context.registerBean(LocalOnlyServer.class);
            context.registerBean(AbstractConfigurableWebServerFactory.class, () -> {
                var factory = new AbstractConfigurableWebServerFactory() {};
                factory.setAddress(address);
                return factory;
            });
            context.refresh();
        }
    }
}
