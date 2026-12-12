package com.cartati.issuer.dto;

import java.util.UUID;

/** Carte clôturée et solde remboursé (centimes, 0 si rien à rembourser) ; identique à chaque rejeu. */
public record CardClosureResponse(
        CardResponse card,
        long refundedAmount,
        UUID refundAccountId
) {
}
