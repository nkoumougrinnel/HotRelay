"""Écriture et lecture du journal. Aucune dépendance à HTTP : testable directement.

Règles (docs/journalisation.md et journalisation-ajouts.md) :
- PUT idempotent : le téléphone renvoie l'état complet, on crée la ligne ou on la remplace.
  Deux PUT identiques = une seule ligne (clés uniques session/device et session/transfert).
- updated_at prend l'heure du serveur à chaque PUT, même si rien n'a changé : c'est ce qui
  permet de distinguer une session « En cours » d'une session « Interrompue ».
- Une fin ne s'efface jamais : un renvoi tardif sans endedAt ne rouvre pas une session, une
  progression tardive ne fait pas revenir un transfert terminé à « En cours ».
"""
import uuid
from datetime import datetime, timedelta, timezone

from sqlalchemy import func, select
from sqlalchemy.orm import Session as Db

from . import models
from .schemas import ParticipantIn, SessionIn, TransferIn

# Sans nouvelles de l'hôte depuis 90 s (il renvoie la session toutes les 30 s) : interrompue
SILENCE_LIMIT = timedelta(seconds=90)


class UnknownSession(Exception):
    """PUT d'un participant ou d'un transfert avant la session : le téléphone réessaiera (404)."""


def now() -> datetime:
    return datetime.now(timezone.utc)


def as_utc(dt: datetime | None) -> datetime | None:
    """SQLite rend des dates sans fuseau : elles sont en UTC, on le rend explicite."""
    if dt is None or dt.tzinfo is not None:
        return dt
    return dt.replace(tzinfo=timezone.utc)


def session_status(s: models.Session, at: datetime | None = None) -> str:
    """Statut calculé à la lecture, jamais stocké : ENDED, ACTIVE ou INTERRUPTED."""
    if s.ended_at is not None:
        return "ENDED"
    at = at or now()
    return "ACTIVE" if at - as_utc(s.updated_at) < SILENCE_LIMIT else "INTERRUPTED"


# ----------------------------------------------------------------------------------------------
# Écriture (PUT)
# ----------------------------------------------------------------------------------------------

def put_session(db: Db, session_id: uuid.UUID, data: SessionIn) -> None:
    row = db.get(models.Session, session_id)
    if row is None:
        row = models.Session(id=session_id)
        db.add(row)
    row.host_name = data.host_name
    row.host_ip = data.host_ip
    row.started_at = data.started_at
    if data.ended_at is not None:  # rappel périodique sans endedAt : la fin déjà reçue reste
        row.ended_at = data.ended_at
    row.updated_at = now()
    db.commit()


def _require_session(db: Db, session_id: uuid.UUID) -> models.Session:
    row = db.get(models.Session, session_id)
    if row is None:
        raise UnknownSession(str(session_id))
    return row


def put_participant(db: Db, session_id: uuid.UUID, data: ParticipantIn) -> None:
    session = _require_session(db, session_id)
    row = db.scalar(select(models.Participant).where(
        models.Participant.session_id == session_id,
        models.Participant.device_id == data.device_id))
    if row is None:
        row = models.Participant(session_id=session_id, device_id=data.device_id)
        db.add(row)
    row.name = data.name
    row.role = data.role
    row.joined_at = data.joined_at
    if data.left_at is not None:
        row.left_at = data.left_at
        row.left_reason = data.left_reason
    row.updated_at = now()
    session.updated_at = now()  # l'hôte a donné des nouvelles
    db.commit()


def put_transfer(db: Db, session_id: uuid.UUID, data: TransferIn) -> None:
    session = _require_session(db, session_id)
    row = db.scalar(select(models.Transfer).where(
        models.Transfer.session_id == session_id,
        models.Transfer.transfer_id == data.transfer_id))
    if row is None:
        row = models.Transfer(session_id=session_id, transfer_id=data.transfer_id)
        db.add(row)
    elif row.state in models.FINAL_STATES and data.state not in models.FINAL_STATES:
        # Progression arrivée après la fin (renvoi réseau) : l'état final gagne.
        row.updated_at = now()
        session.updated_at = now()
        db.commit()
        return
    for field in ("src_id", "src_name", "dst_id", "dst_name", "file_name", "file_size", "state",
                  "started_at", "ended_at", "blocks_total", "blocks_done", "packets", "retries",
                  "error_code", "error"):
        setattr(row, field, getattr(data, field))
    if data.sha256 is not None:
        row.sha256 = data.sha256.lower()
    row.updated_at = now()
    session.updated_at = now()
    db.commit()


# ----------------------------------------------------------------------------------------------
# Lecture (GET et pages)
# ----------------------------------------------------------------------------------------------

def list_sessions(db: Db, limit: int = 50) -> list[tuple[models.Session, int, int]]:
    """Sessions les plus récentes d'abord, avec leurs nombres de participants et de transferts."""
    participants = (select(func.count(models.Participant.id))
                    .where(models.Participant.session_id == models.Session.id)
                    .scalar_subquery())
    transfers = (select(func.count(models.Transfer.id))
                 .where(models.Transfer.session_id == models.Session.id)
                 .scalar_subquery())
    rows = db.execute(select(models.Session, participants, transfers)
                      .order_by(models.Session.started_at.desc()).limit(limit))
    return [(s, p, t) for s, p, t in rows]


def get_session(db: Db, session_id: uuid.UUID) -> models.Session | None:
    return db.get(models.Session, session_id)


def get_transfer(db: Db, session_id: uuid.UUID, transfer_id: int) -> models.Transfer | None:
    return db.scalar(select(models.Transfer).where(
        models.Transfer.session_id == session_id,
        models.Transfer.transfer_id == transfer_id))


def list_transfers(db: Db, limit: int = 50) -> list[models.Transfer]:
    return list(db.scalars(select(models.Transfer)
                           .order_by(models.Transfer.started_at.desc()).limit(limit)))


def active_session(db: Db) -> models.Session | None:
    """La session en cours la plus récente, s'il y en a une."""
    for s, _, _ in list_sessions(db, limit=10):
        if session_status(s) == "ACTIVE":
            return s
    return None
