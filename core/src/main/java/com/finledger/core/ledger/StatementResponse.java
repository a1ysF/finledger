package com.finledger.core.ledger;

import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;

/**
 * One page of an Account's statement, newest line first. Our own record, not Spring's Page:
 * the API speaks DTOs only (rule 9), and Page's JSON has fields that change between versions.
 */
public record StatementResponse(
        UUID accountId,
        int page,
        int size,
        long totalLines,
        int totalPages,
        List<StatementLineResponse> lines) {

    static StatementResponse from(UUID accountId, Page<LedgerLine> page) {
        return new StatementResponse(
                accountId,
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.getContent().stream().map(StatementLineResponse::from).toList());
    }
}
