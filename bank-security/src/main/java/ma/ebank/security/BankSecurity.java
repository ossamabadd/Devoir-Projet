package ma.ebank.security;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.UUID;
import static java.nio.charset.StandardCharsets.UTF_8;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;

@Configuration(proxyBeanMethods = false)
public class BankSecurity {
    // Local-only service credential. Never expose this file through Config Server.
    public record InternalKey(String value) {
        public boolean matches(String supplied) {
            return supplied != null && MessageDigest.isEqual(value.getBytes(UTF_8), supplied.getBytes(UTF_8));
        }
        @Override public String toString() { return "[internal credential]"; }
    }

    @Bean
    InternalKey internalKey() throws IOException {
        Path path = Path.of(".local", "internal.key");
        Files.createDirectories(path.getParent());
        // Serialize first-time initialization when several JVMs start at once.
        try (var channel = FileChannel.open(path.resolveSibling("internal.lock"),
                    StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = channel.lock()) {
            if (Files.notExists(path)) {
                Files.writeString(path, UUID.randomUUID().toString(), StandardOpenOption.CREATE_NEW);
            }
            return new InternalKey(UUID.fromString(Files.readString(path).strip()).toString());
        }
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http, InternalKey key) throws Exception {
        var roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("bank_roles");
        roles.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(roles);
        return http.csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(converter)))
                .authorizeHttpRequests(r -> r
                    .dispatcherTypeMatchers(jakarta.servlet.DispatcherType.ERROR).permitAll()
                    .requestMatchers("/actuator/health").permitAll()
                    .requestMatchers("/mcp", "/mcp/**").access((auth, ctx) ->
                        new AuthorizationDecision(key.matches(ctx.getRequest().getHeader("X-Bank-Internal"))))
                    .requestMatchers(HttpMethod.GET, "/api/customers/{id}").access((auth, ctx) ->
                        new AuthorizationDecision(key.matches(ctx.getRequest().getHeader("X-Bank-Internal"))
                            || auth.get().getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_CONSEILLER"))))
                    .requestMatchers("/api/credit/dashboard", "/api/credit/*/decision").hasRole("CONSEILLER")
                    .requestMatchers("/api/credit/telegram/**").hasRole("CLIENT")
                    .requestMatchers(HttpMethod.POST, "/api/credit").hasRole("CLIENT")
                    .requestMatchers(HttpMethod.GET, "/api/credit", "/api/credit/*").hasAnyRole("CLIENT", "CONSEILLER")
                    .requestMatchers("/api/accounts/**", "/api/customers/**", "/api/analytics/**", "/api/chat")
                        .hasRole("CONSEILLER")
                    .anyRequest().denyAll()).build();
    }
}
