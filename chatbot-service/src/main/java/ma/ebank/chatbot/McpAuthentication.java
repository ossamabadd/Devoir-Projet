package ma.ebank.chatbot;

import java.net.http.HttpRequest;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import ma.ebank.security.BankSecurity.InternalKey;
import org.springframework.ai.mcp.customizer.McpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class McpAuthentication {
    @Bean
    McpClientCustomizer<HttpClientStreamableHttpTransport.Builder> authenticateTools(InternalKey key) {
        return (name, builder) -> builder.requestBuilder(HttpRequest.newBuilder().header("X-Bank-Internal", key.value()));
    }
}
