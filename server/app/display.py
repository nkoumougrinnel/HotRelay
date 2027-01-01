"""Textes affichés par les pages, en français. Fonctions pures : testées sans base ni navigateur.

Les heures sont stockées en UTC et affichées à l'heure locale du PC.
Les mots de statut sont ceux de l'app (DESIGN.md) : En attente, En cours n %, Vérification,
Réussi, Échec, Annulé.
"""
from dataclasses import dataclass
from datetime import date, datetime, timedelta

from . import models
from .journal import as_utc, now

MONTHS = ("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre",
          "octobre", "novembre", "décembre")


def local(dt: datetime) -> datetime:
    """Date UTC → heure locale du PC."""
    return as_utc(dt).astimezone()


def today() -> date:
    return now().astimezone().date()


def hm(dt: datetime) -> str:
    return local(dt).strftime("%H:%M")


def hms(dt: datetime) -> str:
    return local(dt).strftime("%H:%M:%S")


def day_month(d: date, ref: date) -> str:
    """« 31 décembre », « 1er janvier », avec l'année si ce n'est pas l'année en cours."""
    text = f"{'1er' if d.day == 1 else d.day} {MONTHS[d.month - 1]}"
    return text if d.year == ref.year else f"{text} {d.year}"


def day_name(d: date, ref: date) -> str:
    """« Aujourd'hui », « Hier », ou la date."""
    if d == ref:
        return "Aujourd'hui"
    if d == ref - timedelta(days=1):
        return "Hier"
    return day_month(d, ref)


def day_heading(d: date, ref: date) -> str:
    """Titre d'un groupe de la liste : « Aujourd'hui, 31 décembre », « Hier, 30 décembre »."""
    name = day_name(d, ref)
    return name if name == day_month(d, ref) else f"{name}, {day_month(d, ref)}"


def session_title(s: models.Session, ref: date | None = None) -> str:
    """« Session du 31 décembre, 14:01 » (journalisation-ajouts.md §1)."""
    ref = ref or today()
    return f"Session du {day_month(local(s.started_at).date(), ref)}, {hm(s.started_at)}"


def session_hours(s: models.Session) -> str:
    """« 14:01 », ou « 16:20 à 16:48 » une fois terminée."""
    return f"{hm(s.started_at)} à {hm(s.ended_at)}" if s.ended_at else hm(s.started_at)


def relay(s: models.Session) -> str:
    return f"{s.host_name}, {s.host_ip}" if s.host_ip else s.host_name


def plural(n: int, word: str) -> str:
    return f"{n} {word}" if n == 1 else f"{n} {word}s"


def size(n: int) -> str:
    """Comme l'app (FileInfo) : « 512 o », « 240 Ko », « 1,8 Mo », « 2,1 Go »."""
    if n < 1024:
        return f"{n} o"
    if n < 1024**2:
        return f"{n / 1024:.0f} Ko"
    if n < 1024**3:
        return f"{n / 1024**2:.1f} Mo".replace(".", ",")
    return f"{n / 1024**3:.1f} Go".replace(".", ",")


def duration(seconds: float) -> str:
    """« 59 s », « 2 min 10 s », « 1 h 05 min »."""
    s = max(0, int(seconds))
    if s < 60:
        return f"{s} s"
    if s < 3600:
        return f"{s // 60} min {s % 60} s" if s % 60 else f"{s // 60} min"
    return f"{s // 3600} h {s % 3600 // 60:02d} min"


def participant_detail(p: models.Participant) -> str:
    """« Relais, ID 0 », « ID 1, depuis 14:02 », « ID 4, 14:02 à 14:04 (silence) ».

    Tournures neutres : on ne connaît pas le genre des participants (« arrivé » / « arrivée »).
    """
    if p.role == "HOST":
        return f"Relais, ID {p.device_id}"
    if p.left_at is None:
        return f"ID {p.device_id}, depuis {hm(p.joined_at)}"
    text = f"ID {p.device_id}, {hm(p.joined_at)} à {hm(p.left_at)}"
    return f"{text} ({p.left_reason})" if p.left_reason else text


