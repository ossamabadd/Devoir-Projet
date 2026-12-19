package ma.ebank.ebankapp;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/accounts/{id}/operations")
public class Operations {
    enum Type { CREDIT, DEBIT }
    record Input(@NotNull Type type, @NotNull @Positive @Digits(integer=12, fraction=2) BigDecimal amount) {}
    public record Event(UUID id, UUID accountId, String type, BigDecimal amount, Instant occurredAt) {}
    private final JdbcClient db;

    Operations(JdbcClient db) { this.db = db; }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public Event record(@PathVariable UUID id, @Valid @RequestBody Input input) {
        BigDecimal delta = input.type() == Type.DEBIT ? input.amount().negate() : input.amount();
        int updated = db.sql("""
                update bank_account set balance=balance+? where id=?
                and balance+? between 0 and 999999999999.99
                """).params(delta, id, delta).update();
        if (updated != 1) throw new ResponseStatusException(HttpStatus.CONFLICT, "Compte ou solde invalide");
        var event = new Event(UUID.randomUUID(), id, input.type().name(), input.amount(), Instant.now());
        db.sql("insert into bank_operation(id,account_id,type,amount,occurred_at) values (?,?,?,?,?)")
                .params(event.id(), id, event.type(), event.amount(), event.occurredAt()).update();
        return event;
    }
}
