package ma.ebank.ebankapp;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
@EnableScheduling
@ConditionalOnProperty(name="bank.publisher.enabled", matchIfMissing=true)
class OperationPublisher {
    private final KafkaProducer<String, String> producer;
    private final JdbcClient db;
    private final ObjectMapper json;
    private final String topic;

    OperationPublisher(JdbcClient db, ObjectMapper json, @Value("${bank.kafka.brokers}") String brokers,
                       @Value("${bank.kafka.topic}") String topic) {
        this.db = db;
        this.json = json;
        this.topic = topic;
        producer = new KafkaProducer<>(Map.of("bootstrap.servers", brokers, "acks", "all",
                "max.block.ms", 5000, "enable.idempotence", true), new StringSerializer(), new StringSerializer());
    }

    // The operation row doubles as a durable outbox. Mark delivered only after Kafka acknowledges it.
    @Scheduled(fixedDelay=1000)
    void publish() {
        var pending = db.sql("""
                select id,account_id,type,amount,occurred_at from bank_operation
                where published=false order by occurred_at limit 100
                """).query(Operations.Event.class).list();
        for (var event : pending) {
            try {
                producer.send(new ProducerRecord<>(topic, event.id().toString(), json.writeValueAsString(event)))
                        .get(10, TimeUnit.SECONDS);
                db.sql("update bank_operation set published=true where id=?").param(event.id()).update();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ex) {
                LoggerFactory.getLogger(getClass()).warn("Kafka unavailable, operation {} queued", event.id());
                return;
            }
        }
    }

    @PreDestroy void stop() { producer.close(Duration.ofSeconds(3)); }
}
