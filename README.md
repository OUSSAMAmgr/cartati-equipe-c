# CARTATI · Équipe C : Banque émettrice

**Rôle dans le paiement** : l'émetteur décide d'accepter ou refuser et réconcilie le fichier de compensation

## Services de ce dépôt
- `issuer-service` : porteurs, comptes, cartes (classique, prépayée, virtuelle), décision d'autorisation, OTP, réconciliation

Ports : issuer-service 8085

## Dépendances
- **cartati-socle** (dépôt de la cellule DevOps) : discovery (Eureka), gateway, user-service, bibliothèque
  `cartati-commons`, contrats OpenAPI (`contracts/`) et environnement d'intégration commun (`infra/`).
  Ce dépôt ne contient **aucune copie** du socle.
- Le frontend est dans le dépôt commun **cartati-frontend** (réalisé en fin de projet par les 3 équipes).

## Contrats d'API (épinglés)
Les contrats vivent uniquement dans `cartati-socle/contracts/` ; ce dépôt n'en garde **aucune copie**.
La version utilisée est épinglée dans `contracts.version` (actuellement `contracts-v1.4.0`).
```bash
scripts/fetch-contracts.sh            # copie les specs du tag épinglé dans target/contracts/ (non versionné)
scripts/fetch-contracts.sh contracts-v1.1.0   # essayer une autre version avant de changer l'épinglage
```
- Source : `../cartati-socle` (ou `CARTATI_SOCLE_DIR`) ; en CI, `CARTATI_SOCLE_GIT` (URL du dépôt).
- Ce dépôt **fournit** `issuer.yaml` et **consomme** `token.yaml` (provisioning du portefeuille) et `switch.yaml`
  (téléchargement des fichiers de compensation) ; il lit `payment.reversal` et `clearing.file.ready`, et publie sur
  `payment.status` (`events.yaml`).
- Changer un contrat = Pull Request sur `cartati-socle` + nouveau tag, puis mise à jour de `contracts.version`.
- `mvn verify` (lancé à la racine) récupère lui-même les specs du tag épinglé (profil Maven `fetch-contracts`,
  `-Dcontracts.fetch.skip=true` pour s'en passer).

### Tests de contrat (`issuer-service/src/test/java/.../contract/`)
- `IssuerContractTest` : requêtes du switch et réponses de l'émetteur (décision, rejeu, 409, 404 `CARTE_INCONNUE`,
  refus, OTP, boîte SMS) validées contre `issuer.yaml` ; le switch (équipe B) valide ses requêtes et ses stubs
  contre la même spec, ce qui ferme la boucle fournisseur / consommateur.
- Un écart (champ renommé, type changé, statut HTTP non documenté, valeur hors enum) fait échouer le build :
  le code ne peut pas s'éloigner du contrat sans que le contrat change d'abord (PR sur cartati-socle + tag).

## CI/CD (`.github/workflows/ci.yml`)
| Job | Quand | Rôle |
|---|---|---|
| `build` | toujours | `mvn verify` : unitaires, Testcontainers, tests de contrat sur la spec épinglée |
| `contracts-pin` | toujours | si `contracts.version` change : `openapi-diff` entre l'ancien et le nouveau tag sur `issuer.yaml` et `token.yaml`, bloquant sans version majeure (`check-compat.sh` du socle) |
| `image` | push | `ghcr.io/<owner>/issuer-service:<sha>` + `develop` ou `latest` (contexte `socle` = clone de cartati-socle) |
| `deploy` | push `main` | `repository_dispatch` « deploy » vers cartati-socle (`equipe-c`, tag = SHA) ; le socle déploie en SSH avec retour arrière |

Variable `SOCLE_REPOSITORY` (défaut `<owner>/cartati-socle`) ; secrets `SOCLE_READ_TOKEN`, `PACKAGES_TOKEN`
(lecture de `cartati-commons` sur GitHub Packages), `SOCLE_DISPATCH_TOKEN` (sans lui, pas de déploiement).

## Environnement local (`infra/docker-compose.local.yml`)
Lance uniquement les dépendances propres à l'équipe ; **suppose le socle démarré**
(`cd ../cartati-socle/infra && docker compose up -d` : Eureka 8761, Kafka 9092, Redis 6379, Jaeger 4318).
```bash
cp .env.example .env                      # remplir DB_PASSWORD et SPRING_DATA_REDIS_PASSWORD
cd infra && docker compose -f docker-compose.local.yml --env-file ../.env up -d --wait
cd .. && set -a && . ./.env && set +a && mvn -pl <service> spring-boot:run
```
| Conteneur | Port hôte | Rôle |
|---|---|---|
| `postgres-issuer` | 127.0.0.1:15436 | Base de issuer-service (`cartati_issuer`) |

