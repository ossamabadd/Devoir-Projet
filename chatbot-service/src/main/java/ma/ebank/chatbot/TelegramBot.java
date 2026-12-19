package ma.ebank.chatbot;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

@Component
@ConditionalOnProperty(name = "telegram.bot-token")
public class TelegramBot {
    private static final Logger log = LoggerFactory.getLogger(TelegramBot.class);
    private final RestClient api;
    private final BankAssistant assistant;
    private final TelegramCredit credit;
    private long offset;
    private long retryAt;

    public TelegramBot(@Value("${telegram.bot-token}") String token,
                       @Value("${telegram.api-root:https://api.telegram.org}") String apiRoot,
                       BankAssistant assistant, TelegramCredit credit) {
        this.credit = credit;
        this.api = RestClient.create(apiRoot + "/bot" + token);
        this.assistant = assistant;
    }

    record RateLimit(Parameters parameters) {}
    record Parameters(@JsonProperty("retry_after") long seconds) {}
    record Chat(long id, String type) {}
    record Message(Chat chat, String text) {}
    record Update(@JsonProperty("update_id") long updateId, Message message) {}
    record Updates(boolean ok, List<Update> result) {}

    @Scheduled(fixedDelay = 1500)
    public void poll() {
        if (System.currentTimeMillis() < retryAt) return;
        try {
            Updates updates = api.post().uri("/getUpdates")
                    .body(Map.of("offset", offset, "timeout", 20, "allowed_updates", List.of("message")))
                    .retrieve().body(Updates.class);
            if (updates == null || !updates.ok() || updates.result() == null) {
                return;
            }
            for (Update update : updates.result()) {
                process(update.message());
                offset = update.updateId() + 1;
            }
        } catch (RestClientResponseException ex) {
            long delay = 10;
            if (ex.getStatusCode().value() == 429) {
                var limit = ex.getResponseBodyAs(RateLimit.class);
                delay = limit != null && limit.parameters() != null ? Math.max(1, limit.parameters().seconds()) : 60;
            }
            retryAt = System.currentTimeMillis() + delay * 1000;
            log.warn("Telegram HTTP {}, retry in {}s", ex.getStatusCode().value(), delay);
        } catch (RuntimeException ex) {
            log.warn("Telegram polling failed ({})", ex.getClass().getSimpleName());
        }
    }

    private void process(Message message) {
        if (message == null || message.chat() == null || !"private".equals(message.chat().type())
                || message.text() == null || message.text().isBlank()) {
            return;
        }
        long id = message.chat().id();
        String reply;
        try {
            reply = credit.reply(id, message.text());
            if (reply == null) reply = assistant.general("telegram-" + id, message.text());
        } catch (RuntimeException ex) {
            log.warn("Telegram request failed ({})", ex.getClass().getSimpleName());
            reply = "Service indisponible. Vérifiez /statut avant de réessayer.";
        }
        for (int start = 0; start < reply.length();) {
            int end = Math.min(start + 4096, reply.length());
            if (end < reply.length() && Character.isHighSurrogate(reply.charAt(end - 1))) {
                end--;
            }
            try {
                api.post().uri("/sendMessage").body(Map.of("chat_id", id, "text", reply.substring(start, end)))
                        .retrieve().toBodilessEntity();
            } catch (RestClientResponseException ex) {
                if (ex.getStatusCode().value() == 403) {
                    return;
                }
                throw ex;
            }
            start = end;
        }
    }
}
