package com.cartati.issuer.domain;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.cartati.commons.money.Money;

/**
 * Compte du porteur. Les soldes ({@code available}, {@code held}) sont en centimes et ne sont JAMAIS écrits par
 * JPA après la création ({@code updatable = false}) : ils ne changent que par les UPDATE conditionnels atomiques
 * d'{@link com.cartati.issuer.repository.AccountRepository}, accompagnés d'une écriture au ledger.
 * Pas de {@code @Version} : aucune modification de l'entité ne passe par Hibernate.
 */
@Entity
@Table(name = "accounts")
public class Account {

    public static final String CURRENCY = "MAD";

    @Id
    private UUID id;

    @Column(name = "cardholder_id", nullable = false, updatable = false)
    private UUID cardholderId;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    /** Solde disponible, en centimes. */
    @Column(nullable = false, updatable = false)
    private long available;

    /** Provisions posées par les autorisations non encore capturées, en centimes. */
    @Column(nullable = false, updatable = false)
    private long held;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected Account() {
        // requis par JPA
    }

    /** Un compte s'ouvre toujours vide, en MAD : l'argent n'arrive que par un mouvement inscrit au ledger. */
    public static Account open(UUID cardholderId) {
        Account account = new Account();
        account.id = UUID.randomUUID();
        account.cardholderId = cardholderId;
        account.currency = CURRENCY;
        account.available = 0;
        account.held = 0;
        account.createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        return account;
    }

    public UUID getId() {
        return id;
    }

    public UUID getCardholderId() {
        return cardholderId;
    }

    public String getCurrency() {
        return currency;
    }

    public Money getAvailable() {
        return Money.ofCents(available);
    }

    public Money getHeld() {
        return Money.ofCents(held);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