Pas de stub : l'émetteur n'appelle aucune autre équipe en synchrone. Pour simuler le switch, appeler
directement `POST /api/issuer/authorizations` (Swagger UI ou curl). Le fichier de compensation de B arrive
par Kafka (lot L14).


**Image Docker du service** (environnement commun, `cartati-socle/infra`) : `<service>/Dockerfile`, contexte =
racine de ce dépôt + contexte nommé `socle` pour compiler `cartati-commons` sans le copier ici
(modèle dans `cartati-socle/infra/README.md`). Activée par `COMPOSE_PROFILES=equipe-c` côté socle.

## Lancement en local
1. Démarrer le socle : `cd ../cartati-socle && mvn -q install` (publie `cartati-commons` en local), puis
   `cd infra && docker compose up -d`. Démarrer l'environnement local de l'équipe (ci-dessus).
2. `cp .env.example .env` et remplir les valeurs.
3. `mvn -q verify` puis `mvn -pl <service> spring-boot:run` : le service s'enregistre dans l'Eureka du socle
   et devient accessible via la gateway (http://localhost:8080).

## issuer-service
- Port 8085, Swagger UI : http://localhost:8085/swagger-ui.html (bouton « Authorize » : coller un accessToken).
- Base PostgreSQL `cartati_issuer`, schéma par migrations Flyway (`issuer-service/src/main/resources/db/migration`).
- Tests : `mvn -q verify` démarre un PostgreSQL **Testcontainers** (Docker requis) partagé par toute la suite
  (`PostgresIntegrationTest`) ; requêtes authentifiées par `jwt()` de spring-security-test.
- Image : `docker build -f issuer-service/Dockerfile --build-context socle=../cartati-socle -t cartati/issuer-service .`

### API de gestion (L05, L12, hors contrat `issuer.yaml` pour l'instant)
Montants et plafonds en **centimes**. Back-office = rôles ADMIN ou AGENT ; un CLIENT n'accède qu'à ses propres
porteur, comptes et cartes (ressource d'un autre porteur : 404, pas d'énumération).

| Méthode et chemin | Rôles | Rôle métier |
|---|---|---|
| `POST /api/issuer/cardholders` | back-office | Ouvre la relation (porteur + compte courant MAD vide) ; 409 `PORTEUR_EXISTANT` |
| `GET /api/issuer/cardholders/{id}` · `GET /api/issuer/cardholders/me` | back-office · CLIENT | Porteur et comptes |
| `GET /api/issuer/accounts/{id}` · `GET /api/issuer/accounts/{id}/ledger` | back-office, CLIENT | Soldes (`available`, `held`) et mouvements |
| `POST /api/issuer/accounts/{id}/deposits` | back-office | Versement idempotent sur `depositId` (201, rejeu 200 + `Idempotent-Replayed`) |
| `POST /api/issuer/cards` | back-office | Émet une carte classique : **seule** réponse avec le PAN et le CVV (`no-store`) |
| `GET /api/issuer/cards/{id}` · `GET /api/issuer/accounts/{id}/cards` | back-office, CLIENT | Cartes (PAN masqué) |
| `POST /api/issuer/cards/{id}/block` · `.../unblock` | back-office, CLIENT | `TEMPORARY` déblocable ; `LOST`/`STOLEN` définitif (409 `OPPOSITION_DEFINITIVE`) |
| `PUT /api/issuer/cards/{id}/limits` | back-office, CLIENT | Plafonds jour/mois (422 `PLAFONDS_INVALIDES`) |
| `POST /api/issuer/cards/prepaid` | back-office | Émet une prépayée sur un compte `PREPAID` neuf (KYC `BASIC` par défaut) |
| `POST /api/issuer/cards/{id}/topups` | back-office, CLIENT | Recharge idempotente sur `topupId` (espèces : back-office ; sinon `sourceAccountId`) |
| `PUT /api/issuer/accounts/{id}/kyc` | back-office | Niveau KYC du compte prépayé (`BASIC`, `VERIFIED`, `FULL`) |
| `POST /api/issuer/cards/virtual` | back-office, CLIENT | Crée une virtuelle temporaire sur un compte courant (PAN et CVV une seule fois) |
| `POST /api/issuer/cards/{id}/close` | back-office, CLIENT | Clôture d'une prépayée (solde viré sur un compte courant) ou révocation d'une virtuelle (idempotent) |

### Carte prépayée (L12)
- Une prépayée a **son propre compte** (`account_type = PREPAID`) : la provision d'une autorisation est le même
  UPDATE conditionnel que pour une classique (`available >= montant`), donc **jamais de découvert**.
- **Plafond KYC** (`cartati.issuer.prepaid`, centimes) : `BASIC` 2 000 MAD, `VERIFIED` 10 000 MAD, `FULL` 50 000 MAD,
  sur le solde total (disponible + provisions). Contrôlé dans l'UPDATE de recharge lui-même
  (`available + held + :montant <= max_balance`) → 422 `PLAFOND_KYC_DEPASSE`. Pas de CHECK en base : un
  remboursement commerçant doit pouvoir créditer la carte au-delà du plafond.
- **Recharge** : en espèces (back-office) ou depuis un compte courant ouvert du même porteur (client : obligatoire,
  sinon 422 `COMPTE_INVALIDE`). Mouvements `TOPUP` (prépayée) et `TRANSFER_OUT` (source), clé `topupId` ; 201 puis
  200 + `Idempotent-Replayed`. La prépayée est créditée avant le débit de la source (même ordre de verrouillage que
  la clôture : pas d'interblocage) ; solde source insuffisant → 422 `SOLDE_INSUFFISANT`, tout est annulé.
- **Recharge et paiement simultanés** : deux UPDATE atomiques sur la même ligne, PostgreSQL les applique l'un après
  l'autre ; le solde final égale recharges − provisions du ledger (`PrepaidConcurrencyIntegrationTest`).
- **Clôture** : carte verrouillée, puis une seule instruction vide le solde et passe le compte `CLOSED` si aucune
  provision n'est en cours (sinon 409 `PROVISIONS_EN_COURS`) ; le montant est viré (`TRANSFER_OUT`/`TRANSFER_IN`,
  clé = id de la carte) sur le compte courant choisi (`refundAccountId`) ou le plus ancien. Possible sur une carte
  volée. Une carte close : autorisation `CARTE_BLOQUEE`, toute autre opération 409 `CARTE_CLOSE`.
- Un versement guichet sur un compte prépayé est refusé (422 `COMPTE_INVALIDE`) : il contournerait le plafond KYC.

### Carte virtuelle temporaire (L12)
- Créée par le porteur (`fundingAccountId` : un de ses comptes courants ouverts, sinon 404 ou 422 `COMPTE_INVALIDE`),
  `usage` `SINGLE_USE` ou `DURATION`, `validityMinutes` (défaut 4 h, au plus 24 h), `maxAmount` (au plus 5 000 MAD),
  `merchantId` facultatif (commerçant unique) ; hors bornes : 422 `CARTE_VIRTUELLE_INVALIDE`
  (`cartati.issuer.virtual-card`).
- **Pas de solde propre** : elle débite son compte de financement (`cards.account_id`). Contrôles dans la décision,
  carte verrouillée : révoquée → `CARTE_BLOQUEE` ; consommée (`USED`) ou `valid_until` atteint (à la seconde) →
  `CARTE_EXPIREE` ; autre commerçant → `FRAUDE_SUSPECTEE` (le numéro a fui) ; cumul des autorisations
  AUTORISEE/CAPTUREE/REMBOURSEE + montant > `maxAmount` → `PLAFOND_DEPASSE`.
- **Usage unique** : la carte passe `USED` dans la transaction de la provision qui l'utilise (un refus ne la consomme
  pas) ; 12 autorisations simultanées → une seule accordée (`VirtualCardConcurrencyIntegrationTest`).
