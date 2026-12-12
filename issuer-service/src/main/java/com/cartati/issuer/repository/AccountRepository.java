package com.cartati.issuer.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.cartati.issuer.domain.Account;

/**
 * Les soldes ne changent QUE par ces UPDATE atomiques : la base fait le calcul et le contrôle sous le verrou de
 * la ligne, deux mouvements simultanés ne peuvent donc ni se perdre ni rendre le compte négatif.
 * Chaque appel s'accompagne d'une écriture au ledger dans la même transaction (appelant {@code @Transactional}).
 */
public interface AccountRepository extends JpaRepository<Account, UUID> {

    List<Account> findByCardholderIdOrderByCreatedAt(UUID cardholderId);

    /** Crédit du disponible (versement, remboursement, recharge). Renvoie 1, ou 0 si le compte n'existe pas. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE accounts SET available = available + :amount WHERE id = :id", nativeQuery = true)
    int credit(@Param("id") UUID id, @Param("amount") long amount);

    /**
     * Pose d'une provision : le disponible baisse et la provision monte, SEULEMENT si le disponible suffit.
     * Contrôle et écriture en une instruction sous le verrou de la ligne (pas de lire-vérifier-écrire) :
     * deux autorisations simultanées ne peuvent pas dépenser le même argent.
     * Renvoie 1 si la provision est posée, 0 si le solde est insuffisant.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE accounts SET available = available - :amount, held = held + :amount "
            + "WHERE id = :id AND available >= :amount", nativeQuery = true)
    int hold(@Param("id") UUID id, @Param("amount") long amount);

    /**
     * Libération d'une provision (reversal, annulation) : la provision baisse et le disponible remonte, SEULEMENT
     * si la provision du compte la couvre. Renvoie 1, ou 0 si la provision manque (incohérence, jamais attendue).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "UPDATE accounts SET available = available + :amount, held = held - :amount "
            + "WHERE id = :id AND held >= :amount", nativeQuery = true)
    int release(@Param("id") UUID id, @Param("amount") long amount);
}
