package ma.ebank.chatbot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import java.util.List;
import io.modelcontextprotocol.client.McpSyncClient;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class BankAssistant {
    private static final Logger log = LoggerFactory.getLogger(BankAssistant.class);
    private final ChatClient chat;
    private final ChatClient general;

    public BankAssistant(ChatClient.Builder builder, ChatMemory memory, List<McpSyncClient> clients) {
        var tools = new SyncMcpToolCallbackProvider(clients.stream().filter(c ->
                List.of("customer-service", "ebank-service").contains(c.getServerInfo().name())).toList());
        general = builder.clone().defaultSystem("""
                Assistant Ebank. Pour un crédit, indique les commandes /lier, /credit, /confirmer, /annuler et /statut.
                Aucun accès aux données bancaires ici. Ne prétends jamais enregistrer une demande.
                """).defaultAdvisors(MessageChatMemoryAdvisor.builder(memory).build()).build();
        chat = builder.defaultSystem("""
                Tu es l'assistant de la banque de démonstration Ebank. Réponds dans la langue de la question.
                Pour les clients, les comptes et les soldes, consulte les outils bancaires à chaque requête.
                Les montants sont en dirhams marocains (MAD). Utilise uniquement les données retournées.
                Si les outils sont indisponibles ou si un compte est introuvable, indique-le clairement.
                Les outils sont en lecture seule. Respecte le format demandé.
                """)
                .defaultAdvisors(MessageChatMemoryAdvisor.builder(memory).build())
                .defaultTools(tools)
                .build();
    }

    String general(String conversationId, String question) {
        return ask(general, conversationId, question);
    }

    public String reply(String conversationId, String question) {
        return ask(chat, conversationId, question);
    }

    private String ask(ChatClient client, String conversationId, String question) {
        try {
            String answer = client.prompt().user(question)
                    .advisors(spec -> spec.param(ChatMemory.CONVERSATION_ID, conversationId))
                    .call().content();
            if (answer != null && !answer.isBlank()) {
                return answer;
            }
        } catch (RuntimeException ex) {
            log.warn("Assistant request failed ({})", ex.getClass().getSimpleName());
        }
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "Assistant indisponible. Vérifiez l’API Gemini et les services MCP.");
    }
}
