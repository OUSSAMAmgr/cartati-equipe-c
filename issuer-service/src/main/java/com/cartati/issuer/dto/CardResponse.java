package com.cartati.issuer.dto;

import java.time.Instant;
import java.util.UUID;

import com.cartati.issuer.domain.BlockReason;
import com.cartati.issuer.domain.CardStatus;
import com.cartati.issuer.domain.CardType;

/** Vue d'une carte : PAN masqué uniquement. Plafonds en centimes. Le solde d'une prépayée est celui de son compte. */
public record CardResponse(
        UUID id,
        UUID accountId,
        UUID cardholderId,
        CardType type,
        String maskedPan,
        int expiryMonth,
        int expiryYear,
        CardStatus status,
        BlockReason blockReason,
        Instant blockedAt,
        long dailyLimit,
        long monthlyLimit,
        Instant createdAt,
        Instant closedAt
) {
}
