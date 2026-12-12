package com.cartati.issuer.dto;

import java.time.Instant;
import java.util.UUID;

/** Identique à chaque rejeu de la même recharge (construite depuis le ledger). Montant en centimes. */
public record TopupResponse(
        UUID topupId,
        UUID cardId,
        UUID accountId,
        UUID sourceAccountId,
        long amount,
        Instant toppedUpAt
) {
}