- **Expire pendant une autorisation** : l'expiration est relue dans la transaction qui pose la provision ; une
  virtuelle qui expire entre l'envoi de l'OTP et sa saisie est refusée `CARTE_EXPIREE`, sans débit. Une autorisation
  accordée avant l'expiration garde sa provision (reversal, capture au L13).
- **Remboursement après expiration** : l'argent revient sur le compte de financement, puisque c'est lui que la carte
  débite (reversal testé ; remboursements commerçant au L13).
- **Révocation** : `POST /cards/{id}/close` → `CLOSED`, rien à rembourser.

### Autorisation (contrat `issuer.yaml`, appelant : le switch avec un jeton de service)
- `POST /api/issuer/authorizations` : décision idempotente sur `transactionId` ; un refus est un 200
  `status: REFUSEE` + `refusalCode`. Rejeu de la même demande : même corps + `Idempotent-Replayed: true` ;
  même `transactionId` pour une autre demande : 409 `IDEMPOTENCY_CONFLICT`. `GET .../{transactionId}` : dernier état.
- Ordre des contrôles : pierre tombale (reversal déjà reçu → `BANQUE_INDISPONIBLE`, sans débit), carte connue
  (404 `CARTE_INCONNUE`), données de carte (CVV, expiration ≠ carte → `FRAUDE_SUSPECTEE`), `CARTE_BLOQUEE`,
  `CARTE_EXPIREE`, `PLAFOND_DEPASSE` (cumul du jour et du mois UTC), puis provision.
