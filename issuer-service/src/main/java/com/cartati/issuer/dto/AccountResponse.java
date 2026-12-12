package com.cartati.issuer.dto;

import java.time.Instant;
import java.util.UUID;

/** Soldes en centimes (règle CARTATI : long dans le JSON). */
public record AccountResponse(
        UUID id,
        UUID cardholderId,
        String currency,
        long available,
        long held,
        Instant createdAt
) {
}
