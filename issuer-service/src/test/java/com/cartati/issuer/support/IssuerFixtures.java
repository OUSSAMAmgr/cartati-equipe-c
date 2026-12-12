package com.cartati.issuer.support;

import static com.cartati.issuer.support.TestJwt.agent;
import static com.cartati.issuer.support.TestJwt.service;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Mise en place par l'API : porteur, compte alimenté, carte émise (seul moment où PAN et CVV sont connus). */
public final class IssuerFixtures {

    private final MockMvc mvc;
    private final ObjectMapper objectMapper;

    public IssuerFixtures(MockMvc mvc, ObjectMapper objectMapper) {
        this.mvc = mvc;
        this.objectMapper = objectMapper;
    }

    /** Carte émise et ses données sensibles, telles que le porteur les saisit. */
    public record IssuedCard(UUID cardId, UUID accountId, UUID userId, String pan, String cvv, int expiryMonth,
                             int expiryYear) {
    }

    /** Porteur + compte crédité de {@code balance} centimes + carte classique (plafonds par défaut ou donnés). */
    public IssuedCard cardWithBalance(long balance, Long dailyLimit, Long monthlyLimit) throws Exception {
        UUID userId = UUID.randomUUID();
        UUID accountId = openAccount(userId);
        if (balance > 0) {
            deposit(accountId, balance);
        }
        return issueCard(accountId, userId, dailyLimit, monthlyLimit);
    }

    public IssuedCard cardWithBalance(long balance) throws Exception {
        return cardWithBalance(balance, null, null);
    }

    public UUID openAccount(UUID userId) throws Exception {
        String body = mvc.perform(post("/api/issuer/cardholders").with(agent()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userId\":\"" + userId + "\",\"firstName\":\"Salma\",\"lastName\":\"Alaoui\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(json(body).at("/accounts/0/id").asText());
    }

    public void deposit(UUID accountId, long amount) throws Exception {
        mvc.perform(post("/api/issuer/accounts/" + accountId + "/deposits").with(agent())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"depositId\":\"" + UUID.randomUUID() + "\",\"amount\":" + amount + "}"))
                .andExpect(status().isCreated());
    }

    public IssuedCard issueCard(UUID accountId, UUID userId, Long dailyLimit, Long monthlyLimit) throws Exception {
        String limits = dailyLimit == null ? "" : ",\"dailyLimit\":" + dailyLimit + ",\"monthlyLimit\":" + monthlyLimit;
        String body = mvc.perform(post("/api/issuer/cards").with(agent()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"accountId\":\"" + accountId + "\"" + limits + "}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        JsonNode issued = json(body);
        return new IssuedCard(UUID.fromString(issued.at("/card/id").asText()), accountId, userId,
                issued.get("pan").asText(), issued.get("cvv").asText(), issued.at("/card/expiryMonth").asInt(),
                issued.at("/card/expiryYear").asInt());
    }

    /** Corps JSON d'une demande d'autorisation du switch. */
    public static String authorizationBody(UUID transactionId, IssuedCard card, long amount, String channel) {
        return authorizationBody(transactionId, card.pan(), card.cvv(), card.expiryMonth(), card.expiryYear(),
                amount, channel);
    }

    public static String authorizationBody(UUID transactionId, String pan, String cvv, int expiryMonth,
                                           int expiryYear, long amount, String channel) {
        String cvvField = cvv == null ? "" : ",\"cvv\":\"" + cvv + "\"";
        return "{\"transactionId\":\"" + transactionId + "\",\"amount\":" + amount + ",\"currency\":\"MAD\","
                + "\"channel\":\"" + channel + "\",\"merchantId\":\"M-0001\",\"merchantName\":\"Librairie Atlas\","
                + "\"merchantCountry\":\"MA\",\"card\":{\"pan\":\"" + pan + "\",\"expiryMonth\":" + expiryMonth
                + ",\"expiryYear\":" + expiryYear + cvvField + "},\"requestedAt\":\"" + Instant.now() + "\"}";
    }

    public ResultActions authorize(UUID transactionId, IssuedCard card, long amount, String channel) throws Exception {
        return authorize(transactionId, authorizationBody(transactionId, card, amount, channel));
    }

    public ResultActions authorize(UUID transactionId, String body) throws Exception {
        return mvc.perform(post("/api/issuer/authorizations").with(service())
                .header("X-Transaction-Id", transactionId.toString())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    public JsonNode json(String body) throws Exception {
        return objectMapper.readTree(body);
    }
}
