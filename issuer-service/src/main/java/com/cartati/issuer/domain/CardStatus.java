package com.cartati.issuer.domain;

/**
 * ACTIVE : utilisable · BLOCKED : toute autorisation est refusée avec CARTE_BLOQUEE · CLOSED : clôturée
 * (prépayée remboursée), définitif, refusée avec CARTE_BLOQUEE.
 */
public enum CardStatus {
    ACTIVE, BLOCKED, CLOSED
}
