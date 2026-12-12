package com.cartati.issuer.service;

import java.time.Clock;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cartati.commons.card.PanMasker;
import com.cartati.commons.money.Money;
import com.cartati.issuer.config.IssuerProperties;
import com.cartati.issuer.crypto.CardDigests;
import com.cartati.issuer.crypto.PanCipher;
import com.cartati.issuer.crypto.PanGenerator;
import com.cartati.issuer.domain.Account;
import com.cartati.issuer.domain.BlockReason;
import com.cartati.issuer.domain.Card;
import com.cartati.issuer.dto.CardLimitsRequest;
import com.cartati.issuer.dto.CardResponse;
import com.cartati.issuer.dto.IssueCardRequest;
import com.cartati.issuer.dto.IssuedCardResponse;
import com.cartati.issuer.exception.AccountNotFoundException;
import com.cartati.issuer.exception.CardNotFoundException;
import com.cartati.issuer.mapper.CardMapper;
import com.cartati.issuer.repository.AccountRepository;
import com.cartati.issuer.repository.CardRepository;
import com.cartati.issuer.repository.CardholderRepository;
import com.cartati.issuer.security.CurrentCaller;

/**
 * Cycle de vie des cartes classiques : émission, consultation, blocage/opposition, plafonds.
 * Le PAN clair n'existe qu'en mémoire pendant l'émission ; il est chiffré, hashé et masqué avant toute
 * persistance, et n'est JAMAIS journalisé (seulement la forme masquée).
 */
@Service
@Transactional(readOnly = true)
public class CardService {

    private static final Logger log = LoggerFactory.getLogger(CardService.class);
    private static final int MAX_PAN_ATTEMPTS = 5;

    private final CardRepository cardRepository;
    private final AccountRepository accountRepository;
    private final CardholderRepository cardholderRepository;
    private final CardholderService cardholderService;
    private final PanGenerator panGenerator;
    private final PanCipher panCipher;
    private final CardDigests digests;
    private final IssuerProperties properties;
    private final CardMapper mapper;
    private final CurrentCaller caller;
    private final Clock clock;

    public CardService(CardRepository cardRepository, AccountRepository accountRepository,
                       CardholderRepository cardholderRepository, CardholderService cardholderService,
                       PanGenerator panGenerator, PanCipher panCipher, CardDigests digests,
                       IssuerProperties properties, CardMapper mapper, CurrentCaller caller, Clock clock) {
        this.cardRepository = cardRepository;
        this.accountRepository = accountRepository;
        this.cardholderRepository = cardholderRepository;
        this.cardholderService = cardholderService;
        this.panGenerator = panGenerator;
        this.panCipher = panCipher;
        this.digests = digests;
        this.properties = properties;
        this.mapper = mapper;
        this.caller = caller;
        this.clock = clock;
    }

    @Transactional
    public IssuedCardResponse issueClassic(IssueCardRequest request) {
        Account account = accountRepository.findById(request.accountId()).orElseThrow(AccountNotFoundException::new);
        IssuerProperties.Limits limits = properties.limits();
        Money daily = Money.ofCents(request.dailyLimit() != null ? request.dailyLimit() : limits.defaultDaily());
        Money monthly = Money.ofCents(request.monthlyLimit() != null ? request.monthlyLimit() : limits.defaultMonthly());

        String pan = uniquePan();
        String cvv = panGenerator.newCvv();
        Card.ProtectedPan protectedPan = new Card.ProtectedPan(panCipher.encrypt(pan), digests.panHash(pan),
                PanMasker.mask(pan), digests.cvvHash(pan, cvv));
        YearMonth expiry = YearMonth.now(clock).plusYears(properties.cardValidityYears());

        Card card = Card.issueClassic(account.getId(), account.getCardholderId(), protectedPan, expiry, daily, monthly);
        validateAgainstMaximums(card, daily, monthly);
        cardRepository.save(card);
        log.info("Carte {} émise sur le compte {} : {}, expire {}", card.getId(), account.getId(),
                card.getMaskedPan(), expiry);
        return new IssuedCardResponse(mapper.toResponse(card), pan, cvv);
    }

    public CardResponse findById(UUID cardId) {
        return mapper.toResponse(accessibleCard(cardId));
    }

    public List<CardResponse> findByAccount(UUID accountId) {
        Account account = cardholderService.accessibleAccount(accountId);
        return cardRepository.findByAccountIdOrderByCreatedAt(account.getId()).stream().map(mapper::toResponse).toList();
    }

    @Transactional
    public CardResponse block(UUID cardId, BlockReason reason) {
        Card card = accessibleCard(cardId);
        card.block(reason, clock.instant());
        cardRepository.saveAndFlush(card);
        log.info("Carte {} ({}) bloquée : {}", card.getId(), card.getMaskedPan(), card.getBlockReason());
        return mapper.toResponse(card);
    }

    @Transactional
    public CardResponse unblock(UUID cardId) {
        Card card = accessibleCard(cardId);
        card.unblock();
        cardRepository.saveAndFlush(card);
        log.info("Carte {} ({}) débloquée", card.getId(), card.getMaskedPan());
        return mapper.toResponse(card);
    }

    @Transactional
    public CardResponse changeLimits(UUID cardId, CardLimitsRequest request) {
        Card card = accessibleCard(cardId);
        IssuerProperties.Limits limits = properties.limits();
        card.changeLimits(Money.ofCents(request.dailyLimit()), Money.ofCents(request.monthlyLimit()),
                Money.ofCents(limits.maxDaily()), Money.ofCents(limits.maxMonthly()));
        cardRepository.saveAndFlush(card);
        return mapper.toResponse(card);
    }

    /** Un PAN neuf : en cas (improbable) de collision avec une carte existante, on en tire un autre. */
    private String uniquePan() {
        for (int attempt = 0; attempt < MAX_PAN_ATTEMPTS; attempt++) {
            String pan = panGenerator.newPan(properties.bin());
            if (!cardRepository.existsByPanHash(digests.panHash(pan))) {
                return pan;
            }
        }
        throw new IllegalStateException("Impossible de générer un PAN unique");
    }

    private void validateAgainstMaximums(Card card, Money daily, Money monthly) {
        IssuerProperties.Limits limits = properties.limits();
        card.changeLimits(daily, monthly, Money.ofCents(limits.maxDaily()), Money.ofCents(limits.maxMonthly()));
    }

    /** La carte, si elle existe et si l'appelant y a droit (back-office ou porteur) ; sinon 404 CARTE_INCONNUE. */
    private Card accessibleCard(UUID cardId) {
        Card card = cardRepository.findById(cardId).orElseThrow(CardNotFoundException::new);
        if (caller.isBackOffice()) {
            return card;
        }
        UUID userId = caller.userIdOrNull();
        boolean owner = userId != null && cardholderRepository.findById(card.getCardholderId())
                .map(c -> c.isOwnedBy(userId)).orElse(false);
        if (!owner) {
            throw new CardNotFoundException();
        }
        return card;
    }
}
