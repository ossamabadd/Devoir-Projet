# Ebank V2

Démonstration locale en français avec données fictives. Deux clients et un conseiller utilisent le même portail. Un client peut déposer un crédit depuis le portail ou Telegram et suivre les deux demandes. Le conseiller traite les dossiers et consulte les opérations bancaires.

## Aperçu des crédits

**Espace client** — saisie du montant et de la durée avant vérification et confirmation de la demande.

![Formulaire de demande de crédit dans l’espace client](docs/screenshots/credit-client.png)

**Espace conseiller** — suivi des demandes et des indicateurs, avec des exemples fictifs provenant du portail et de Telegram.

![Tableau de bord des demandes de crédit dans l’espace conseiller](docs/screenshots/credit-advisor.png)

## Suivi des opérations avec Kafka Streams

Dans l’onglet **Opérations**, le conseiller peut filtrer les résultats par compte et par période. Les captures utilisent quatre comptes fictifs et un topic Kafka de test.

**Avant le débit** — le compte courant de Salma affiche un crédit de **42,50 MAD**. Le conseiller saisit un débit de **2,25 MAD** sur ce même compte.

![Saisie du débit de 2,25 MAD et première opération visible sur le compte de Salma](docs/screenshots/kafka-operation.png)

**Après le débit** — la première ligne passe de **1 à 2 opérations**. Le total des débits atteint **2,25 MAD** et celui des crédits reste à **42,50 MAD**. Les trois autres lignes restent identiques.

![Tableau actualisé avec les six opérations regroupées par compte et par jour UTC](docs/screenshots/kafka-analytics.png)

