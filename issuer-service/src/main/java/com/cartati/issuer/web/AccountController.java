package com.cartati.issuer.web;

import java.net.URI;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.cartati.issuer.dto.AccountResponse;
import com.cartati.issuer.dto.DepositRequest;
import com.cartati.issuer.dto.DepositResponse;
import com.cartati.issuer.dto.LedgerEntryResponse;
import com.cartati.issuer.dto.PageResponse;
import com.cartati.issuer.service.CardholderService;
import com.cartati.issuer.service.DepositService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/issuer/accounts")
@Tag(name = "Comptes")
public class AccountController {

    /** Même en-tête que les autres réponses idempotentes de l'émetteur (contrat issuer.yaml). */
    static final String IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private final CardholderService cardholderService;
    private final DepositService depositService;

    public AccountController(CardholderService cardholderService, DepositService depositService) {
        this.cardholderService = cardholderService;
        this.depositService = depositService;
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT', 'CLIENT')")
    @Operation(summary = "Soldes d'un compte (en centimes) : le client ne voit que les siens")
    public AccountResponse findById(@PathVariable UUID id) {
        return cardholderService.findAccount(id);
    }

    @GetMapping("/{id}/ledger")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT', 'CLIENT')")
    @Operation(summary = "Mouvements du compte, du plus récent au plus ancien")
    public PageResponse<LedgerEntryResponse> ledger(@PathVariable UUID id,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        // Bornes du contrat (page >= 0, 1 <= size <= 100) appliquées plutôt que refusées
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.clamp(size, 1, 100),
                Sort.by(Sort.Direction.DESC, "createdAt"));
        return cardholderService.ledger(id, pageable);
    }

    @PostMapping("/{id}/deposits")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    @Operation(summary = "Versement au guichet, idempotent sur depositId (201, puis 200 + Idempotent-Replayed)")
    public ResponseEntity<DepositResponse> deposit(@PathVariable UUID id, @Valid @RequestBody DepositRequest request) {
        DepositService.Result result = depositService.deposit(id, request);
        if (result.replayed()) {
            return ResponseEntity.status(HttpStatus.OK).header(IDEMPOTENT_REPLAYED, "true").body(result.response());
        }
        return ResponseEntity.created(URI.create("/api/issuer/accounts/" + id + "/ledger"))
                .body(result.response());
    }
}
