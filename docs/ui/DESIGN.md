# HotRelay : règles de design

Un seul langage visuel pour l'application Android et la page du serveur de journalisation. Point de départ : le thème sombre de la branche `main` (PR 44, 13 décembre 2026), simplifié et corrigé.

## Principes

1. **L'orange est le relais.** Il marque l'action principale, l'hôte et ce qui circule. Rien d'autre.
2. **Le même mot partout.** Un transfert « Réussi » sur le téléphone est « Réussi » sur le serveur.
3. **Le trajet d'abord.** Expéditeur, hôte, destinataire : ce dessin explique le projet mieux qu'un texte.
4. **Le serveur est un témoin.** Il montre ce qui s'est passé et ne commande rien. S'il est coupé, l'app dit que les transferts continuent.

## Couleurs

Les noms sont ceux de `colors.xml`, repris tels quels en CSS : `@color/primary` devient `var(--primary)`. On passe de 28 couleurs à 14.

| À retirer de `colors.xml` | À utiliser |
|---|---|
| `primary` #EA580C, `rust_orange`, `orange_hotspot` | `primary` #FF7A2F |
| `white` sur un bouton orange | `on_primary` |
| `text_muted` | `text_secondary` |
| `page_bg`, `dark_slate`, `background` #0F172A | `background` #0B1220 |
| `dark_slate_card`, `secondary_card`, `divider` | `surface` |
| `badge_wifi_light` | `surface_high` |
| `badge_orange_light`, `primary_light`, `primary_dark` | `primary_container` |
| `accent_green`, `accent_green_dark`, `accent_green_light` | `status_green`, `status_green_bg` |
| `black`, `white` ailleurs | `text_primary` |

`status_red_bg` passe de #7F1D1D à #45191E pour que le texte rouge reste lisible.

Un seul fond : pas de bandeau d'une autre teinte en haut de l'écran. Ce sont les cartes (`surface`) qui créent les niveaux.

## Texte

Roboto, déjà la police d'Android. Six styles au lieu de douze tailles, rien sous 12. `mono` est réservé aux adresses, empreintes et identifiants.

Les titres de section s'écrivent normalement, sans capitales : « Transferts », pas « TRANSFERTS ». On écrit des phrases courtes, on vouvoie, on nomme l'action exacte : « Démarrer le relais ».

## Formes

Cartes à 16, boutons et champs à 12, contour de 1 px, aucune ombre. Icônes Material pleines, 24 px, teintées par `text_primary` ou la couleur d'état. Un appareil est toujours l'icône de téléphone. Pas d'emoji dans l'interface.

## Sessions

Le serveur garde toutes les sessions, et tout peut changer de l'une à l'autre : relais, adresse, noms, ID.

- Une session se nomme par sa date et son heure, « Session du 31 décembre, 14:01 », jamais par un nom de personne.
- Le relais est une information de la session : « Relais : Awa, 192.168.43.1 ».
- Une session passée garde les noms et adresses de l'époque. On ne relie pas deux participants parce qu'ils portent le même nom.
- Trois états : En cours, Terminée, Interrompue (plus de nouvelles, sans fin reçue).

## Sur le serveur

Le PC peut être sans Internet. Copier tout le dossier `serveur/static/` dans `server/app/static/` : variables, composants, polices et logo. Aucun lien vers un CDN.

### Tailles de texte

| Style | Taille / interligne | Graisse | Usage |
|---|---|---|---|
| `display` | 30 / 36 | 700 | Adresse à recopier : IP de l'hôte, adresse du serveur. |
| `title` | 22 / 28 | 700 | Titre d'écran, chiffre d'un compteur. |
| `strong` | 16 / 24 | 700 | Nom d'un appareil ou d'un fichier, bouton, titre de section. |
| `body` | 14 / 20 | 400 | Texte courant, états, cellules de tableau. |
| `caption` | 12 / 16 | 400 | Légende, unité, identifiant. Rien en dessous de 12. |
| `mono` | 14 / 20 | 500 | Adresse IP, port, empreinte SHA-256, identifiant de transfert. |

Sur Android : `sp` pour le texte, `dp` pour le reste.

### Espacements et rayons

- `space_1` 4px : Entre deux lignes d'un même libellé.
- `space_2` 8px : Entre une icône et son texte, entre deux tuiles.
- `space_3` 12px : Entre deux cartes.
- `space_4` 16px : Marge intérieure des cartes.
- `space_5` 24px : Entre deux sections, marge de page sur le serveur.
- `radius_small` 4px : Cases de la grille des paquets.
- `radius_control` 12px : Boutons, champs, pastilles d'icône.
- `radius_card` 16px : Cartes, tuiles, tableau.

## Composants

### Bouton

Un seul bouton principal par écran, orange avec texte `on_primary`.

- **Secondaire** : contour `control_stroke`, pour une action sans conséquence (Tester).
- **Danger** : contour rouge, pour ce qui coupe la session (Arrêter le relais, Annuler l'envoi). Toujours suivi d'une confirmation.
- Le libellé dit l'action exacte. Hauteur minimale : 48.

### Statut

L'état d'un transfert : une icône et un mot, identiques dans l'app et sur le serveur.

| Valeur du journal | Mot affiché | Couleur |
|---|---|---|
| `WAITING_ACCEPT` | En attente | `primary` |
| `SENDING` | En cours, n % | `primary` |
| `VERIFYING` | Vérification | `primary` |
| `COMPLETED` | Réussi | `status_green` |
| `FAILED` | Échec : raison | `status_red` |
| `CANCELLED` | Annulé | `text_secondary` |

Une connexion (« En ligne », « Serveur actif », session « En cours ») n'est pas un transfert : une simple pastille verte, sans coche (`hr-live`).

Jamais la couleur seule. La raison d'un échec suit toujours le mot.

### Trajet

L'image de HotRelay : expéditeur, hôte relais, destinataire, reliés par des paquets en pointillés.

- Le relais est toujours au centre, avec le logo.
- Si l'hôte est lui-même expéditeur ou destinataire, il n'y a que deux nœuds.
- `is-cut` grise le segment qui n'aboutit pas (participant parti).
- Dans un tableau, le trajet s'écrit « Aïcha → Paul ».

### Paquets

Le Stop-and-Wait rendu visible : 60 cases au plus, chacune pour un ou plusieurs blocs (`Transfer.gridCells()`).

Dessinée par une vue (`onDraw`), pas avec des emojis, qui changent d'un téléphone à l'autre. Une case renvoyée porte un point en plus de sa couleur.

Sur le téléphone seulement : le serveur reçoit des compteurs, pas le détail de chaque bloc.

### LigneTransfert

Un transfert dans la liste de l'app : nom, interlocuteur et taille, puis l'état.

- La barre n'apparaît que pendant l'envoi.
- Le nom du fichier se coupe au milieu, pour garder l'extension.
- Sur le serveur, la même information devient une ligne de tableau avec les mêmes mots.

### Journal

L'état de la journalisation, montré à l'hôte seulement.

- **À jour** : la file est vide.
- **En attente** : le serveur ne répond pas. Dire toujours que les transferts continuent. Ce n'est pas une erreur, donc pas de rouge.
- **Arrêté** : clé refusée (`401`). Un appui ouvre le réglage.
- **Ajouter un serveur** : rien n'est configuré. La carte reste discrète et ouvre le réglage, c'est le seul chemin pour y aller.
