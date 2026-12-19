package ma.ebank.credit;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.stereotype.Component;

@Component
public class CreditTools {
    private final Loans loans;
    public CreditTools(Loans loans) { this.loans = loans; }

    @McpTool(description = "Redeem a single-use code issued in the authenticated banking portal.")
    public String linkTelegram(long chatId, String code) {
        return loans.bind(chatId, UUID.fromString(code)) ? "Compte associé. Utilisez /credit ou /statut."
                : "Code invalide ou expiré. Générez un nouveau code dans Ebank.";
    }

    @McpTool(description = "Identify the current verified Telegram association for a draft.")
    public String telegramBinding(long chatId) {
        return loans.link(chatId).map(l -> l.binding().toString()).orElse("UNLINKED");
    }

    @McpTool(description = "Submit an explicitly confirmed credit request from a verified private chat.")
    public String submitCredit(long chatId, String binding, String reference, String amount, int months) {
        return loans.telegram(chatId, UUID.fromString(binding), UUID.fromString(reference), new BigDecimal(amount), months);
    }

    @McpTool(description = "Return loan statuses exclusively for the linked Telegram customer.")
    public String creditStatus(long chatId) {
        return loans.link(chatId).map(link -> {
            var rows = loans.list(link.ownerId(), null, null);
            if (rows.isEmpty()) return "Aucune demande enregistrée.";
            return rows.stream().map(row -> row.reference() + " · " + row.amount() + " MAD · " +
                    switch (row.status()) {
                        case "ACCEPTEE" -> "Acceptée";
                        case "REFUSEE" -> "Refusée";
                        default -> "En attente";
                    } + (row.reason() == null ? "" : " — " + row.reason())).collect(Collectors.joining("\n"));
        }).orElse("Associez votre compte avec /lier suivi du code disponible dans Ebank.");
    }
}
