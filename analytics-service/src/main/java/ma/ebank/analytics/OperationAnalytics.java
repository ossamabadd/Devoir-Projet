package ma.ebank.analytics;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.ExecutionException;
import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.admin.*;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.serialization.Serdes;
import org.apache.kafka.streams.*;
import org.apache.kafka.streams.errors.InvalidStateStoreException;
import org.apache.kafka.streams.kstream.*;
import org.apache.kafka.streams.state.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/analytics")
public class OperationAnalytics {
    private static final String STORE = "daily-totals";
    private final KafkaStreams streams;
    private final ObjectMapper json;
    record Event(UUID id, UUID accountId, String type, BigDecimal amount, Instant occurredAt) {}
    record Total(UUID accountId, LocalDate day, long count, BigDecimal debits, BigDecimal credits) {}

    OperationAnalytics(@Value("${bank.kafka.brokers}") String brokers, @Value("${bank.kafka.topic}") String topic,
                       @Value("${bank.kafka.application:ebank-daily-v2}") String application, ObjectMapper json)
            throws Exception {
        this.json = json;
        try (Admin admin = Admin.create(Map.of("bootstrap.servers", brokers, "default.api.timeout.ms", 30000))) {
            try {
                admin.createTopics(List.of(new NewTopic(topic, 1, (short) 1))).all().get();
            } catch (ExecutionException e) {
                if (!(e.getCause() instanceof TopicExistsException)) throw e;
            }
        }
        Properties props = new Properties();
        props.put(StreamsConfig.APPLICATION_ID_CONFIG, application);
        props.put(StreamsConfig.BOOTSTRAP_SERVERS_CONFIG, brokers);
        props.put(StreamsConfig.STATE_DIR_CONFIG, ".local/streams");
        props.put(StreamsConfig.COMMIT_INTERVAL_MS_CONFIG, 500);
        props.put(StreamsConfig.PROCESSING_GUARANTEE_CONFIG, StreamsConfig.EXACTLY_ONCE_V2);
        props.put(StreamsConfig.DEFAULT_KEY_SERDE_CLASS_CONFIG, Serdes.StringSerde.class);
        props.put(StreamsConfig.DEFAULT_VALUE_SERDE_CLASS_CONFIG, Serdes.StringSerde.class);
        var builder = new StreamsBuilder();
        // A retry replaces the same operation key. KTable removes its previous contribution before adding it.
        KTable<String, String> events = builder.table(topic, Consumed.with(Serdes.String(), Serdes.String()),
                Materialized.as(Stores.inMemoryKeyValueStore("operations")));
        events.groupBy((id, payload) -> {
            Event event = json.readValue(payload, Event.class);
            return KeyValue.pair(event.accountId() + "/" + event.occurredAt().atZone(ZoneOffset.UTC).toLocalDate(), payload);
        }, Grouped.with(Serdes.String(), Serdes.String())).aggregate(
                () -> "", (k, v, old) -> update(v, old, 1), (k, v, old) -> update(v, old, -1),
                Materialized.as(Stores.inMemoryKeyValueStore(STORE)));
        streams = new KafkaStreams(builder.build(), props);
        streams.start();
    }

    private String update(String value, String previous, int sign) {
        Event event = json.readValue(value, Event.class);
        Total total = previous.isEmpty() ? new Total(event.accountId(), event.occurredAt().atZone(ZoneOffset.UTC).toLocalDate(),
                0, BigDecimal.ZERO, BigDecimal.ZERO) : json.readValue(previous, Total.class);
        BigDecimal delta = event.amount().multiply(BigDecimal.valueOf(sign));
        return json.writeValueAsString(new Total(total.accountId(), total.day(), total.count() + sign,
                event.type().equals("DEBIT") ? total.debits().add(delta) : total.debits(),
                event.type().equals("CREDIT") ? total.credits().add(delta) : total.credits()));
    }

    @GetMapping
    List<Total> totals(@RequestParam(required=false) LocalDate from, @RequestParam(required=false) LocalDate to,
                       @RequestParam(required=false) UUID accountId) {
        if (from != null && to != null && from.isAfter(to)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        List<Total> rows = new ArrayList<>();
        try {
            ReadOnlyKeyValueStore<String, String> store = streams.store(
                    StoreQueryParameters.fromNameAndType(STORE, QueryableStoreTypes.keyValueStore()));
            try (var all = store.all()) {
                while (all.hasNext()) {
                    Total t = json.readValue(all.next().value, Total.class);
                    if ((from == null || !t.day().isBefore(from)) && (to == null || !t.day().isAfter(to))
                            && (accountId == null || accountId.equals(t.accountId())) && t.count() > 0) rows.add(t);
                }
            }
        } catch (InvalidStateStoreException | IllegalStateException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Initialisation des statistiques");
        }
        rows.sort(Comparator.comparing(Total::day).reversed().thenComparing(Total::accountId));
        return rows;
    }

    @PreDestroy void close() { streams.close(Duration.ofSeconds(5)); }
}
