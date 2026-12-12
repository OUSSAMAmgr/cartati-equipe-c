package com.cartati.issuer.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.cartati.issuer.domain.Card;

public interface CardRepository extends JpaRepository<Card, UUID> {

    /** Recherche par empreinte HMAC du PAN (index unique) : l'autorisation ne déchiffre jamais toute la table. */
    Optional<Card> findByPanHash(String panHash);

    boolean existsByPanHash(String panHash);

    List<Card> findByAccountIdOrderByCreatedAt(UUID accountId);
}
