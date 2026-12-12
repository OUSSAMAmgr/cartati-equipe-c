package com.cartati.issuer.domain;

/**
 * Nature d'un mouvement du grand livre.
 * DEPOSIT : versement au guichet (agent) · HOLD : provision posée par une autorisation · RELEASE : provision
 * libérée (reversal, annulation, reliquat de capture) · CAPTURE : débit définitif · REFUND : remboursement ·
 * TOPUP : recharge d'une carte prépayée.
 */
public enum LedgerEntryType {
    DEPOSIT, HOLD, RELEASE, CAPTURE, REFUND, TOPUP
}
