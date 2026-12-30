package com.finledger.core.transfer;

import static com.finledger.core.transfer.InvalidIdempotencyKeyException.requireValid;

import com.finledger.core.money.Money;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** HTTP in and out for money movement. No business rules here. */
@RestController
@RequestMapping("/api/v1")
class TransferController {

    /**
     * Read as optional on purpose: a missing header then reaches requireValid and gets the same
     * 400 INVALID_IDEMPOTENCY_KEY as a blank one, instead of Spring's own 400 with no reasonCode.
     */
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final IdempotentTransfers transfers;

    TransferController(IdempotentTransfers transfers) {
        this.transfers = transfers;
    }

    @MoneyEndpoint
    @PostMapping("/deposits")
    ResponseEntity<TransferResponse> deposit(
            @IdempotencyKeyHeader @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
            @Valid @RequestBody DepositRequest request) {
        return respond(transfers.deposit(requireValid(key), request.accountId(), Money.parse(request.amount())));
    }

    @MoneyEndpoint
    @PostMapping("/withdrawals")
    ResponseEntity<TransferResponse> withdraw(
            @IdempotencyKeyHeader @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
            @Valid @RequestBody WithdrawalRequest request) {
        return respond(transfers.withdraw(requireValid(key), request.accountId(), Money.parse(request.amount())));
    }

    @MoneyEndpoint
    @PostMapping("/transfers")
    ResponseEntity<TransferResponse> pay(
            @IdempotencyKeyHeader @RequestHeader(name = IDEMPOTENCY_KEY, required = false) String key,
            @Valid @RequestBody TransferRequest request) {
        return respond(transfers.pay(
                requireValid(key), request.fromAccountId(), request.toAccountId(), Money.parse(request.amount())));
    }

    /** 201 when this request moved the money; 200 when it had already been done (a replay). */
    private static ResponseEntity<TransferResponse> respond(IdempotentTransfers.Outcome outcome) {
        HttpStatus status = outcome.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(TransferResponse.from(outcome.transfer()));
    }
}
