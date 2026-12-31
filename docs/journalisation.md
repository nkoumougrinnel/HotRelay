# Journalisation centralisée — serveur PC

**Spécification · version 1.0 · 13 décembre 2026**

> L'hôte HotRelay envoie l'historique des sessions et des transferts à un serveur Java sur le réseau local. Le serveur ne transporte aucun fichier et ne remplace pas le relais UDP.
>
> **Statut :** spécification uniquement. Le serveur et le client de journalisation restent à implémenter.

## Sommaire

1. [Résumé pour la soutenance](#1-résumé-pour-la-soutenance)
2. [Objectif et non-objectifs](#2-objectif-et-non-objectifs)
3. [Architecture](#3-architecture)
4. [Modèle de données](#4-modèle-de-données)
5. [API HTTP](#5-api-http)
6. [Mapping HRP → journal](#6-mapping-hrp--journal)
7. [Comportement de l'application Android](#7-comportement-de-lapplication-android)
8. [Serveur FastAPI](#8-serveur-fastapi)
9. [Contraintes réseau et dépannage](#9-contraintes-réseau-et-dépannage)
10. [Robustesse, reprise et sécurité](#10-robustesse-reprise-et-sécurité)
11. [Critères d'acceptation](#11-critères-dacceptation)
12. [Évolutions](#12-évolutions)
13. [Références](#13-références)

---

## 1. Résumé pour la soutenance

| Question | Réponse |
|---|---|
| Où passent les fichiers ? | Entre les téléphones, en UDP, via l'hôte relais. Le serveur ne voit jamais le contenu. |
| À quoi sert le serveur PC ? | À conserver l'historique : sessions, participants, transferts, états, tailles et empreintes SHA-256. |
| Que se passe-t-il si le serveur est coupé ? | Les transferts continuent normalement. Les journaux sont mis en file et envoyés au retour du serveur. |
| Le protocole change-t-il ? | Non. HRP v1.0 reste inchangé ; la journalisation est un canal HTTP séparé. |
| Pourquoi un serveur si l'app est hors Internet ? | Le serveur est sur le même réseau local (le hotspot). Aucun accès Internet n'est nécessaire. |

Ce qui change, ce qui ne change pas :

| Élément | Avant | Après |
|---|---|---|
| Transfert de fichiers | UDP, hôte relais | **inchangé** |
| Protocole HRP | v1.0 | **inchangé** |
| Dépendance à Internet | aucune | **aucune** |
| Serveur | aucun | FastAPI + PostgreSQL, **optionnel** |
| Panne du serveur | — | transferts OK, journaux en attente |

## 2. Objectif et non-objectifs

### Objectif

- Fournir un serveur PC Java avec une base de données pour journaliser les sessions et les transferts.
- Garder l'application utilisable sans serveur : la journalisation est **best-effort**.
- Ne pas mettre le serveur dans le chemin des données.
- Ne modifier ni le protocole HRP ni le fonctionnement du relais UDP.
- Donner au professeur une trace consultable : qui a envoyé quoi, à qui, quand, dans quel état, avec quelle empreinte.

### Non-objectifs (v1)

- Stocker les fichiers sur le serveur.
- Faire transiter les fichiers par le serveur ou remplacer l'hôte relais.
- Authentification forte (une clé API optionnelle suffit pour la démo).
- Journalisation temps réel.
- Journalisation des clients : **l'hôte seul journalise** en v1. Les clients pourront envoyer leurs propres événements plus tard.

## 3. Architecture

```
Client A ──UDP──▶ Téléphone hôte (relais, port 50000) ──UDP──▶ Client B
                         │
                         │ HTTP/JSON (hors bande)
                         ▼
                  PC : FastAPI (port 8080) ──SQLAlchemy──▶ PostgreSQL
```

- Le téléphone hôte crée un hotspot Wi-Fi.
- Le PC rejoint ce hotspot et exécute le serveur.
- L'hôte envoie les événements au serveur par HTTP ; les fichiers ne passent pas par ce canal.
- URL du serveur configurable dans l'application : `http://<ip-du-pc>:8080`.
- Aucun accès Internet n'est requis : le PC et le téléphone sont sur le même réseau local.
- Découverte automatique du serveur : **hors v1** (saisie manuelle de l'IP). Une découverte UDP broadcast pourra être ajoutée ensuite.

> Ne pas faire du PC le hotspot : l'application verrait un Wi-Fi et tenterait de rejoindre la passerelle au lieu de devenir hôte. La topologie de référence reste : **téléphone hôte = hotspot, PC = client Wi-Fi**.

## 4. Modèle de données

Trois tables suffisent pour la v1. Le schéma SQL de référence est dans [`journalisation-schema.sql`](journalisation-schema.sql).

### `sessions`

| Colonne | Type | Rôle |
|---|---|---|
| `id` | `UUID` | Identifiant de session généré par le téléphone hôte (`clientSessionId`) |
| `host_name` | `VARCHAR(64)` | Nom de l'hôte |
| `host_ip` | `VARCHAR(45)` | IP de l'hôte sur le hotspot (nullable) |
| `started_at` | `TIMESTAMP WITH TIME ZONE` | Début de session (horloge du téléphone) |
| `ended_at` | `TIMESTAMP WITH TIME ZONE` | Fin de session, nullable |
| `created_at`, `updated_at` | `TIMESTAMP WITH TIME ZONE` | Horodatage côté serveur (audit) |

L'identifiant est généré **sur le téléphone** (`UUID.randomUUID()` au démarrage de l'hôte), pas par le serveur. Cela permet de mettre les journaux en file et de les envoyer même après la fin de la session, sans dépendre de la disponibilité du serveur.

### `participants`

| Colonne | Type | Rôle |
|---|---|---|
| `id` | `BIGINT` | Clé technique |
| `session_id` | `UUID` | FK vers `sessions` |
| `device_id` | `INTEGER` | ID HRP : `0` = hôte, `1..7` = clients |
| `name` | `VARCHAR(64)` | Nom affiché |
| `role` | `VARCHAR(8)` | `HOST` ou `CLIENT` |
| `joined_at` | `TIMESTAMP WITH TIME ZONE` | Arrivée |
| `left_at` | `TIMESTAMP WITH TIME ZONE` | Départ, nullable |
| `left_reason` | `VARCHAR(64)` | `BYE`, `silence`, `hotspot coupé`… nullable |

Contrainte : `UNIQUE (session_id, device_id)`. L'hôte est enregistré comme participant `device_id = 0`.

### `transfers`

| Colonne | Type | Rôle |
|---|---|---|
| `id` | `BIGINT` | Clé technique |
| `session_id` | `UUID` | FK vers `sessions` |
| `transfer_id` | `INTEGER` | ID HRP du transfert (32 bits, non nul) |
| `src_id`, `src_name` | `INTEGER`, `VARCHAR(64)` | Expéditeur |
| `dst_id`, `dst_name` | `INTEGER`, `VARCHAR(64)` | Destinataire |
| `file_name` | `VARCHAR(255)` | Nom du fichier |
| `file_size` | `BIGINT` | Taille en octets |
| `state` | `VARCHAR(16)` | `WAITING_ACCEPT`, `SENDING`, `VERIFYING`, `COMPLETED`, `FAILED`, `CANCELLED` |
| `sha256` | `VARCHAR(64)` | Empreinte hexadécimale, nullable jusqu'à `FINISH` |
| `blocks_total`, `blocks_done` | `BIGINT` | Blocs (meilleur effort côté hôte) |
| `packets`, `retries` | `BIGINT` | TAKE observés, doublons observés |
| `started_at` | `TIMESTAMP WITH TIME ZONE` | READY |
| `ended_at` | `TIMESTAMP WITH TIME ZONE` | État final, nullable |
| `error_code` | `INTEGER` | Code HRP d'erreur, nullable |
| `error` | `TEXT` | Message lisible, nullable |
| `created_at`, `updated_at` | `TIMESTAMP WITH TIME ZONE` | Horodatage côté serveur (audit) |

Contrainte : `UNIQUE (session_id, transfer_id)`. Le `transfer_id` HRP n'est unique **que dans une session** ; la clé est donc le couple.

## 5. API HTTP

- Base : `http://<ip-du-pc>:8080`
- En-tête : `Content-Type: application/json`
- Authentification optionnelle : `X-Api-Key: <clé>` si le serveur est configuré avec une clé.
- Les écritures utilisent **`PUT` idempotent** : le client renvoie l'état complet de la ressource, le serveur fait un upsert. Un renvoi après coupure réseau ne crée pas de doublon.
- Les dates sont en **ISO-8601 UTC**, par exemple `2026-12-13T14:05:00Z`.

| Méthode | Chemin | Rôle |
|---|---|---|
| `GET` | `/api/health` | Test de disponibilité (bouton « Tester ») |
| `PUT` | `/api/sessions/{clientSessionId}` | Créer / mettre à jour une session (fin incluse) |
| `PUT` | `/api/sessions/{clientSessionId}/participants/{deviceId}` | Créer / mettre à jour un participant |
| `PUT` | `/api/sessions/{clientSessionId}/transfers/{transferId}` | Créer / mettre à jour un transfert |
| `GET` | `/api/sessions/{clientSessionId}` | Session + participants + transferts |
| `GET` | `/api/sessions?limit=50` | Liste des sessions |
| `GET` | `/api/transfers?limit=50` | Liste des transferts (tableau de bord) |
| `GET` | `/` | Page HTML de consultation (optionnelle) |

### Exemples de corps

Session :

```json
{
  "hostName": "Téléphone d'Awa",
  "hostIp": "192.168.43.1",
  "startedAt": "2026-12-13T14:04:30Z",
  "endedAt": null
}
```

Participant :

```json
{
  "deviceId": 1,
  "name": "Koffi",
  "role": "CLIENT",
  "joinedAt": "2026-12-13T14:05:02Z",
  "leftAt": null,
  "leftReason": null
}
```

Transfert :

```json
{
  "transferId": 132,
  "srcId": 1,
  "srcName": "Koffi",
  "dstId": 2,
  "dstName": "Awa",
  "fileName": "photo.jpg",
  "fileSize": 245760,
  "state": "COMPLETED",
  "sha256": "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08",
  "startedAt": "2026-12-13T14:05:10Z",
  "endedAt": "2026-12-13T14:05:22Z",
  "blocksTotal": 240,
  "blocksDone": 240,
  "packets": 242,
  "retries": 2,
  "errorCode": null,
  "error": null
}
```

### Réponses

| Code | Signification |
|---|---|
| `200` | `GET` réussi |
| `204` | `PUT` accepté (aucun corps) |
| `400` | JSON ou champ invalide : le client abandonne l'événement |
| `401` | Clé API absente ou invalide : le client désactive la journalisation |
| `404` | Session parente inconnue : le client réessaie après l'événement de session |
| `5xx` | Erreur serveur ou BD : le client réessaie avec backoff |

Le serveur ne crée pas de session implicitement à partir d'un participant ou d'un transfert : l'événement de session doit arriver en premier. Le client préserve l'ordre et réessaie en cas de `404`.

## 6. Mapping HRP → journal

L'hôte est le seul émetteur des journaux en v1. Il voit déjà tout ce qu'il faut dans le relais.

| Événement | Point d'accroche | Journal |
|---|---|---|
| Démarrage de l'hôte | `SessionManager.startHost()` | `PUT session` + `PUT participant 0` (`HOST`) |
| Arrêt demandé / hotspot coupé | `SessionManager.stop()` / `endSession()` | `PUT session` avec `endedAt` + `PUT participant 0` avec `leftAt` |
| `NEW` accepté | `HostSession.handleNew()` | `PUT participant` (`CLIENT`, `joinedAt`) |
| `BYE`, silence, départ | `HostSession.removeParticipant()` | `PUT participant` avec `leftAt` + `leftReason` |
| `READY` | `TransferRouter.onReady()` | `PUT transfer` (`WAITING_ACCEPT`, nom, taille, src/dst, `startedAt`) |
| `YES_READY` | `TransferRouter.route()` | `PUT transfer` (`SENDING`) |
| `TAKE` | `TransferRouter.route()` | Mise à jour de progression (au plus 1 fois/s) |
| `FINISH` | `TransferRouter.route()` | `PUT transfer` avec `sha256` et `VERIFYING` |
| `COMPLETE` | `TransferRouter.route()` | `PUT transfer` (`COMPLETED`, `endedAt`) |
| `CANCEL` | `TransferRouter.route()` | `PUT transfer` (`CANCELLED`, `endedAt`) |
| `ERROR` sur un transfert | `TransferRouter.route()` | `PUT transfer` (`FAILED`, `errorCode`, `error`, `endedAt`) |
| Participant parti pendant un transfert | `TransferRouter.onParticipantLeft()` | `PUT transfer` (`FAILED`, « participant parti ») |
| Route expirée | `TransferRouter.expireIdle()` | `PUT transfer` (`FAILED`, « route expirée ») si non terminé |

> Le relais continue de transmettre les datagrammes **tels quels**. La journalisation ne fait qu'observer les messages (`READY`, `TAKE`, `FINISH`, etc.) pour produire les événements ; elle ne modifie aucun paquet et ne change pas le routage.

### Progression : ne pas noyer le serveur

Un transfert peut représenter des milliers de `TAKE`. Il ne faut **pas** envoyer une requête par bloc.

- Envoyer immédiatement les changements d'état (`READY`, `YES_READY`, `FINISH`, `COMPLETE`, `CANCEL`, `ERROR`).
- Pour la progression, envoyer au maximum **une mise à jour par seconde et par transfert**.
- En cas de file d'attente, **coalescer** les progressions : une seule entrée en attente par transfert. L'état final remplace la progression en attente.
- Le compteur `retries` est une **approximation vue par l'hôte** (doublons `TAKE` ou `READY` renvoyés). Les compteurs exacts de l'émetteur restent dans l'application.

## 7. Comportement de l'application Android

### 7.1 `JournalClient`

Nouveau composant `logging/JournalClient.java` :

- Initialisé avec le contexte applicatif ; accessible depuis `SessionManager`.
- API : `enqueue(Event event)` — ne fait que déposer l'événement dans une file, jamais d'appel réseau sur le thread appelant.
- **Un seul thread worker** pour les envois HTTP.
- `HttpURLConnection` + `org.json` (bibliothèques déjà disponibles sur Android, aucune dépendance ajoutée).
- Timeouts courts : connexion 2 s, lecture 2 s.
- Aucune exception ne remonte dans le transfert UDP ni dans l'interface.

### 7.2 File persistante

- Fichier `journal-queue.jsonl` dans `filesDir`.
- Une ligne JSON par événement :

```json
{
  "eventId": "8f14e45f-ceea-467a-9d1b-1f2c3d4e5f60",
  "type": "TRANSFER_UPSERT",
  "sessionId": "0d9c1f5e-7a4b-4c2d-9e8f-1a2b3c4d5e6f",
  "key": "transfer:0d9c...:132",
  "payload": { "...": "..." },
  "attempts": 0,
  "nextAttemptAt": 0
}
```

- Clés de coalescence :
  - `session:{sessionId}`
  - `participant:{sessionId}:{deviceId}`
  - `transfer:{sessionId}:{transferId}`
- Une nouvelle entrée avec la même clé remplace l'ancienne (dernier état gagnant), sauf si l'ancienne est déjà finale (`COMPLETED`, `FAILED`, `CANCELLED`) : une finale n'est jamais écrasée par une progression.
- Écriture atomique (fichier temporaire puis renommage) pour éviter un fichier corrompu.
- Taille maximale : 5 000 événements. En cas de saturation, supprimer d'abord les progressions les plus anciennes, puis les autres événements les plus anciens.

### 7.3 Politique de reprise

| Situation | Action |
|---|---|
| `2xx` | Événement supprimé de la file |
| `400` / `401` | Événement abandonné (ou journalisation désactivée pour `401`), trace dans Logcat |
| `404` | Réessai après l'événement de session parente, avec un nombre limité de tentatives |
| `5xx`, timeout, réseau | Réessai avec backoff : 1 s, 2 s, 5 s, 10 s, 30 s (plafond) |
| App tuée | La file persiste ; elle est rechargée au prochain lancement et vidée |
| Serveur absent au démarrage | Aucun impact sur la session ; la file grossit |

### 7.4 Configuration

- URL du serveur, activation et clé API optionnelle stockées dans `SharedPreferences`.
- Réglage accessible depuis le menu de `StartFragment` : « Journalisation serveur… » avec champ URL, bouton « Tester » (`GET /api/health`) et interrupteur d'activation.
- Si l'URL est vide, la journalisation est désactivée.
- L'application reste pleinement fonctionnelle avec la journalisation désactivée.

### 7.5 Manifeste Android

- Ajouter `<uses-permission android:name="android.permission.INTERNET" />`.
- Autoriser le HTTP local : `android:usesCleartextTraffic="true"` sur `<application>` (ou une configuration de sécurité réseau limitée au réseau local). Le HTTP en clair est acceptable sur un hotspot isolé pour la démo ; en production, passer en HTTPS.
- Aucune autre permission n'est nécessaire : le serveur est sur le réseau local, pas sur Internet.

## 8. Serveur FastAPI

### 8.1 Stack

| Élément | Choix |
|---|---|
| Langage | Python 3.11+ |
| Framework | FastAPI |
| Serveur ASGI | Uvicorn |
| Validation | Pydantic v2 |
| Persistance | SQLAlchemy 2 + Alembic |
| Driver PostgreSQL | psycopg 3 (`psycopg[binary]`) |
| BD | PostgreSQL 16 |
| BD de démo | PostgreSQL via Docker Compose |
| Documentation API | Swagger UI automatique sur `/docs` |

L'application Android reste en Java 11 ; le serveur est un projet Python séparé. Le contrat HTTP/JSON et le schéma SQL ne dépendent pas du langage du serveur.

### 8.2 Structure proposée

```
server/
├── pyproject.toml
├── requirements.txt
├── docker-compose.yml             (PostgreSQL)
├── .env.example
├── alembic.ini
├── migrations/
│   └── versions/0001_journalisation.py
├── app/
│   ├── main.py                    (FastAPI, routes, /health)
│   ├── db.py                      (engine, session)
│   ├── models.py                  (tables SQLAlchemy)
│   ├── schemas.py                 (Pydantic)
│   ├── settings.py                (DATABASE_URL, API key)
│   └── static/index.html          (dashboard optionnel)
└── tests/
    └── test_api.py
```

### 8.3 Démarrage

```bash
cd server
python -m venv .venv
source .venv/bin/activate          # Windows : .venv\Scripts\activate
pip install -r requirements.txt

docker compose up -d db
alembic upgrade head

uvicorn app.main:app --host 0.0.0.0 --port 8080
```

Le serveur écoute sur le port **8080**. La documentation interactive est disponible sur `http://<ip-pc>:8080/docs` : pratique pour montrer l'API au professeur sans écrire de client. Sans Docker, installer PostgreSQL localement et adapter `DATABASE_URL`.

### 8.4 Configuration indicative

Fichier `.env` :

```dotenv
DATABASE_URL=postgresql+psycopg://hotrelay:hotrelay@localhost:5432/hotrelay
HOTRELAY_API_KEY=
```

- `HOTRELAY_API_KEY` vide = pas d'authentification (démo).
- Le mot de passe PostgreSQL de démo est défini dans `docker-compose.yml` ; le changer en production.
- Les migrations Alembic créent les tables à partir du schéma de référence.

### 8.5 Tableau de bord

- `GET /docs` : Swagger UI généré par FastAPI (gratuit, très utile pour la soutenance).
- `GET /` : page HTML statique avec un tableau des derniers transferts (optionnel).
- `GET /api/transfers?limit=50` : données JSON utilisées par la page.
- `GET /api/sessions/{id}` : détail d'une session.
- `psql` ou pgAdmin pour montrer directement les tables si le professeur préfère.

## 9. Contraintes réseau et dépannage

| Point | Recommandation |
|---|---|
| Topologie | Téléphone hôte = hotspot ; PC = client Wi-Fi du hotspot. |
| Isolation des clients | Désactiver l'isolation AP (AP isolation) sur le hotspot, sinon le PC n'est pas joignable. |
| Pare-feu du PC | Autoriser le port 8080 en entrée sur le réseau privé. |
| PC sans Wi-Fi | Utiliser un dongle USB Wi-Fi ou un routeur de laboratoire ; le PC doit être sur le même réseau que les téléphones. |
| IP du PC | Réserver une IP DHCP ou configurer une IP statique ; la saisir dans l'application. |
| Données mobiles | Si les requêtes n'arrivent pas, désactiver les données mobiles sur l'hôte ou lier le client HTTP au réseau du hotspot. |
| Internet | Inutile. Le serveur est joignable en local même sans Internet. |
| Heure | Les dates envoyées sont celles du téléphone ; le serveur ajoute `created_at`/`updated_at` pour l'audit. |
| Hôte en arrière-plan | Le service de session au premier plan garde déjà le processus et le Wi-Fi éveillés. |

## 10. Robustesse, reprise et sécurité

- **Le serveur est optionnel.** Aucune fonction de transfert ne doit dépendre de sa disponibilité.
- **Idempotence.** Les `PUT` peuvent être renvoyés sans créer de doublons grâce aux clés uniques.
- **File persistante.** Une coupure réseau ou un redémarrage de l'application ne perd pas les journaux déjà mis en file.
- **Ordre.** Session avant participants et transferts ; le client réessaie en cas de `404`.
- **Coalescence.** Les progressions sont regroupées pour éviter des milliers de requêtes.
- **Sécurité.** Réseau local isolé, clé API optionnelle, aucun contenu de fichier envoyé. Le HTTP en clair est limité à la démo ; en production, utiliser HTTPS.
- **Données personnelles.** Les noms d'appareils et les noms de fichiers sont journalisés : informer les utilisateurs et prévoir une durée de conservation (par exemple 30 jours) si le serveur est conservé.

## 11. Critères d'acceptation

1. Serveur démarré, un transfert effectué : les lignes `sessions`, `participants` et `transfers` existent, l'état final est `COMPLETED` et le `sha256` correspond au fichier.
2. Serveur coupé pendant un transfert : le transfert aboutit normalement ; la file grossit ; au redémarrage du serveur, les lignes apparaissent sans doublon.
3. Deux `PUT` identiques : une seule ligne en base.
4. Progression : au plus une requête par seconde et par transfert ; l'état final est toujours présent.
5. Application sans serveur configuré : aucun ralentissement, aucune ANR, transferts inchangés.
6. `GET /api/transfers` renvoie un JSON exploitable ; la page `/` (si activée) affiche les derniers transferts.

### 11.1 Démonstration en 5 minutes

1. Le PC rejoint le hotspot Wi-Fi du téléphone hôte.
2. Lancer PostgreSQL et le serveur ; vérifier `http://localhost:8080/api/health` et `http://localhost:8080/docs`.
3. Dans l'application : menu ⋮ → « Journalisation serveur… », saisir `http://<ip-pc>:8080`, puis « Tester ».
4. Démarrer le relais sur le téléphone hôte, connecter un second téléphone, envoyer un fichier.
5. Ouvrir `http://<ip-pc>:8080/docs` (Swagger) ou `http://<ip-pc>:8080/` (dashboard) : la session, les participants et le transfert apparaissent.
6. Couper le serveur, envoyer un second fichier : le transfert aboutit ; redémarrer le serveur : les lignes du second transfert apparaissent.

## 12. Évolutions

- Journalisation côté client (expéditeur et destinataire) pour des compteurs exacts.
- Découverte automatique du serveur en UDP broadcast.
- Clé API obligatoire et rotation.
- Tâche de purge des vieilles sessions.
- Tableau de bord avec filtres (session, état, date, appareil).
- Export CSV/PDF de l'historique.
- Archivage optionnel des fichiers sur le PC (non recommandé : contraire à l'esprit « les fichiers restent locaux »).

## 13. Références

- [`docs/protocole.md`](protocole.md) — protocole HRP v1.0 (inchangé).
- [`docs/journalisation-schema.sql`](journalisation-schema.sql) — schéma SQL de référence.
- `app/src/main/java/com/example/hotrelay/session/SessionManager.java` — cycle de vie de la session.
- `app/src/main/java/com/example/hotrelay/session/HostSession.java` — participants.
- `app/src/main/java/com/example/hotrelay/session/TransferRouter.java` — routage et événements de transfert.
- `app/src/main/java/com/example/hotrelay/protocol/Messages.java` — `READY`, `FINISH`, `COMPLETE`, `ERROR`.
