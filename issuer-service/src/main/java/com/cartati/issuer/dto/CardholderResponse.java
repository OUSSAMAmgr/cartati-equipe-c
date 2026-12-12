package com.cartati.issuer.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CardholderResponse(
        UUID id,
        UUID userId,
        String firstName,
        String lastName,
        String phoneNumber,
        List<AccountResponse> accounts,
        Instant createdAt
) {
}
