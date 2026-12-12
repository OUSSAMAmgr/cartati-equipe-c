package com.cartati.issuer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.YearMonth;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.cartati.commons.money.Money;
import com.cartati.commons.transaction.IllegalTransitionException;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;

class AuthorizationTest {

    private static final Instant NOW = Instant.parse("2026-12-12T10:15:30Z");

    @Test
    void a_tombstoned_authorization_is_refused_without_card() {
        Authorization authorization = Authorization.tombstoned(request(), RefusalCode.BANQUE_INDISPONIBLE, NOW);
        assertThat(authorization.getStatus()).isEqualTo(TransactionStatus.REFUSEE);
        assertThat(authorization.getRefusalCode()).isEqualTo(RefusalCode.BANQUE_INDISPONIBLE);
        assertThat(authorization.getCardId()).isNull();
    }

    @Test
    void awaiting_an_otp_keeps_the_authorization_pending_until_the_decision() {
        Authorization authorization = pending();
        authorization.awaitOtp(NOW);
        assertThat(authorization.isAwaitingOtp()).isTrue();

        authorization.authorize("A1B2C3", NOW.plusSeconds(30));
        assertThat(authorization.getStatus()).isEqualTo(TransactionStatus.AUTORISEE);
        assertThat(authorization.getPendingReason()).isNull();
        assertThat(authorization.getRespondedAt()).isEqualTo(NOW.plusSeconds(30));
    }

    @Test
    void a_decided_authorization_cannot_be_decided_again() {
        Authorization authorization = pending();
        authorization.refuse(RefusalCode.SOLDE_INSUFFISANT, NOW);

        assertThatThrownBy(() -> authorization.authorize("A1B2C3", NOW))
                .isInstanceOf(IllegalTransitionException.class);
        assertThatThrownBy(() -> authorization.awaitOtp(NOW)).isInstanceOf(IllegalStateException.class);
        assertThat(authorization.getRefusalCode()).isEqualTo(RefusalCode.SOLDE_INSUFFISANT);
    }

    @Test
    void the_replayed_request_must_be_the_same() {
        Authorization authorization = pending();
        assertThat(authorization.isSameRequest("hash")).isTrue();
        assertThat(authorization.isSameRequest("autre")).isFalse();
    }

    private static Authorization pending() {
        Card card = Card.issueClassic(UUID.randomUUID(), UUID.randomUUID(),
                new Card.ProtectedPan(new byte[] {1}, "pan-hash", "453210******1234", "cvv-hash"),
                YearMonth.of(2029, 12), Money.ofCents(500_000), Money.ofCents(2_000_000));
        Authorization authorization = Authorization.create(request(), card, NOW);
        assertThat(authorization.getStatus()).isEqualTo(TransactionStatus.EN_ATTENTE);
        assertThat(authorization.getAccountId()).isEqualTo(card.getAccountId());
        return authorization;
    }

    private static Authorization.Request request() {
        return new Authorization.Request(UUID.randomUUID(), Money.ofCents(1250), "MAD", Channel.POS, "M-1", null,
                null, "453210******1234", "hash", NOW);
    }
}