Pour reproduire cet exemple, suivez [l’étape 7 de la démonstration](#démonstration). Voici le parcours d’une opération dans la configuration par défaut.

1. Ebank enregistre l’opération et le nouveau solde dans une même transaction, puis publie l’événement dans le topic `ebank.operations.v2`.
2. Le service Analytics utilise Kafka Streams pour compter les opérations et cumuler séparément les débits et les crédits par compte et par jour UTC.
3. Angular interroge `GET /api/analytics` via la passerelle toutes les 2,5 secondes. Le tableau se met à jour sans recharger la page.

## Démarrage local

Prérequis : JDK 21 ou 25, Node.js 24 avec npm, Docker Compose v2 et Python 3.9+ pour le lanceur et les tests. Utiliser la racine du dépôt comme répertoire de travail. Le premier build télécharge les dépendances.

```powershell
docker compose up -d
.\mvnw.cmd verify
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend run build
python run.py
```

Attendre que [le domaine Keycloak](http://127.0.0.1:8180/realms/ebank/.well-known/openid-configuration) réponde avant de lancer Java. Ouvrir [Ebank](http://127.0.0.1:8080/). Les lancements suivants nécessitent seulement Docker et `python run.py`. Utiliser `python run.py --build` pour recompiler. Pour arrêter les JVM lancées par le script, utilisez Ctrl+C ou lancez `python run.py --stop` dans un autre terminal. `docker compose stop` arrête les deux conteneurs. Les journaux se trouvent dans `.local/logs/`.

Dans IntelliJ, recharger le projet Maven racine. Après le démarrage de Docker et la compilation Angular, lancer les classes avec la flèche verte, en attendant le démarrage de chaque groupe. Fixer le répertoire de travail à `$PROJECT_DIR$` pour **chaque** configuration. Ne pas démarrer simultanément le lanceur Python et les mêmes services dans IntelliJ.

| Groupe | Application | Port | Rôle |
|---|---|---:|---|
| 1 | ConfigApplication | 8888 | Paramètres communs et routes |
| 1 | DiscoveryApplication | 8761 | Registre Eureka |
| 2 | CustomerApplication | 8081 | Clients et outils MCP |
| 2 | EbankAppApplication | 8082 | Comptes, opérations, Feign et publication Kafka |
| 2 | CreditApplication | 8083 | Demandes, décisions, associations et outils MCP |
| 2 | AnalyticsApplication | 8084 | Agrégations Kafka Streams par compte et jour |
| 3 | GatewayApplication | 8080 | Portail Angular compilé et API |
| 3 | ChatbotApplication | 8093 | Assistant web et Telegram |

En développement, `npm.cmd --prefix frontend start` sert [Angular](http://127.0.0.1:4200/) et relaie les requêtes API à la passerelle.

## Comptes fictifs

| Identifiant | Mot de passe de démonstration | Droits |
|---|---|---|
| salma | Demo-bank-26! | Dépôt, association Telegram et consultation de ses propres dossiers |
| yassine | Demo-bank-26! | Second client, utile pour vérifier l’isolation |
| conseiller | Demo-bank-26! | Dossiers de tous les clients, décisions, tableaux de bord, comptes et assistant bancaire |

Utiliser deux profils de navigateur pour conserver deux sessions différentes. Le fichier [du domaine](infra/ebank-realm.json) définit les identités de démonstration avec des identifiants fixes. Le client public Angular utilise OIDC, le flux de code d’autorisation et PKCE S256. Le client distinct `ebank-tests` permet aux tests locaux d’obtenir des jetons sans navigateur. Ces comptes et le mode de développement Keycloak sont réservés à la démo locale.

## Architecture

```mermaid
flowchart LR
  subgraph Portail
    C[Angular · Client]
    A[Angular · Conseiller]
  end
  C <-->|OIDC + PKCE| K[Keycloak]
  A <-->|OIDC + PKCE| K
  C -->|JWT · dépôt, suivi, code à usage unique| G[API Gateway]
  A -->|JWT · décisions, indicateurs| G
  K -. clés publiques .-> G
  G -->|REST + JWT| L[Crédit]
  G -->|REST + JWT| E[Ebank]
  G --> U[Customer]
  G --> B[Chatbot]
  E -->|Feign| U
  L --> D[(H2 crédit)]
  T[Client Telegram] <-->|conversation privée| P[Bot API]
  P <-->|long polling| B
  B <-->|MCP · association, dépôt confirmé, suivi| L
  B <-->|assistant| AI[Gemini]
  B -->|MCP lecture conseiller| E
  B -->|MCP lecture conseiller| U
  E -->|opération validée| Q[Kafka]
  Q --> S[Kafka Streams]
  S --> R[Analytics]
  G -->|REST + JWT| R
  F[Config] -. paramètres .-> G
  N[Eureka] -. découverte .-> G
```

Spring Security valide les JWT (signature, émetteur et audience `ebank-api`) à la passerelle et dans les API. Les rôles sont vérifiés côté serveur. Le propriétaire d’un dossier provient du sujet Keycloak du jeton ou de l’association vérifiée. Les services utilisent le même fichier privé `.local/internal.key`, créé au démarrage, pour les appels MCP et la recherche Feign. La passerelle retire l’en-tête interne. Les ports locaux de configuration, de découverte et de Kafka supposent une machine de développement de confiance.

Les trois bases H2 sont séparées dans `.local/data/`. Six clients et huit comptes fictifs sont chargés au premier démarrage. La décision finale est protégée par une mise à jour conditionnelle en base. Les échéances des codes et les dates de dépôt sont calculées côté serveur.

## Démonstration

1. Connectez-vous comme **salma**. Ouvrez **Nouvelle demande**, entrez 10 000 MAD sur 12 mois, vérifiez le récapitulatif puis confirmez. Conservez la référence. Le statut initial est **En attente**.
2. Dans **Associer Telegram**, générez un code. Dans la conversation privée du bot, envoyez la commande affichée `/lier <code>`. Le code à usage unique expire après cinq minutes. Le bouton de dissociation révoque le lien et les codes restants.
3. Envoyez `/credit`, puis `32000,50`, puis `36`. Vérifiez le récapitulatif. Envoyez `/annuler` et vérifiez qu’aucune ligne n’a été créée. Les brouillons non confirmés expirent après dix minutes ou au redémarrage.
4. Reprenez la saisie et envoyez `/confirmer`. Le bot appelle l’outil MCP `submitCredit`. Retrouvez la référence renvoyée et les deux canaux dans Angular. Un changement d’association invalide le brouillon.
5. Comme **conseiller**, filtrez les demandes par période de dépôt (jours UTC inclus). Traitez la demande Telegram en renseignant un motif. Vérifiez les compteurs et le délai moyen des dossiers traités. Une décision enregistrée est définitive.
6. Vérifiez le statut et le motif dans le portail de Salma et par **/statut**. Cette extension appelle l’outil MCP `creditStatus` limité au client associé. Yassine ne doit voir aucun dossier de Salma.
7. Comme conseiller, ouvrez **Opérations**. Sur un même compte, enregistrez un crédit de 42,50 MAD et un débit de 2,25 MAD. Le tableau indique deux opérations supplémentaires et les deux cumuls par jour UTC. Filtrez par dates et compte. Les soldes initiaux ne sont pas des opérations.

Le portail actualise les dossiers de crédit toutes les 4 secondes. Pour les opérations bancaires, Ebank attend l’accusé de réception du serveur Kafka (`127.0.0.1:19092`) avant de marquer un événement comme livré. Si Ebank republie un événement, Kafka Streams utilise l’identifiant unique de l’opération pour éviter de la compter deux fois. Le volume Docker conserve le journal.

## Telegram et Gemini

Créer le bot avec [BotFather](https://t.me/BotFather). Seul le chatbot charge `.local/chatbot-secrets.properties` depuis la racine du projet. Créer ce fichier local ignoré par Git avec les valeurs personnelles ou définir les variables `TELEGRAM_BOT_TOKEN` et `GEMINI_API_KEY`. Omettre la ligne Telegram pour désactiver le bot. Ne pas publier les secrets.

```properties
telegram.bot-token=JETON_DU_BOT
spring.ai.google.genai.api-key=CLE_GEMINI
```

Redémarrer uniquement ChatbotApplication après modification. Un seul processus doit interroger le bot. Le mode long polling ne nécessite pas de tunnel ni de webhook. Envoyer `/start` en privé. Si le journal signale HTTP 429, respecter le délai indiqué. Si le bot ne répond pas, vérifier le jeton, la connexion Internet et l’absence de webhook concurrent.

Le traitement des commandes de crédit reste déterministe et fonctionne sans Gemini. Le modèle ne peut ni confirmer une demande ni choisir le client. Le conseiller dispose des outils MCP de lecture des comptes et des clients dans le chat web. Les questions libres Telegram sont limitées aux explications générales pour éviter d’exposer l’annuaire bancaire. Le modèle de l’assistant peut être choisi via `GEMINI_MODEL`.

## Vérification automatisée

Après compilation, garder les conteneurs actifs et arrêter les JVM Ebank déjà lancées pour libérer les ports. Exécuter depuis la racine :

```powershell
python tests/v2.py
```

Le scénario démarre les huit services, des bases en mémoire et un topic Kafka de test distinct. Il utilise le vrai domaine Keycloak, Eureka, la passerelle, Feign, les outils MCP et Kafka Streams. Les deux fournisseurs externes (Telegram et Gemini) sont simulés sur la boucle locale. Aucun jeton Telegram ou Gemini réel n’est nécessaire. Les JVM de test s’arrêtent à la fin du scénario. Les topics de test restent dans le volume de démonstration.

Les contrôles couvrent notamment les erreurs 401 sans jeton, 403 pour un autre client ou un rôle insuffisant, 400 pour une saisie invalide, 409 pour une décision répétée, l’annulation avant confirmation, les deux canaux, le filtre de dates, le statut Telegram et les agrégats Kafka.

| Méthode et route via le port 8080 | Utilisation |
|---|---|
| GET /api/credit | Liste selon l’identité et le rôle, filtres facultatifs from et to (AAAA-MM-JJ) |
| GET /api/credit/{reference} | Dossier du propriétaire ou du conseiller |
| POST /api/credit | Client, corps `{"amount":10000,"months":12}` |
| GET, POST, DELETE /api/credit/telegram | Vérifier l’association, générer un code ou révoquer l’association |
| POST /api/credit/{reference}/decision | Conseiller, corps `{"status":"ACCEPTEE","reason":"Dossier complet"}` ou statut REFUSEE |
| GET /api/credit/dashboard | Compteurs et délai moyen en secondes, mêmes filtres de dépôt |
| GET /api/analytics | Opérations par compte et jour, filtres facultatifs accountId, from, to |
| POST /api/accounts/{id}/operations | Conseiller, corps `{"type":"CREDIT","amount":42.50}` ou type DEBIT |
| GET /api/customers et /api/accounts | Clients et comptes fictifs pour le conseiller |
| POST /api/accounts | Ouverture par le conseiller, corps `{"customerId":1,"type":"SAVINGS","balance":1250.75}` |
| POST /api/chat | Assistant conseiller, un UUID conversationId et un champ message |

Les API REST nécessitent un en-tête `Authorization: Bearer <access_token>`. Le service de crédit accepte les montants positifs avec deux décimales au maximum et les durées de 1 à 360 mois. Les périodes sont inclusives et exprimées en UTC.
