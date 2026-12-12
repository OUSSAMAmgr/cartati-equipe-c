package com.cartati.issuer.service;

import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cartati.commons.money.Money;
import com.cartati.issuer.domain.LedgerEntry;
import com.cartati.issuer.domain.LedgerEntryType;
import com.cartati.issuer.exception.AccountNotFoundException;
import com.cartati.issuer.repository.AccountRepository;
import com.cartati.issuer.repository.LedgerEntryRepository;

/**
 * Écritures qui changent un solde : l'UPDATE atomique du compte et le mouvement du ledger, dans UNE transaction.
 * Bean séparé de {@link DepositService} pour que {@code @Transactional} passe par le proxy Spring (jamais
 * d'appel interne) et que l'appelant puisse rattraper la violation d'unicité après le rollback.
 */
@Service
public class LedgerWriter {

    private final AccountRepository accountRepository;
    private final LedgerEntryRepository ledgerRepository;

    public LedgerWriter(AccountRepository accountRepository, LedgerEntryRepository ledgerRepository) {
        this.accountRepository = accountRepository;
        this.ledgerRepository = ledgerRepository;
    }

    /**
     * Inscrit le versement puis crédite le compte. Le mouvement est inséré EN PREMIER : si la même requête est
     * traitée en parallèle, la seconde insertion attend la première sur l'index unique puis échoue
     * (DataIntegrityViolationException), et le compte n'est crédité qu'une fois.
     */
    @Transactional
    public LedgerEntry deposit(UUID accountId, Money amount, UUID depositId) {
        if (!accountRepository.existsById(accountId)) {
            throw new AccountNotFoundException();
        }
        LedgerEntry entry = ledgerRepository.saveAndFlush(LedgerEntry.deposit(accountId, amount, depositId));
        if (accountRepository.credit(accountId, amount.toCents()) != 1) {
            throw new AccountNotFoundException();
        }
        return entry;
    }

    /**
     * Provision d'une autorisation : UPDATE conditionnel du compte puis mouvement HOLD (clé : transactionId).
     * Rejoint la transaction de l'appelant. Renvoie faux, sans rien écrire, si le disponible est insuffisant.
     */
    @Transactional
    public boolean hold(UUID accountId, Money amount, UUID transactionId) {
        if (accountRepository.hold(accountId, amount.toCents()) != 1) {
            return false;
        }
        ledgerRepository.saveAndFlush(LedgerEntry.record(accountId, LedgerEntryType.HOLD, amount, transactionId,
                transactionId));
        return true;
    }

    /**
     * Libération de la provision d'une autorisation : mouvement RELEASE (clé : transactionId, unique) puis UPDATE
     * conditionnel du compte. Rejoint la transaction de l'appelant (qui tient le verrou du transactionId).
     */
    @Transactional
    public void release(UUID accountId, Money amount, UUID transactionId) {
        ledgerRepository.saveAndFlush(LedgerEntry.record(accountId, LedgerEntryType.RELEASE, amount, transactionId,
                transactionId));
        if (accountRepository.release(accountId, amount.toCents()) != 1) {
            throw new IllegalStateException("Provision absente du compte pour la transaction " + transactionId);
        }
    }

    @Transactional(readOnly = true)
    public Optional<LedgerEntry> find(UUID operationId, LedgerEntryType type) {
        return ledgerRepository.findByOperationIdAndType(operationId, type);
    }
}
