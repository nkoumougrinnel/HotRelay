# Ajouts à la spécification de journalisation

Complète [`journalisation.md`](journalisation.md) (v1.0 du 13 décembre 2026). En cas de contradiction, ce document gagne. HRP v1.0 et le relais UDP ne changent pas.

## 1. Sessions persistantes

Le serveur garde toutes les sessions. D'une session à l'autre, tout peut changer : relais, adresse, noms, ID.

- Identité d'une session : son UUID. Identité d'un participant : le couple `(session_id, device_id)`.
- Ne jamais relier deux participants parce qu'ils ont le même nom.
- Les noms sont copiés dans `participants` et `transfers` au moment des faits. Une session passée ne change plus d'affichage.
- L'app ne réutilise jamais un ID dans une session (`ParticipantRegistry`). Un téléphone qui revient reçoit un nouvel ID : c'est une nouvelle ligne, et c'est normal.
- À l'écran, une session se nomme par sa date et son heure : « Session du 31 décembre, 14:01 ».

## 2. Session interrompue

Si Android tue l'app de l'hôte, `endedAt` n'arrive jamais. Sans règle, la session resterait « En cours » pour toujours.

- L'hôte renvoie le `PUT session` toutes les 30 s tant que la session est ouverte.
- Dans la file de l'app, ce rappel n'écrase jamais un événement de session qui contient déjà `endedAt`.
- Le serveur met `updated_at` à son heure à chaque `PUT`, même si rien n'a changé.
- Le statut est calculé à la lecture, jamais stocké :

| Statut | Règle |
|---|---|
| `ENDED` (Terminée) | `ended_at` est renseigné |
| `ACTIVE` (En cours) | pas de `ended_at`, dernière mise à jour il y a moins de 90 s |
| `INTERRUPTED` (Interrompue) | pas de `ended_at`, dernière mise à jour il y a 90 s ou plus |

- Si le serveur était coupé puis revient, un `endedAt` reçu en retard fait passer la session à Terminée.
- Un transfert non terminé dans une session interrompue s'affiche « Échec », avec la raison « session interrompue ». C'est un affichage : la ligne en base ne change pas.

## 3. Cas d'échec manquant dans le routeur

Dans `TransferRouter`, quand `deliver()` échoue (dans `route()` ou `onReady()`), la route est supprimée et l'expéditeur reçoit `ERR_UNKNOWN_PARTICIPANT`. Il faut aussi journaliser `FAILED` avec « destinataire injoignable ». Sinon, le transfert reste « En cours » dans la base.

`Route` ne contient aujourd'hui que les ID. Pour envoyer l'état complet à chaque `PUT`, garder aussi les métadonnées utiles au journal : nom et taille du fichier, noms des deux participants, date de début, compteurs, empreinte. Le datagramme relayé reste identique, octet pour octet.

## 4. Champs ajoutés à l'API

`GET /api/sessions` renvoie, pour chaque session, les champs déjà prévus plus :

```json
{ "status": "ACTIVE", "participantsCount": 5, "transfersCount": 5 }
```

`GET /api/sessions/{id}` renvoie aussi `status`.

`GET /api/info` sert à la page d'accueil. Elle affiche l'adresse à saisir sur le téléphone, qui change dès que le PC rejoint un autre hotspot. L'adresse est relue à chaque appel :

```json
{ "addresses": ["192.168.43.112"], "port": 8080, "database": "ok" }
```

S'il y a plusieurs adresses privées (Wi-Fi, VirtualBox, Docker), les renvoyer toutes, celle du Wi-Fi en premier si elle est identifiable.

Si une clé API est configurée, elle est exigée pour les `PUT`. La consultation (`GET`) reste ouverte sur le réseau local.

## 5. Tout doit marcher sans Internet

- Aucun lien vers un CDN ou Google Fonts. Styles, polices et logo sont dans `serveur/static/`.
- **Swagger** : par défaut, `/docs` charge ses fichiers depuis un CDN et resterait vide pendant la démo. Les copier dans `static/` et les servir en local. Guide officiel : https://fastapi.tiangolo.com/how-to/custom-docs-ui-assets/
- À vérifier en coupant vraiment Internet sur le PC.

## 6. Android 17

Le projet a `targetSdk = 37`.

- **Réseau local** : sur un téléphone Android 17, une app qui cible l'API 37 a besoin de la permission d'exécution `ACCESS_LOCAL_NETWORK` pour tout trafic local, TCP et UDP. Le manifeste ne la déclare pas : le relais UDP lui-même est concerné, pas seulement le journal. La déclarer et la demander avant d'ouvrir le premier socket, avec un message clair en cas de refus.
- **HTTP en clair** : utiliser un `network_security_config.xml` plutôt que `usesCleartextTraffic` seul, qu'Android prévoit d'abandonner. L'IP du serveur change, donc une liste de domaines fixes ne suffit pas.
- `INTERNET` est déjà déclarée dans le manifeste.
- Vérifier ces points dans la documentation officielle Android avant de coder.

## 7. App : ce qui change dans l'interface

- Le menu ⋮ est supprimé, avec le mode automatique qu'il contenait : `isAutoStart`, `setAutoStart`, `maybeAuto`, `KEY_AUTO`, les chaînes `auto_*`.
- Le réglage du serveur s'ouvre en touchant la carte « Journal », sur l'écran « point d'accès activé » et dans la session de l'hôte. Les clients ne la voient pas.
- Quatre états pour cette carte : « Ajouter un serveur », « Journal prêt » ou « Journal à jour », « n événements en attente », « Journal arrêté » (clé refusée, `401`).

## 8. Critères d'acceptation ajoutés

7. App de l'hôte tuée en pleine session : après 90 s, le serveur affiche « Interrompue ».
8. Deux sessions avec un relais et des noms différents : la première garde ses noms et son adresse d'origine.
9. PC sans Internet : `/`, le détail d'un transfert et `/docs` s'affichent entièrement.
10. Destinataire injoignable : le transfert finit en `FAILED`, jamais bloqué en `SENDING`.
11. Sur Android 17, l'app demande l'accès au réseau local, puis le relais fonctionne.