- Provision : `UPDATE accounts SET available = available - :amt, held = held + :amt WHERE id = :id AND
  available >= :amt` (0 ligne = `SOLDE_INSUFFISANT`) + mouvement `HOLD` au ledger, dans la même transaction.
- Concurrence : verrou PostgreSQL par `transactionId` (`pg_advisory_xact_lock`) pour les doublons, carte
  verrouillée (`SELECT ... FOR UPDATE`) pendant la décision pour le cumul des plafonds.

### OTP 3D Secure simplifié (canal `ECOMMERCE`)
- L'autorisation contrôle la carte (données, blocage, expiration, plafonds) puis répond `EN_ATTENTE`
  `OTP_REQUIRED` (`otpExpiresAt`, `otpAttemptsLeft`) **sans provision** ; le code part dans la boîte SMS simulée.
- `POST /api/issuer/otp/verify` (SERVICE) : bon code → provision (`AUTORISEE` ou `REFUSEE`, ex.
  `SOLDE_INSUFFISANT`) ; mauvais code → `EN_ATTENTE` avec les essais restants, `REFUSEE` `OTP_INVALIDE` au
  3e échec ou après expiration. Une transaction décidée rejoue sa décision (`Idempotent-Replayed`).
- `POST /api/issuer/otp/challenge` (SERVICE) : nouveau code et nouvelle durée de vie, l'ancien est invalidé,
  les essais **ne sont pas rendus** (3 au total). 409 `OTP_NON_ATTENDU` hors autorisation en attente d'OTP.
- Code : 6 chiffres `SecureRandom`, stocké en HMAC-SHA256 lié au `transactionId` (`PAN_HMAC_KEY`), TTL 5 min
  (`cartati.issuer.otp.ttl`, `max-attempts`). Jamais journalisé.
