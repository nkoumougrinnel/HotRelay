"""Base de test : SQLite en mémoire par défaut (rapide, rien à installer).

Pour tester sur le vrai PostgreSQL (et la migration Alembic) :
    TEST_DATABASE_URL=postgresql+psycopg://hotrelay:hotrelay@localhost:5432/hotrelay_test pytest
"""
import os
from datetime import datetime, timezone

import pytest
from fastapi.testclient import TestClient
from sqlalchemy import create_engine, text
from sqlalchemy.orm import sessionmaker
from sqlalchemy.pool import StaticPool

from app import models
from app.db import get_db
from app.main import app
from app.settings import settings

TEST_URL = os.environ.get("TEST_DATABASE_URL", "sqlite://")


def _make_engine():
    if TEST_URL.startswith("sqlite"):
        engine = create_engine(TEST_URL, connect_args={"check_same_thread": False},
                               poolclass=StaticPool)
        models.Base.metadata.create_all(engine)
        return engine
    # PostgreSQL : on repart de zéro et on applique la vraie migration Alembic
    from alembic import command
    from alembic.config import Config
    engine = create_engine(TEST_URL)
    with engine.begin() as c:
        c.execute(text("DROP VIEW IF EXISTS v_transfers"))
        c.execute(text("DROP TABLE IF EXISTS transfers, participants, sessions, alembic_version"))
    cfg = Config(os.path.join(os.path.dirname(__file__), "..", "alembic.ini"))
    cfg.set_main_option("script_location", os.path.join(os.path.dirname(__file__), "..", "migrations"))
    cfg.attributes["database_url"] = TEST_URL
    command.upgrade(cfg, "head")
    return engine


_engine = _make_engine()
TestSession = sessionmaker(bind=_engine, expire_on_commit=False)


@pytest.fixture(autouse=True)
def clean_db():
    with _engine.begin() as c:
        for table in ("transfers", "participants", "sessions"):
            c.execute(text(f"DELETE FROM {table}"))
    yield


@pytest.fixture
def db():
    s = TestSession()
    yield s
    s.close()


@pytest.fixture
def client():
    def override():
        s = TestSession()
        try:
            yield s
        finally:
            s.close()
    app.dependency_overrides[get_db] = override
    old_key = settings.hotrelay_api_key
    settings.hotrelay_api_key = ""
    yield TestClient(app)
    settings.hotrelay_api_key = old_key
    app.dependency_overrides.clear()


# ----------------------------------------------------------------------------------------------
# Corps de requête fabriqués pour les tests (aucune donnée d'exemple dans le code du serveur)
# ----------------------------------------------------------------------------------------------

SID = "0d9c1f5e-7a4b-4c2d-9e8f-1a2b3c4d5e6f"


def iso(dt: datetime) -> str:
    return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def session_body(**kw):
    body = {"hostName": "Hote Test", "hostIp": "192.168.43.1",
            "startedAt": iso(datetime.now(timezone.utc)), "endedAt": None}
    body.update(kw)
    return body


def participant_body(device_id=1, **kw):
    body = {"deviceId": device_id, "name": f"Client {device_id}",
            "role": "HOST" if device_id == 0 else "CLIENT",
            "joinedAt": iso(datetime.now(timezone.utc)), "leftAt": None, "leftReason": None}
    body.update(kw)
    return body


def transfer_body(transfer_id=0x01000001, **kw):
    body = {"transferId": transfer_id, "srcId": 1, "srcName": "Client 1", "dstId": 2,
            "dstName": "Client 2", "fileName": "essai.bin", "fileSize": 245760,
            "state": "WAITING_ACCEPT", "sha256": None,
            "startedAt": iso(datetime.now(timezone.utc)), "endedAt": None, "blocksTotal": 240,
            "blocksDone": 0, "packets": 0, "retries": 0, "errorCode": None, "error": None}
    body.update(kw)
    return body
