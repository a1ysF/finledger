package com.finledger.core.ledger;

import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * HTTP in and out for statements. It lives in the ledger feature, not in AccountController,
 * so the account package doesn't depend on the ledger package (ledger already uses accounts).
 */
@RestController
class StatementController {

    private final StatementService statements;

    StatementController(StatementService statements) {
        this.statements = statements;
    }

    @GetMapping("/api/v1/accounts/{id}/statement")
    StatementResponse statement(@PathVariable UUID id,
                                @RequestParam(defaultValue = "0") int page,
                                @RequestParam(defaultValue = "20") int size) {
        return statements.statement(id, page, size);
    }
}
