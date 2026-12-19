package ma.ebank.credit;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class Loans {
    record Loan(UUID reference, String ownerId, String applicant, BigDecimal amount, int months, String channel,
                String status, Instant submittedAt, Instant decidedAt, String reason, String advisor) {}
    record Owner(String ownerId, String applicant) {}
    record Summary(long pending, long accepted, long refused, Double averageSeconds) {}
    record Link(UUID binding, String ownerId, String applicant) {}
    record Pairing(UUID code, Instant expiresAt) {}
    private final JdbcClient db;

    Loans(JdbcClient db) { this.db = db; }

    List<Loan> list(String owner, LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) throw new ResponseStatusException(BAD_REQUEST);
        String sql = "select * from loan where 1=1";
        List<Object> args = new ArrayList<>();
        if (owner != null) { sql += " and owner_id=?"; args.add(owner); }
        if (from != null) { sql += " and submitted_at>=?"; args.add(from.atStartOfDay(ZoneOffset.UTC).toInstant()); }
        if (to != null) { sql += " and submitted_at<?"; args.add(to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant()); }
        return db.sql(sql + " order by submitted_at desc").params(args).query(Loan.class).list();
    }

    Summary summary(LocalDate from, LocalDate to) {
        var rows = list(null, from, to);
        var average = rows.stream().filter(l -> l.decidedAt() != null)
                .mapToDouble(l -> Duration.between(l.submittedAt(), l.decidedAt()).toMillis() / 1000d).average();
        return new Summary(rows.stream().filter(l -> l.status().equals("EN_ATTENTE")).count(),
                rows.stream().filter(l -> l.status().equals("ACCEPTEE")).count(),
                rows.stream().filter(l -> l.status().equals("REFUSEE")).count(),
                average.isPresent() ? average.getAsDouble() : null);
    }

    Loan get(UUID id, String owner) {
        Loan row = db.sql("select * from loan where reference=?").param(id).query(Loan.class).optional()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        if (owner != null && !owner.equals(row.ownerId())) throw new ResponseStatusException(FORBIDDEN);
        return row;
    }

    @Transactional
    public Loan create(Owner owner, BigDecimal amount, Integer months, String channel, UUID reference) {
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2 || amount.precision() - amount.scale() > 12
                || months == null || months < 1 || months > 360) throw new ResponseStatusException(BAD_REQUEST);
        db.sql("""
                insert into loan(reference, owner_id, applicant, amount, months, channel, status, submitted_at)
                values (?, ?, ?, ?, ?, ?, 'EN_ATTENTE', current_timestamp)
                """).params(reference, owner.ownerId(), owner.applicant(), amount, months, channel).update();
        return get(reference, owner.ownerId());
    }

    @Transactional
    public Loan decide(UUID id, String status, String reason, String advisor) {
        if (!("ACCEPTEE".equals(status) || "REFUSEE".equals(status)) || reason == null
                || reason.isBlank() || reason.length() > 500) throw new ResponseStatusException(BAD_REQUEST);
        int count = db.sql("""
                update loan set status=?, reason=?, advisor=?, decided_at=current_timestamp
                where reference=? and status='EN_ATTENTE'
                """).params(status, reason.strip(), advisor, id).update();
        if (count == 0) {
            get(id, null);
            throw new ResponseStatusException(CONFLICT, "Décision déjà enregistrée");
        }
        return get(id, null);
    }

    @Transactional
    public Pairing issue(Owner owner) {
        var pairing = new Pairing(UUID.randomUUID(), Instant.now().plusSeconds(300));
        db.sql("delete from pairing where owner_id=? or expires_at<=current_timestamp").param(owner.ownerId()).update();
        db.sql("insert into pairing values (?,?,?,?)")
                .params(pairing.code(), owner.ownerId(), owner.applicant(), pairing.expiresAt()).update();
        return pairing;
    }

    @Transactional
    public void unlink(String owner) {
        db.sql("delete from pairing where owner_id=?").param(owner).update();
        db.sql("delete from telegram_link where owner_id=?").param(owner).update();
    }

    boolean linked(String owner) {
        return db.sql("select count(*) from telegram_link where owner_id=?").param(owner).query(Integer.class).single() > 0;
    }

    @Transactional
    public boolean bind(long chat, UUID code) {
        var owner = db.sql("select owner_id, applicant from pairing where code=? and expires_at>current_timestamp for update")
                .param(code).query(Owner.class).optional();
        if (owner.isEmpty()) return false;
        unlink(owner.get().ownerId());
        db.sql("delete from telegram_link where chat_id=?").param(chat).update();
        db.sql("insert into telegram_link values (?,?,?,?)")
                .params(chat, UUID.randomUUID(), owner.get().ownerId(), owner.get().applicant()).update();
        return true;
    }

    Optional<Link> link(long chat) {
        return db.sql("select binding, owner_id, applicant from telegram_link where chat_id=? for update")
                .param(chat).query(Link.class).optional();
    }

    @Transactional
    public String telegram(long chat, UUID binding, UUID reference, BigDecimal amount, int months) {
        var current = link(chat).filter(l -> l.binding().equals(binding));
        if (current.isEmpty()) return "Association modifiée. Recommencez avec /credit.";
        Link link = current.get();
        // The same confirmed draft may be delivered twice after a network failure.
        if (db.sql("select count(*) from loan where reference=? and owner_id=?")
                .params(reference, link.ownerId()).query(Integer.class).single() == 0) {
            create(new Owner(link.ownerId(), link.applicant()), amount, months, "TELEGRAM", reference);
        }
        return "Demande enregistrée. Référence " + reference;
    }
}
