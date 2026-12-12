package com.cartati.issuer.dto;

import java.time.Instant;
import java.util.UUID;

/** Identique à chaque rejeu de la même requête (construite depuis le mouvement du ledger, pas depuis le solde). */
public record DepositResponse(
        UUID depositId,
        UUID accountId,
        long amount,
        Instant depositedAt
) {
}
