"""Format JSON de l'API (docs/journalisation.md §5). Pydantic vérifie chaque champ reçu.

Les champs sont en camelCase dans le JSON (hostName) et en snake_case en Python (host_name).
Les dates doivent porter un fuseau (« 2026-12-13T14:05:00Z ») : une date sans fuseau est refusée.
"""
import uuid
from typing import Literal

from pydantic import AwareDatetime, BaseModel, ConfigDict, Field, model_validator
from pydantic.alias_generators import to_camel

# Un transfer_id HRP vaut ID × 2^24 + compteur : il tient dans un INTEGER PostgreSQL (31 bits)
INT32_MAX = 2**31 - 1

State = Literal["WAITING_ACCEPT", "SENDING", "VERIFYING", "COMPLETED", "FAILED", "CANCELLED"]
Status = Literal["ACTIVE", "ENDED", "INTERRUPTED"]


class CamelModel(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, from_attributes=True)


# ----------------------------------------------------------------------------------------------
# Corps des PUT (envoyés par le téléphone hôte)
# ----------------------------------------------------------------------------------------------

class SessionIn(CamelModel):
    host_name: str = Field(min_length=1, max_length=64)
    host_ip: str | None = Field(default=None, max_length=45)
    started_at: AwareDatetime
    ended_at: AwareDatetime | None = None


class ParticipantIn(CamelModel):
    device_id: int = Field(ge=0, le=255)
    name: str = Field(min_length=1, max_length=64)
    role: Literal["HOST", "CLIENT"]
    joined_at: AwareDatetime
    left_at: AwareDatetime | None = None
    left_reason: str | None = Field(default=None, max_length=64)


class TransferIn(CamelModel):
    transfer_id: int = Field(ge=1, le=INT32_MAX)
    src_id: int = Field(ge=0, le=255)
    src_name: str = Field(min_length=1, max_length=64)
    dst_id: int = Field(ge=0, le=255)
    dst_name: str = Field(min_length=1, max_length=64)
    file_name: str = Field(min_length=1, max_length=255)
    file_size: int = Field(ge=0)
    state: State
    sha256: str | None = Field(default=None, pattern=r"^[0-9a-fA-F]{64}$")
    started_at: AwareDatetime
    ended_at: AwareDatetime | None = None
    blocks_total: int = Field(default=0, ge=0)
    blocks_done: int = Field(default=0, ge=0)
    packets: int = Field(default=0, ge=0)
    retries: int = Field(default=0, ge=0)
    error_code: int | None = None
    error: str | None = Field(default=None, max_length=1000)

    @model_validator(mode="after")
    def different_ends(self):
        if self.src_id == self.dst_id:
            raise ValueError("srcId et dstId doivent être différents")
        return self


# ----------------------------------------------------------------------------------------------
# Réponses des GET
# ----------------------------------------------------------------------------------------------

class ParticipantOut(ParticipantIn):
    pass


class TransferOut(TransferIn):
    session_id: uuid.UUID


class TransferListItem(TransferOut):
    host_name: str


class SessionOut(SessionIn):
    id: uuid.UUID
    status: Status
    participants_count: int
    transfers_count: int


class SessionDetail(SessionOut):
    participants: list[ParticipantOut]
    transfers: list[TransferOut]


class Health(CamelModel):
    status: Literal["ok", "degraded"]
    database: Literal["ok", "error"]


class Info(CamelModel):
    addresses: list[str]
    port: int
    database: Literal["ok", "error"]
