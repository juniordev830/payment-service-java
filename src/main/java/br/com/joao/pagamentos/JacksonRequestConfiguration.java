package br.com.joao.pagamentos;

import org.springframework.boot.jackson.autoconfigure.JsonMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.StreamReadFeature;

/** Reject ambiguous JSON fields before any payment operation reaches the repository. */
@Configuration(proxyBeanMethods = false)
class JacksonRequestConfiguration {
    @Bean
    JsonMapperBuilderCustomizer strictJsonFields() {
        return builder -> builder.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION);
    }
}
