package com.cartati.issuer.service;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.cartati.commons.money.Money;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.commons.transaction.TransactionStatus;
import com.cartati.issuer.domain.Authorization;
import com.cartati.issuer.domain.Card;
import com.cartati.issuer.repository.AuthorizationRepository;

/**
 * Règles de décision communes à l'autorisation directe et à la fin du 3D Secure (après l'OTP).
 * Toujours appelé dans la transaction de l'appelant (MANDATORY), avec la carte verrouillée : les contrôles et la
 * pose de la provision forment un tout atomique (une carte qui expire ou se bloque pendant la décision est vue).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
public class AuthorizationDecision {

    /** Statuts qui consomment les plafonds : l'argent a été (ou va être) dépensé. ANNULEE et REFUSEE non. */
    static final Set<TransactionStatus> SPENDING = EnumSet.of(TransactionStatus.AUTORISEE, TransactionStatus.CAPTUREE,
            TransactionStatus.REMBOURSEE);

    private final AuthorizationRepository authorizationRepository;
    private final LedgerWriter ledgerWriter;
    private final AuthorizationCodeGenerator codeGenerator;
    private final Clock clock;

    public AuthorizationDecision(AuthorizationRepository authorizationRepository, LedgerWriter ledgerWriter,
                                 AuthorizationCodeGenerator codeGenerator, Clock clock) {
        this.authorizationRepository = authorizationRepository;
        this.ledgerWriter = ledgerWriter;
        this.codeGenerator = codeGenerator;
        this.clock = clock;
    }

    /**
     * Contrôles de la carte, dans l'ordre du contrat : bloquée (ou clôturée), expirée, plafond jour puis mois.
     * Le solde n'est PAS lu ici : il est contrôlé par l'UPDATE conditionnel de {@link #provision} (c'est aussi ce
     * qui interdit tout découvert sur une prépayée).
     */
    public Optional<RefusalCode> cardRefusal(Card card, Money amount) {
        if (card.isBlocked() || card.isClosed()) {
            return Optional.of(RefusalCode.CARTE_BLOQUEE);
        }
        ZonedDateTime now = clock.instant().atZone(ZoneOffset.UTC);
        if (card.isExpiredAt(YearMonth.from(now))) {
            return Optional.of(RefusalCode.CARTE_EXPIREE);
        }
        Instant startOfDay = now.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant startOfMonth = now.toLocalDate().withDayOfMonth(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        if (exceeds(card, startOfDay, amount, card.getDailyLimit())
                || exceeds(card, startOfMonth, amount, card.getMonthlyLimit())) {
            return Optional.of(RefusalCode.PLAFOND_DEPASSE);
        }
        return Optional.empty();
    }

    /**
     * Décision finale : contrôles de la carte, puis provision par UPDATE conditionnel atomique et mouvement HOLD.
     * Aucune ligne mise à jour = SOLDE_INSUFFISANT. L'autorisation sort AUTORISEE ou REFUSEE.
     */
    public void provision(Authorization authorization, Card card) {
        Optional<RefusalCode> refusal = cardRefusal(card, authorization.getAmount());
        if (refusal.isPresent()) {
            authorization.refuse(refusal.get(), clock.instant());
            return;
        }
        boolean held = ledgerWriter.hold(card.getAccountId(), authorization.getAmount(),
                authorization.getTransactionId());
        if (held) {
            authorization.authorize(codeGenerator.next(), clock.instant());
        } else {
            authorization.refuse(RefusalCode.SOLDE_INSUFFISANT, clock.instant());
        }
    }

    private boolean exceeds(Card card, Instant since, Money amount, Money limit) {
        Money used = Money.ofCents(authorizationRepository.sumAmountSince(card.getId(), since, SPENDING));
        return used.plus(amount).isGreaterThan(limit);
    }
}
