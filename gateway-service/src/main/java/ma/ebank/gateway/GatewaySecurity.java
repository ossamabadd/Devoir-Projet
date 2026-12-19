package ma.ebank.gateway;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.web.server.WebFilter;

@Configuration
class GatewaySecurity {
    @Bean
    SecurityWebFilterChain gateway(ServerHttpSecurity http) {
        return http.csrf(ServerHttpSecurity.CsrfSpec::disable)
                .authorizeExchange(r -> r.pathMatchers("/api/**").authenticated().anyExchange().permitAll())
                .oauth2ResourceServer(o -> o.jwt(Customizer.withDefaults())).build();
    }

    @Bean
    WebFilter stripInternalCredential() {
        return (exchange, chain) -> chain.filter(exchange.mutate()
                .request(r -> r.headers(h -> h.remove("X-Bank-Internal"))).build());
    }
}
