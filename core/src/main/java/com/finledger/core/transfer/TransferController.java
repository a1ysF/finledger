package com.finledger.core.transfer;

import com.finledger.core.account.AccountNotFoundException;
import com.finledger.core.money.InvalidAmountException;
import com.finledger.core.money.Money;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** HTTP in and out for money movement. No business rules here. */
@RestController
@RequestMapping("/api/v1")
class TransferController {

    private final TransferService transferService;

    TransferController(TransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping("/deposits")
    ResponseEntity<TransferResponse> deposit(@Valid @RequestBody DepositRequest request) {
        Transfer transfer = transferService.deposit(request.accountId(), Money.parse(request.amount()));
        return ResponseEntity.status(HttpStatus.CREATED).body(TransferResponse.from(transfer));
    }

    @PostMapping("/withdrawals")
    ResponseEntity<TransferResponse> withdraw(@Valid @RequestBody WithdrawalRequest request) {
        Transfer transfer = transferService.withdraw(request.accountId(), Money.parse(request.amount()));
        return ResponseEntity.status(HttpStatus.CREATED).body(TransferResponse.from(transfer));
    }

    @PostMapping("/transfers")
    ResponseEntity<TransferResponse> pay(@Valid @RequestBody TransferRequest request) {
        Transfer transfer = transferService.pay(
                request.fromAccountId(), request.toAccountId(), Money.parse(request.amount()));
        return ResponseEntity.status(HttpStatus.CREATED).body(TransferResponse.from(transfer));
    }

    // Errors → Problem Details with a stable reasonCode. These handlers move to one
    // global handler in Build 08, which also gives every other error a reasonCode.

    /** Valid request, but a business rule says no. */
    @ExceptionHandler(InsufficientFundsException.class)
    ProblemDetail insufficientFunds(InsufficientFundsException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, e, InsufficientFundsException.REASON_CODE);
    }

    /** The request itself is wrong: nothing was looked up or written. */
    @ExceptionHandler(InvalidAmountException.class)
    ProblemDetail invalidAmount(InvalidAmountException e) {
        return problem(HttpStatus.BAD_REQUEST, e, InvalidAmountException.REASON_CODE);
    }

    @ExceptionHandler(AccountNotFoundException.class)
    ProblemDetail accountNotFound(AccountNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, e, "ACCOUNT_NOT_FOUND");
    }

    @ExceptionHandler(SameAccountException.class)
    ProblemDetail sameAccount(SameAccountException e) {
        return problem(HttpStatus.BAD_REQUEST, e, SameAccountException.REASON_CODE);
    }

    @ExceptionHandler(SystemAccountNotAllowedException.class)
    ProblemDetail systemAccountNotAllowed(SystemAccountNotAllowedException e) {
        return problem(HttpStatus.BAD_REQUEST, e, SystemAccountNotAllowedException.REASON_CODE);
    }

    private static ProblemDetail problem(HttpStatus status, RuntimeException e, String reasonCode) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
        problem.setProperty("reasonCode", reasonCode);
        return problem;
    }
}
