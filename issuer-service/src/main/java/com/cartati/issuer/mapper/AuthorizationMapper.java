package com.cartati.issuer.mapper;

import org.springframework.stereotype.Component;

import com.cartati.issuer.domain.Authorization;
import com.cartati.issuer.dto.IssuerAuthorizationResponse;

/** La réponse est entièrement reconstruite depuis l'autorisation stockée : un rejeu renvoie la même décision. */
@Component
public class AuthorizationMapper {

    public IssuerAuthorizationResponse toResponse(Authorization authorization) {
        return new IssuerAuthorizationResponse(authorization.getTransactionId(), authorization.getStatus(),
                authorization.getRefusalCode(), authorization.getPendingReason(),
                authorization.getAuthorizationCode(), authorization.getAmount().toCents(),
                authorization.getMaskedPan(), null, null, authorization.getRespondedAt());
    }
}
