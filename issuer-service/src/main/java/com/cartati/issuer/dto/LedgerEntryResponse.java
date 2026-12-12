package com.cartati.issuer.dto;

import java.time.Instant;
import java.util.UUID;

import com.cartati.issuer.domain.LedgerEntryType;

public record LedgerEntryResponse(
        UUID id,
        LedgerEntryType type,
        long amount,
        UUID operationId,
        UUID transactionId,
        Instant createdAt
) {
}
