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

## Lancement en local
1. Démarrer le socle : voir `cartati-socle/README.md` (`mvn install` publie aussi `cartati-commons` en local).
2. `cp .env.example .env` et remplir les valeurs.
3. `mvn -q verify` puis `mvn -pl <service> spring-boot:run` : le service s'enregistre dans l'Eureka du socle
   et devient accessible via la gateway (http://localhost:8080).

## Conventions
- Structure de chaque service identique à `user-service` du socle :
  `config/ domain/ dto/ exception/ mapper/ repository/ security/ service/ web/`, packages `com.cartati.<service>`.
- Une fonctionnalité = un ticket Jira `CFL-<n>` = une branche `feature/CFL-<n>-<slug>` = un commit `CFL-<n> ...`.