- `GET /api/issuer/notifications` (CLIENT, `no-store`) : SMS du porteur connecté, du plus récent au plus ancien
  (seul endroit où l'OTP apparaît en clair).

### Protection du PAN
- PAN = BIN de la banque (`ISSUER_BIN`, défaut **453210**) + 9 chiffres aléatoires (`SecureRandom`) + clé de Luhn.
- En base : `pan_encrypted` (AES-256-GCM, IV aléatoire, `PAN_ENCRYPTION_KEY`), `pan_hash` (HMAC-SHA256,
  `PAN_HMAC_KEY`, index unique pour retrouver la carte lors d'une autorisation), `masked_pan`. CVV : jamais
  stocké, seulement HMAC(PAN, CVV).
- Les deux clés (32 octets base64, `openssl rand -base64 32`) sont **obligatoires** : sans elles le service
  refuse de démarrer. Dans l'environnement commun : `cartati-socle/infra/.env`.

### Reversal (`POST /api/issuer/reversals` et topic `payment.reversal`, rôle SERVICE)
Même traitement par les deux voies (`ReversalService`), sous le verrou du `transactionId` :

| État de l'autorisation | Effet | `result` / `status` |
|---|---|---|
| AUTORISEE | ledger RELEASE (unique par transaction) + `UPDATE ... held >= :amt` | `RELEASED` / ANNULEE |
| EN_ATTENTE (OTP jamais saisi) | annulée, rien de provisionné ; l'OTP ne peut plus autoriser | `NOTHING_TO_RELEASE` / ANNULEE |
| REFUSEE | rien | `NOTHING_TO_RELEASE` / REFUSEE |
| ANNULEE (doublon) | rien | `ALREADY_REVERSED` / ANNULEE |
| inconnue | pierre tombale : l'autorisation qui arrive ensuite est REFUSEE `BANQUE_INDISPONIBLE` sans débit | `TOMBSTONED` / ANNULEE |
| CAPTUREE, REMBOURSEE | 409 `TRANSITION_INTERDITE` (Kafka : DLT) | – |

Chaque issue, doublon compris, publie l'accusé `PaymentStatusChanged` (`source: ISSUER`, `reversalResult`) sur
`payment.status`, dans la transaction du reversal. Kafka : idempotent par `eventId` (`processed_events`) ; seuls
les messages dont `issuerId` = `cartati.issuer.issuer-id` (`BANK_C`) sont traités ; message illisible → DLT.
Test de course autorisation/reversal simultanés : `ReversalConcurrencyIntegrationTest`.
L'annulation par le commerçant (L13) passe par la même voie HTTP, motif `MERCHANT_CANCEL`.

### Capture (`POST /api/issuer/captures`, rôle SERVICE, L13)
Sous le verrou du `transactionId` (`CaptureService`) : AUTORISEE → CAPTUREE, montant ≤ autorisé (sinon 422
`MONTANT_SUPERIEUR_AUTORISE`), une seule capture. Ledger CAPTURE (montant capturé) + RELEASE du reliquat
(capture partielle), puis un seul `UPDATE accounts SET held = held - :autorisé, available = available + :reliquat
WHERE held >= :autorisé`. La carte n'est pas relue : bloquée, expirée ou close depuis, l'autorisation reste
capturable. Déjà capturée : même montant → réponse rejouée (`Idempotent-Replayed`), autre montant → 409
`IDEMPOTENCY_CONFLICT` ; autre statut → 409 `TRANSITION_INTERDITE` ; inconnue → 404. Colonnes `captured_amount`,
`refunded_amount`, `captured_at` (V8, CHECK capturé ≤ autorisé, remboursé ≤ capturé). Tests :
`CaptureIntegrationTest`, `CaptureConcurrencyIntegrationTest` (8 captures simultanées, capture contre annulation).

### Remboursements (`POST /api/issuer/refunds`, rôle SERVICE, L13)
`Idempotency-Key` = `refundId`, `X-Transaction-Id` = `transactionId`. Sous le verrou du `transactionId`
(`RefundService`) : CAPTUREE (ou REMBOURSEE) exigée, sinon 409 `TRANSITION_INTERDITE` ; somme des remboursements
≤ capturé contrôlée sur le total à jour (422 `REMBOURSEMENT_EXCESSIF`, CHECK en base en filet) ; total atteint →
REMBOURSEE. Ledger REFUND (clé `refundId`) + crédit atomique. Compte crédité : celui de la carte
(`CARD_ACCOUNT`), le compte de financement d'une virtuelle, ou pour une prépayée close le compte qui a reçu son
solde (`TRANSFER_IN` clé cardId) → `FUNDING_ACCOUNT`. Table `refunds` (V9) : réponse rejouée à l'identique
(`Idempotent-Replayed`), même `refundId` avec un autre montant ou une autre transaction → 409. Le plafond KYC
d'une prépayée n'est pas contrôlé sur un remboursement. Tests : `RefundIntegrationTest`,
`RefundConcurrencyIntegrationTest` (10 remboursements partiels simultanés : jamais au-delà du capturé).

### Traçage distribué (L16, config dans cartati-commons)
L'émetteur continue la trace reçue du switch (`traceparent` W3C) : dans Jaeger (http://localhost:16686), la
décision de C apparaît sous le paiement de A, recherche par tag `transactionId=<uuid>`. Les reversals reçus par
Kafka sont aussi tracés (span consommateur, enfant de la publication de l'outbox du switch). Les logs portent
`tx=<transactionId>` et `trace=<traceId>` (jamais masqués). Export par `MANAGEMENT_OTLP_TRACING_ENDPOINT`
(Compose : `http://jaeger:4318/v1/traces`). Test : `AuthorizationTracingIntegrationTest`.

### Kafka (contrat `events.yaml`)
- Outbox transactionnelle et consommateurs idempotents de `cartati-commons` (tables `outbox_events`,
  `processed_events`, migration V5) ; topics `payment.reversal`, `payment.status` et `clearing.file.ready` déclarés
  avec leur `.DLT`.
- Local : Kafka du socle (`localhost:9092`) ; Compose : `SPRING_KAFKA_BOOTSTRAP_SERVERS=kafka:19092`.
- Tests : sans Kafka par défaut (relais coupé, consommateurs arrêtés) ; `KafkaIntegrationTest` démarre un vrai
  Kafka (Testcontainers, `apache/kafka:3.9.1`).

### Réconciliation des fichiers de compensation (L14)
- **Déclenchement** : annonce Kafka `clearing.file.ready` du switch (`ClearingFileListener`, seuls les fichiers
  `issuerId = BANK_C`), ou console `POST /api/issuer/reconciliations {"fileId"}` (AGENT, ADMIN) si l'annonce s'est
  perdue. **Une réconciliation par fichier** (`reconciliations.file_id` unique) : annonce en double ou demande
  répétée → réconciliation rejouée (200 `Idempotent-Replayed`), même fichier en cours → 409
  `RECONCILIATION_EN_COURS`.
- **Téléchargement** chez le switch (`SwitchClearingClient`, jeton de service, `SWITCH_URL` défaut
  `lb://switch-service`, timeouts 1 s / 10 s, Retry Resilience4j `switch-clearing` 3 essais : ce sont des GET) :
  404 → `FICHIER_INCONNU` (Kafka : DLT direct) ; switch muet ou 5xx → 503 `SWITCH_INDISPONIBLE`, rien d'inscrit
  (Kafka : reprises puis DLT).
- **Contrôle avant tout rapprochement** (`ClearingFileFormat.check`) : empreinte SHA-256 = annonce, en-tête `H` =
  annonce (fichier, émetteur, journée, rang, période), totaux `T` = lignes `D` = annonce, pas d'opération en double.
  Sinon réconciliation inscrite **`INVALID_FILE`** avec le motif, rien rapproché. Fichier d'une autre banque : 422.
- **Job Spring Batch** `reconciliationJob` (tables `BATCH_*` par Flyway V11) : `reconciliationLoadStep` (chunk :
  lignes `D` du CSV → `reconciliation_lines`) puis `reconciliationCompareStep` (tasklet, SQL : jointure externe
  complète avec les captures `authorizations.captured_at` et remboursements `refunds.created_at` de la période du
  fichier → `reconciliation_discrepancies`, totaux, COMPLETED). Job en échec : tout est supprimé, 500
  `RECONCILIATION_ECHOUEE`, la réconciliation peut être relancée.
- **Écarts** : `MANQUANT_CHEZ_EMETTEUR` (ligne du fichier sans opération ici), `MANQUANT_DANS_FICHIER` (opération ici
  absente du fichier), `MONTANT_DIFFERENT` (montants des deux côtés). Les dates des deux côtés sont celles de
  l'émetteur (recopiées par le switch) : la coupure de la journée tombe au même instant.
- **API** (AGENT, ADMIN) : `GET /api/issuer/reconciliations[?businessDate=]` (résumés),
  `GET /api/issuer/reconciliations/{id}` (avec les écarts).

### JWT sans le socle complet
Le service valide les JWT de user-service (cartati-commons) en lisant son JWKS
(`CARTATI_SECURITY_JWT_JWKSETURI`, défaut `http://localhost:8080/.well-known/jwks.json` via la gateway).
La stack locale de l'équipe ne contient pas user-service :
- soit démarrer le socle (`cd ../cartati-socle/infra && docker compose up -d`) et se connecter par
  `POST http://localhost:8080/api/auth/login` ;
- soit fixer la clé publique (`CARTATI_SECURITY_JWT_PUBLICKEY`, X.509 PEM ou base64 sur une ligne) qui
  correspond à une clé privée de test, et signer soi-même ses jetons (claims `iss=cartati-user-service`,
  `aud=cartati`, `roles=[...]`).

## Conventions
- Structure de chaque service identique à `user-service` du socle :
  `config/ domain/ dto/ exception/ mapper/ repository/ security/ service/ web/`, packages `com.cartati.<service>`.
- Une fonctionnalité = un ticket Jira `CFL-<n>` = une branche `feature/CFL-<n>-<slug>` = un commit `CFL-<n> ...`.
__
