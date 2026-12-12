package com.cartati.issuer.web;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.cartati.issuer.dto.BlockCardRequest;
import com.cartati.issuer.dto.CardLimitsRequest;
import com.cartati.issuer.dto.CardResponse;
import com.cartati.issuer.dto.IssueCardRequest;
import com.cartati.issuer.dto.IssuedCardResponse;
import com.cartati.issuer.service.CardService;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/issuer")
@Tag(name = "Cartes")
public class CardController {

    private final CardService cardService;

    public CardController(CardService cardService) {
        this.cardService = cardService;
    }

    @PostMapping("/cards")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT')")
    @Operation(summary = "Émettre une carte classique : seule réponse contenant le PAN complet et le CVV (no-store)")
    public ResponseEntity<IssuedCardResponse> issue(@Valid @RequestBody IssueCardRequest request) {
        IssuedCardResponse issued = cardService.issueClassic(request);
        return ResponseEntity.created(URI.create("/api/issuer/cards/" + issued.card().id()))
                .cacheControl(CacheControl.noStore())
                .body(issued);
    }

    @GetMapping("/cards/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT', 'CLIENT')")
    @Operation(summary = "Consulter une carte (PAN masqué)")
    public CardResponse findById(@PathVariable UUID id) {
        return cardService.findById(id);
    }

    @GetMapping("/accounts/{accountId}/cards")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT', 'CLIENT')")
    @Operation(summary = "Cartes d'un compte (PAN masqués)")
    public List<CardResponse> findByAccount(@PathVariable UUID accountId) {
        return cardService.findByAccount(accountId);
    }

    @PostMapping("/cards/{id}/block")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT', 'CLIENT')")
    @Operation(summary = "Bloquer (TEMPORARY) ou mettre en opposition (LOST, STOLEN) ; idempotent")
    public CardResponse block(@PathVariable UUID id, @Valid @RequestBody BlockCardRequest request) {
        return cardService.block(id, request.reason());
    }

    @PostMapping("/cards/{id}/unblock")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT', 'CLIENT')")
    @Operation(summary = "Lever un blocage temporaire (409 OPPOSITION_DEFINITIVE après perte ou vol)")
    public CardResponse unblock(@PathVariable UUID id) {
        return cardService.unblock(id);
    }

    @PutMapping("/cards/{id}/limits")
    @PreAuthorize("hasAnyRole('ADMIN', 'AGENT', 'CLIENT')")
    @Operation(summary = "Modifier les plafonds jour/mois (centimes), dans les maximums de la banque")
    public CardResponse changeLimits(@PathVariable UUID id, @Valid @RequestBody CardLimitsRequest request) {
        return cardService.changeLimits(id, request);
    }
}