# ----------------------------------------------------------------------------------------------
# Statut d'un transfert
# ----------------------------------------------------------------------------------------------

@dataclass
class TransferStatus:
    word: str          # « En cours, 64 % », « Réussi »…
    css: str           # is-active, is-done, is-failed, is-cancelled
    icon: str          # nom de l'icône (templates/_icons.html)
    reason: str | None  # sous « Échec »
    percent: int | None  # barre de progression, seulement pendant l'envoi
    finished: bool


def percent(t: models.Transfer) -> int:
    if t.blocks_total <= 0:
        return 0
    return min(100, t.blocks_done * 100 // t.blocks_total)


def transfer_status(t: models.Transfer, session_status: str) -> TransferStatus:
    """Statut affiché. Dans une session interrompue, un transfert non fini s'affiche « Échec,
    session interrompue » : c'est un affichage, la ligne en base ne change pas (ajouts §2)."""
    if t.state not in models.FINAL_STATES and session_status == "INTERRUPTED":
        return TransferStatus("Échec", "is-failed", "error", "session interrompue", None, True)
    if t.state == "WAITING_ACCEPT":
        return TransferStatus("En attente", "is-active", "schedule", None, None, False)
    if t.state == "SENDING":
        p = percent(t)
        return TransferStatus(f"En cours, {p} %", "is-active", "send", None, p, False)
    if t.state == "VERIFYING":
        return TransferStatus("Vérification", "is-active", "sync", None, None, False)
    if t.state == "COMPLETED":
        return TransferStatus("Réussi", "is-done", "check", None, None, True)
    if t.state == "FAILED":
        reason = t.error or (f"erreur {t.error_code}" if t.error_code is not None else None)
        return TransferStatus("Échec", "is-failed", "error", reason, None, True)
    return TransferStatus("Annulé", "is-cancelled", "remove", None, None, True)


def transfer_duration(t: models.Transfer, session_status: str) -> str:
    if t.ended_at is not None:
        return duration((as_utc(t.ended_at) - as_utc(t.started_at)).total_seconds())
    if session_status == "ACTIVE":
        return duration((now() - as_utc(t.started_at)).total_seconds())
    return "inconnue"


def sha_short(t: models.Transfer) -> tuple[str, bool]:
    """Colonne SHA-256 : (texte, en police mono ?)."""
    if t.sha256:
        return t.sha256[:8] + "…", True
    if t.state in models.FINAL_STATES:
        return "aucune", False
    return "à la fin", False


def throughput(t: models.Transfer) -> str | None:
    """Débit moyen « 20 Ko/s » sur la partie envoyée, si on connaît la durée."""
    if t.ended_at is None or t.blocks_total <= 0:
        return None
    seconds = (as_utc(t.ended_at) - as_utc(t.started_at)).total_seconds()
    if seconds <= 0:
        return None
    sent = t.file_size * min(t.blocks_done, t.blocks_total) / t.blocks_total
    return size(int(sent / seconds)) + "/s"


def transfer_hex(t: models.Transfer) -> str:
    """Identifiant HRP en hexadécimal sur 8 chiffres : 0x01000002 → « 01000002 »."""
    return f"{t.transfer_id:08x}"


def transfer_subtitle(t: models.Transfer) -> str:
    """« 240 Ko, envoyé à 14:05:10, reçu à 14:05:22 »."""
    text = f"{size(t.file_size)}, envoyé à {hms(t.started_at)}"
    if t.ended_at is not None and t.state == "COMPLETED":
        return f"{text}, reçu à {hms(t.ended_at)}"
    if t.ended_at is not None and t.state in models.FINAL_STATES:
        return f"{text}, arrêté à {hms(t.ended_at)}"
    return text
