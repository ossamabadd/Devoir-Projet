package ma.ebank.credit;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;

@RestController
@RequestMapping("/api/credit")
class CreditController {
    private final Loans loans;
    CreditController(Loans loans) { this.loans = loans; }

    record Request(BigDecimal amount, Integer months) {}
    record Decision(String status, String reason) {}

    private String scope(Jwt jwt) {
        return jwt.getClaimAsStringList("bank_roles").contains("CONSEILLER") ? null : jwt.getSubject();
    }

    private Loans.Owner owner(Jwt jwt) {
        return new Loans.Owner(jwt.getSubject(), jwt.getClaimAsString("preferred_username"));
    }

    @GetMapping
    List<Loans.Loan> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(required=false) LocalDate from,
                          @RequestParam(required=false) LocalDate to) {
        return loans.list(scope(jwt), from, to);
    }

    @GetMapping("/{id}")
    Loans.Loan detail(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) { return loans.get(id, scope(jwt)); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Loans.Loan submit(@AuthenticationPrincipal Jwt jwt, @RequestBody Request request) {
        return loans.create(owner(jwt), request.amount(), request.months(), "ANGULAR", UUID.randomUUID());
    }

    @PostMapping("/{id}/decision")
    Loans.Loan decide(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id, @RequestBody Decision decision) {
        return loans.decide(id, decision.status(), decision.reason(), jwt.getClaimAsString("preferred_username"));
    }

    @GetMapping("/dashboard")
    Loans.Summary dashboard(@RequestParam(required=false) LocalDate from, @RequestParam(required=false) LocalDate to) {
        return loans.summary(from, to);
    }

    @GetMapping("/telegram")
    Map<String, Boolean> linked(@AuthenticationPrincipal Jwt jwt) {
        return Map.of("linked", loans.linked(jwt.getSubject()));
    }

    @PostMapping("/telegram")
    Loans.Pairing associate(@AuthenticationPrincipal Jwt jwt) { return loans.issue(owner(jwt)); }

    @DeleteMapping("/telegram")
    void unlink(@AuthenticationPrincipal Jwt jwt) { loans.unlink(jwt.getSubject()); }
}
