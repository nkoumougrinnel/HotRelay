"""Tables, identiques à docs/journalisation-schema.sql (créées par la migration Alembic 0001)."""
import uuid
from datetime import datetime

from sqlalchemy import (BigInteger, CheckConstraint, DateTime, ForeignKey, Integer, String, Text,
                        UniqueConstraint, Uuid, func)
from sqlalchemy.orm import DeclarativeBase, Mapped, mapped_column, relationship

FINAL_STATES = ("COMPLETED", "FAILED", "CANCELLED")
STATES = ("WAITING_ACCEPT", "SENDING", "VERIFYING") + FINAL_STATES

# BIGINT en PostgreSQL, INTEGER en SQLite (pour que l'auto-incrément marche dans les tests)
BigId = BigInteger().with_variant(Integer(), "sqlite")


class Base(DeclarativeBase):
    pass


class Session(Base):
    __tablename__ = "sessions"

    id: Mapped[uuid.UUID] = mapped_column(Uuid, primary_key=True)
    host_name: Mapped[str] = mapped_column(String(64))
    host_ip: Mapped[str | None] = mapped_column(String(45))
    started_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True)
    ended_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())

    participants: Mapped[list["Participant"]] = relationship(
        back_populates="session", order_by="Participant.device_id", cascade="all, delete-orphan")
    transfers: Mapped[list["Transfer"]] = relationship(
        back_populates="session", order_by="Transfer.started_at.desc()", cascade="all, delete-orphan")


class Participant(Base):
    __tablename__ = "participants"
    __table_args__ = (
        UniqueConstraint("session_id", "device_id", name="uq_participants_session_device"),
        CheckConstraint("device_id >= 0", name="ck_participants_device"),
        CheckConstraint("role IN ('HOST', 'CLIENT')", name="ck_participants_role"),
    )

    id: Mapped[int] = mapped_column(BigId, primary_key=True, autoincrement=True)
    session_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("sessions.id", ondelete="CASCADE", name="fk_participants_session"), index=True)
    device_id: Mapped[int] = mapped_column(Integer)
    name: Mapped[str] = mapped_column(String(64))
    role: Mapped[str] = mapped_column(String(8))
    joined_at: Mapped[datetime] = mapped_column(DateTime(timezone=True))
    left_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    left_reason: Mapped[str | None] = mapped_column(String(64))
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())

    session: Mapped[Session] = relationship(back_populates="participants")


class Transfer(Base):
    __tablename__ = "transfers"
    __table_args__ = (
        UniqueConstraint("session_id", "transfer_id", name="uq_transfers_session_transfer"),
        CheckConstraint("transfer_id <> 0", name="ck_transfers_transfer_id"),
        CheckConstraint("src_id >= 0 AND dst_id >= 0 AND src_id <> dst_id", name="ck_transfers_participants"),
        CheckConstraint("file_size >= 0", name="ck_transfers_file_size"),
        CheckConstraint("blocks_total >= 0 AND blocks_done >= 0", name="ck_transfers_blocks"),
        CheckConstraint("state IN ('WAITING_ACCEPT', 'SENDING', 'VERIFYING', 'COMPLETED', 'FAILED', "
                        "'CANCELLED')", name="ck_transfers_state"),
        CheckConstraint("sha256 IS NULL OR length(sha256) = 64", name="ck_transfers_sha256"),
    )

    id: Mapped[int] = mapped_column(BigId, primary_key=True, autoincrement=True)
    session_id: Mapped[uuid.UUID] = mapped_column(
        ForeignKey("sessions.id", ondelete="CASCADE", name="fk_transfers_session"), index=True)
    transfer_id: Mapped[int] = mapped_column(Integer)
    src_id: Mapped[int] = mapped_column(Integer)
    src_name: Mapped[str] = mapped_column(String(64))
    dst_id: Mapped[int] = mapped_column(Integer)
    dst_name: Mapped[str] = mapped_column(String(64))
    file_name: Mapped[str] = mapped_column(String(255))
    file_size: Mapped[int] = mapped_column(BigInteger)
    state: Mapped[str] = mapped_column(String(16), index=True)
    sha256: Mapped[str | None] = mapped_column(String(64))
    blocks_total: Mapped[int] = mapped_column(BigInteger, default=0)
    blocks_done: Mapped[int] = mapped_column(BigInteger, default=0)
    packets: Mapped[int] = mapped_column(BigInteger, default=0)
    retries: Mapped[int] = mapped_column(BigInteger, default=0)
    started_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), index=True)
    ended_at: Mapped[datetime | None] = mapped_column(DateTime(timezone=True))
    error_code: Mapped[int | None] = mapped_column(Integer)
    error: Mapped[str | None] = mapped_column(Text)
    created_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())
    updated_at: Mapped[datetime] = mapped_column(DateTime(timezone=True), server_default=func.now())

    session: Mapped[Session] = relationship(back_populates="transfers")
