package ma.ebank.chatbot;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
class TelegramCredit {
    private final McpSyncClient credit;
    private final ObjectMapper json;
    private final Map<Long, Draft> drafts = new HashMap<>();
    private record Draft(String binding, UUID reference, String amount, int months, Instant expiry) {}

    TelegramCredit(List<McpSyncClient> clients, ObjectMapper json) {
        this.credit = clients.stream().filter(c -> "credit-service".equals(c.getServerInfo().name()))
                .findFirst().orElseThrow();
        this.json = json;
    }

    private String call(String tool, Map<String, Object> args) {
        var result = credit.callTool(new McpSchema.CallToolRequest(tool, args));
        if (Boolean.TRUE.equals(result.isError()) || result.content().isEmpty()) throw new IllegalStateException(tool);
        String text = ((McpSchema.TextContent) result.content().getFirst()).text();
        return text.startsWith("\"") ? json.readValue(text, String.class) : text;
    }

    // Only the private Telegram update supplies the chat ID. No model-generated arguments.
    String reply(long chat, String input) {
        String text = input.strip();
        var identity = Map.<String, Object>of("chatId", chat);
        drafts.values().removeIf(d -> Instant.now().isAfter(d.expiry()));
        if (text.equals("/start") || text.equals("/annuler")) {
            drafts.remove(chat);
            return text.equals("/start") ? "Bienvenue sur Ebank. Utilisez /lier suivi du code de votre espace client, puis /credit ou /statut."
                    : "Saisie annulée.";
        }
        if (text.startsWith("/lier ")) {
            drafts.remove(chat);
            String code = text.substring(6).strip();
            if (!code.matches("[a-fA-F0-9-]{36}")) return "Vérifiez votre code d’association.";
            return call("linkTelegram", Map.of("chatId", chat, "code", code));
        }
        if (text.equals("/statut")) return call("creditStatus", identity);
        if (text.equals("/credit")) {
            drafts.remove(chat);
            String binding = call("telegramBinding", identity);
            if (binding.equals("UNLINKED")) return "Associez votre compte avec /lier suivi du code disponible dans Ebank.";
            drafts.put(chat, new Draft(binding, UUID.randomUUID(), null, 0, Instant.now().plusSeconds(600)));
            return "Quel montant en MAD ? Envoyez /annuler pour interrompre la demande.";
        }
        Draft draft = drafts.get(chat);
        if (draft == null) return text.equals("/confirmer") ? "Aucune demande à confirmer. Utilisez /credit." : null;
        if (draft.amount() == null) {
            String amount = text.replace(',', '.');
            if (!amount.matches("[0-9]{1,12}([.][0-9]{1,2})?") || new BigDecimal(amount).signum() <= 0)
                return "Indiquez un montant positif avec deux décimales au maximum.";
            drafts.put(chat, new Draft(draft.binding(), draft.reference(), amount, 0, draft.expiry()));
            return "Quelle durée en mois (1 à 360) ?";
        }
        if (draft.months() == 0) {
            if (!text.matches("[1-9][0-9]{0,2}") || Integer.parseInt(text) > 360) return "Durée attendue de 1 à 360 mois.";
            drafts.put(chat, new Draft(draft.binding(), draft.reference(), draft.amount(), Integer.parseInt(text), draft.expiry()));
            return "Crédit de " + draft.amount() + " MAD sur " + text + " mois. Envoyez /confirmer pour déposer ou /annuler.";
        }
        if (!text.equals("/confirmer")) return "En attente de /confirmer ou /annuler.";
        String result = call("submitCredit", Map.of("chatId", chat, "binding", draft.binding(),
                "reference", draft.reference().toString(), "amount", draft.amount(), "months", draft.months()));
        drafts.remove(chat);
        return result;
    }
}
