# Tests réseau sur hotspot

Mesures faites avec deux téléphones connectés au même point d'accès, sans Internet.
L'écran de mesure est **HotRelay Banc UDP**, disponible uniquement en build debug
(`app/src/debug/`).

## Protocole

1. Téléphone A : ouvrir **HotRelay Banc UDP**, laisser le port `50001`, appuyer sur **Écouter**.
2. Téléphone B : saisir l'IP de A, choisir la taille, appuyer sur **Envoyer 1 000**.
3. Attendre le retour `RESULT …` sur B. A affiche aussi le total reçu.
4. Refaire trois fois par taille : 512, 1 024, 1 400 et 4 000 octets.
5. Noter les résultats dans le tableau.

Chaque paquet contient un en-tête de 16 octets (`MAGIC`, `run`, `total`, `seq`) suivi
de bourrage. Le récepteur compte les numéros de séquence uniques : les doublons ne sont
pas comptés, l'ordre d'arrivée n'a pas d'importance.

L'émetteur espace les paquets de 2 ms, soit environ deux secondes pour 1 000 paquets.
Le récepteur renvoie un résumé `RESULT run reçus total taille durée_ms`.

## Résultats

| Taille | Essai | Reçus / 1 000 | Perte | Durée | Remarques |
|---|---:|---:|---:|---:|---|
| 512 o | 1 | | | | |
| 512 o | 2 | | | | |
| 512 o | 3 | | | | |
| 1 024 o | 1 | | | | |
| 1 024 o | 2 | | | | |
| 1 024 o | 3 | | | | |
| 1 400 o | 1 | | | | |
| 1 400 o | 2 | | | | |
| 1 400 o | 3 | | | | |
| 4 000 o | 1 | | | | |
| 4 000 o | 2 | | | | |
| 4 000 o | 3 | | | | |

## Ce que l'on sait déjà

- Un `TAKE` HRP plein fait **1 044 octets** (20 octets d'en-tête + 1 024 octets de données),
  sous la limite d'environ 1 500 octets d'une trame Wi-Fi : pas de fragmentation IP.
- `UdpTransport` reçoit dans un tampon de **2 048 octets**. Les paquets de 4 000 octets
  ne peuvent donc pas être utilisés tels quels dans HRP ; cette taille sert seulement
  à observer le comportement d'UDP brut.
- UDP ne garantit ni l'ordre ni la livraison. Le protocole HRP compense avec les numéros
  de séquence, les acquittements `NICE` et les renvois.
