package com.cartati.issuer.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.YearMonth;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cartati.commons.card.PanMasker;
import com.cartati.commons.money.Money;
import com.cartati.commons.transaction.RefusalCode;
import com.cartati.issuer.crypto.CardDigests;
import com.cartati.issuer.domain.Authorization;
import com.cartati.issuer.domain.Card;
import com.cartati.issuer.dto.CardData;
import com.cartati.issuer.dto.IssuerAuthorizationRequest;
import com.cartati.issuer.dto.IssuerAuthorizationResponse;
import com.cartati.issuer.exception.CardNotFoundException;
import com.cartati.issuer.exception.IdempotencyConflictException;
import com.cartati.issuer.exception.TransactionNotFoundException;
import com.cartati.issuer.mapper.AuthorizationMapper;
import com.cartati.issuer.repository.AuthorizationRepository;
import com.cartati.issuer.repository.CardRepository;
import com.cartati.issuer.repository.ReversalTombstoneRepository;
import com.cartati.issuer.repository.TransactionLock;

/**
 * Décision d'autorisation, idempotente sur {@code transactionId}.
 * <ol>
 *   <li>verrou du transactionId : un doublon (retry du switch) attend la fin du premier traitement ;</li>
 *   <li>décision déjà prise : elle est rejouée (même réponse, aucun nouveau débit) ;</li>
 *   <li>pierre tombale (reversal arrivé avant) : REFUSEE sans débit ;</li>
 *   <li>carte inconnue : 404 CARTE_INCONNUE ; données de carte fausses (CVV, expiration) : FRAUDE_SUSPECTEE ;</li>
 *   <li>carte bloquée, expirée, plafonds, puis provision atomique (voir {@link AuthorizationDecision}).</li>
 * </ol>
 * Le PAN clair ne sert qu'à calculer son empreinte et sa forme masquée ; il n'est ni stocké ni journalisé.
 */
@Service
@Transactional(readOnly = true)
public class AuthorizationService {

    private static final Logger log = LoggerFactory.getLogger(AuthorizationService.class);

    private final AuthorizationRepository authorizationRepository;
    private final CardRepository cardRepository;
    private final ReversalTombstoneRepository tombstoneRepository;
    private final TransactionLock transactionLock;
    private final AuthorizationDecision decision;
    private final CardDigests digests;
    private final AuthorizationMapper mapper;
    private final Clock clock;

    public AuthorizationService(AuthorizationRepository authorizationRepository, CardRepository cardRepository,
                                ReversalTombstoneRepository tombstoneRepository, TransactionLock transactionLock,
                                AuthorizationDecision decision, CardDigests digests, AuthorizationMapper mapper,
                                Clock clock) {
        this.authorizationRepository = authorizationRepository;
        this.cardRepository = cardRepository;
        this.tombstoneRepository = tombstoneRepository;
        this.transactionLock = transactionLock;
        this.decision = decision;
        this.digests = digests;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** Décision et réponse ; {@code replayed} : réponse stockée d'une demande déjà traitée. */
    public record Result(IssuerAuthorizationResponse response, boolean replayed) {
    }

    @Transactional
    public Result authorize(IssuerAuthorizationRequest request) {
        UUID transactionId = request.transactionId();
        String panHash = digests.panHash(request.card().pan());
        String requestHash = requestHash(request, panHash);

        transactionLock.lock(transactionId);
        Optional<Authorization> existing = authorizationRepository.findById(transactionId);
        if (existing.isPresent()) {
            return replay(existing.get(), requestHash);
        }

        Authorization.Request described = describe(request, requestHash);
        if (tombstoneRepository.existsById(transactionId)) {
            Authorization refused = Authorization.tombstoned(described, RefusalCode.BANQUE_INDISPONIBLE, clock.instant());
            authorizationRepository.saveAndFlush(refused);
            log.warn("Autorisation {} refusée : un reversal a déjà été reçu (pierre tombale), aucun débit",
                    transactionId);
            return new Result(mapper.toResponse(refused), false);
        }

        Card card = cardRepository.findByPanHashForUpdate(panHash).orElseThrow(CardNotFoundException::new);
        Authorization authorization = Authorization.create(described, card, clock.instant());
        Optional<RefusalCode> credentials = credentialsRefusal(card, request.card());
        if (credentials.isPresent()) {
            authorization.refuse(credentials.get(), clock.instant());
        } else {
            decision.provision(authorization, card);
        }
        authorizationRepository.saveAndFlush(authorization);
        logDecision(authorization);
        return new Result(mapper.toResponse(authorization), false);
    }

    /** Dernier état connu (le switch le consulte après une réponse perdue). */
    public IssuerAuthorizationResponse findByTransactionId(UUID transactionId) {
        return authorizationRepository.findById(transactionId).map(mapper::toResponse)
                .orElseThrow(TransactionNotFoundException::new);
    }

    private Result replay(Authorization authorization, String requestHash) {
        if (!authorization.isSameRequest(requestHash)) {
            throw new IdempotencyConflictException();
        }
        log.info("Autorisation {} déjà décidée ({}) : réponse rejouée", authorization.getTransactionId(),
                authorization.getStatus());
        return new Result(mapper.toResponse(authorization), true);
    }

    /**
     * La date d'expiration doit être celle de la carte et le CVV, s'il est fourni, doit correspondre : sinon les
     * données ont été devinées ou volées (FRAUDE_SUSPECTEE). Une carte réellement expirée a sa vraie date et
     * reçoit CARTE_EXPIREE plus loin.
     */
    private Optional<RefusalCode> credentialsRefusal(Card card, CardData data) {
        boolean expiryMatches = card.getExpiry().equals(YearMonth.of(data.expiryYear(), data.expiryMonth()));
        boolean cvvMatches = data.cvv() == null || digests.cvvMatches(data.pan(), data.cvv(), card.getCvvHash());
        return expiryMatches && cvvMatches ? Optional.empty() : Optional.of(RefusalCode.FRAUDE_SUSPECTEE);
    }

    private Authorization.Request describe(IssuerAuthorizationRequest request, String requestHash) {
        return new Authorization.Request(request.transactionId(), Money.ofCents(request.amount()),
                request.currencyOrDefault(), request.channel(), request.merchantId(), request.merchantName(),
                request.merchantCountry(), PanMasker.mask(request.card().pan()), requestHash, request.requestedAt());
    }

    /** Empreinte de ce qui définit la demande (carte, montant, devise, canal, commerçant), sans PAN en clair. */
    private static String requestHash(IssuerAuthorizationRequest request, String panHash) {
        String canonical = String.join("|", panHash, String.valueOf(request.amount()), request.currencyOrDefault(),
                request.channel().name(), request.merchantId(),
                request.card().expiryMonth() + "/" + request.card().expiryYear());
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }

    private static void logDecision(Authorization authorization) {
        log.info("Autorisation {} : {}{} pour {} MAD, carte {}, commerçant {}", authorization.getTransactionId(),
                authorization.getStatus(),
                authorization.getRefusalCode() == null ? "" : " (" + authorization.getRefusalCode() + ")",
                authorization.getAmount(), authorization.getMaskedPan(), authorization.getMerchantId());
    }
}
