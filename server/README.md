# Serveur de journalisation HotRelay

Le téléphone hôte envoie ici l'historique des sessions et des transferts, par HTTP sur le réseau local. Les fichiers ne passent **jamais** par ce serveur. S'il est coupé, les transferts continuent, et le téléphone garde les événements pour plus tard.

Spécification : [`docs/journalisation.md`](../docs/journalisation.md), complétée par [`docs/journalisation-ajouts.md`](../docs/journalisation-ajouts.md).

## Démarrer

Il faut Python 3.10 ou plus récent, ainsi que Docker (pour PostgreSQL).

```bash
cd server
python3 -m venv .venv
source .venv/bin/activate          # Windows : .venv\Scripts\activate
pip install -r requirements.txt
cp .env.example .env               # réglages : base, clé API, port

docker compose up -d db            # PostgreSQL 16
alembic upgrade head               # crée les tables (migration 0001)

uvicorn app.main:app --host 0.0.0.0 --port 8080
```

Ouvrez ensuite `http://localhost:8080` : la page d'accueil affiche l'adresse à saisir sur le téléphone hôte.

- `--host 0.0.0.0` : le serveur accepte les téléphones du réseau, pas seulement le PC lui-même.
- Pare-feu : autorisez le port 8080 en entrée sur le réseau privé.
- L'installation (`pip install`, image Docker) demande Internet **une fois**. Ensuite, tout fonctionne hors ligne, Swagger compris.

## Ce que l'on peut montrer

| Adresse | Contenu |
|---|---|
| `/` | Adresse du PC, étapes, sessions enregistrées. S'il y a une session en cours, elle s'affiche directement. |
| `/sessions/{id}` | Une session : participants et transferts. Actualisée toutes les 2 s tant qu'elle est en cours. |
| `/sessions/{id}/transfers/{transferId}` | Détail d'un transfert : trajet, empreinte SHA-256, compteurs. |
| `/docs` | Swagger : toute l'API, essayable depuis le navigateur. |

## L'API en bref

| Méthode | Chemin | Rôle |
|---|---|---|
| `GET` | `/api/health` | Bouton « Tester » de l'app : `200` si tout va bien, `503` si la base ne répond pas |
| `GET` | `/api/info` | Adresses du PC, port, état de la base |
| `PUT` | `/api/sessions/{id}` | Créer ou mettre à jour une session |
| `PUT` | `/api/sessions/{id}/participants/{deviceId}` | Créer ou mettre à jour un participant |
| `PUT` | `/api/sessions/{id}/transfers/{transferId}` | Créer ou mettre à jour un transfert |
| `GET` | `/api/sessions`, `/api/sessions/{id}`, `/api/transfers` | Consultation |

Codes de réponse :
- `204` : événement enregistré.
- `400` : JSON invalide.
- `401` : clé API refusée.
- `404` : session inconnue (la session doit être envoyée avant ses participants et ses transferts).
- `503` : base injoignable (le téléphone réessaie plus tard).

## Choix expliqués

- **`PUT` idempotent.** Le téléphone renvoie à chaque fois l'état complet. Le serveur crée la ligne ou la remplace. Un renvoi après une coupure ne crée donc jamais de doublon.
- **Une fin ne s'efface jamais.**
  - Un rappel de session arrivé en retard, sans `endedAt`, ne rouvre pas une session terminée.
  - Une progression arrivée après « Réussi » ne fait pas revenir le transfert à « En cours ».
- **Statut calculé à la lecture** (jamais stocké) :
  - `ENDED` si `ended_at` est rempli ;
  - sinon `ACTIVE` si le dernier `PUT` date de moins de 90 s (l'hôte renvoie la session toutes les 30 s) ;
  - sinon `INTERRUPTED`.
- **Échappement.** Les pages sont produites par Jinja2, qui échappe automatiquement ce qui vient des téléphones. Un nom comme `<script>` s'affiche comme du texte, il ne s'exécute pas.
- **Hors ligne.** Polices, styles, logo et Swagger sont dans `app/static/`, sans aucun CDN.
- **Clé API.** `HOTRELAY_API_KEY` vide = pas de clé (démo). Sinon, elle est exigée pour les `PUT`, et la consultation reste ouverte.

## Organisation du code

```
app/
├── main.py        API JSON, Swagger hors ligne, codes d'erreur
├── pages.py       pages HTML (maquettes serveur-1 à serveur-4)
├── journal.py     écriture (upserts) et lecture, statut calculé
├── display.py     textes français : dates, tailles, durées, statuts
├── netinfo.py     adresses du PC, carte Wi-Fi en premier
├── models.py      tables SQLAlchemy (= docs/journalisation-schema.sql)
├── schemas.py     validation des JSON (Pydantic)
├── db.py, settings.py
├── templates/     gabarits Jinja2
└── static/        tokens.css, hotrelay.css, journal.css, polices, Swagger
migrations/        Alembic : 0001 reprend le schéma SQL de référence
tests/             pytest
```

## Tests

```bash
pip install -r requirements-dev.txt
pytest                                           # base SQLite en mémoire, rien à lancer

# Sur le vrai PostgreSQL, migration Alembic comprise :
docker compose exec db psql -U hotrelay -c "CREATE DATABASE hotrelay_test"
TEST_DATABASE_URL=postgresql+psycopg://hotrelay:hotrelay@localhost:5432/hotrelay_test pytest
```
