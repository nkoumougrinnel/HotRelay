"""Serveur de journalisation HotRelay : API JSON, pages de consultation et Swagger hors ligne.

Lancement : uvicorn app.main:app --host 0.0.0.0 --port 8080
"""
import hmac
import uuid
from pathlib import Path

from fastapi import Depends, FastAPI, Header, HTTPException, Query, Request, Response
from fastapi.exceptions import RequestValidationError
from fastapi.openapi.docs import get_swagger_ui_html
from fastapi.responses import JSONResponse
from fastapi.staticfiles import StaticFiles
from sqlalchemy.exc import OperationalError
from sqlalchemy.orm import Session as Db

from . import journal, models, netinfo
from .db import database_ok, get_db
from .pages import router as pages_router
from .schemas import (Health, Info, ParticipantIn, ParticipantOut, SessionDetail, SessionIn,
                      SessionOut, TransferIn, TransferListItem, TransferOut)
from .settings import settings

STATIC = Path(__file__).parent / "static"

app = FastAPI(
    title="HotRelay, journal",
    version="1.0",
    description="Historique des sessions et des transferts envoyé par le téléphone hôte. "
                "Les fichiers ne passent jamais par ce serveur.",
    # Swagger est servi plus bas avec des fichiers locaux : /docs marche sans Internet.
    docs_url=None,
    redoc_url=None,
)
app.mount("/static", StaticFiles(directory=STATIC), name="static")
app.include_router(pages_router)


@app.get("/docs", include_in_schema=False)
def swagger() -> Response:
    """Swagger UI avec ses fichiers dans static/swagger (par défaut, FastAPI les prend sur un CDN)."""
    return get_swagger_ui_html(
        openapi_url=app.openapi_url,
        title="HotRelay, API du journal",
        swagger_js_url="/static/swagger/swagger-ui-bundle.js",
        swagger_css_url="/static/swagger/swagger-ui.css",
        swagger_favicon_url="/static/hotrelay-logo.svg",
        # Pas de validateur en ligne (validator.swagger.io) : aucune requête vers Internet
        swagger_ui_parameters={"validatorUrl": None},
    )


# La spécification demande 400 pour un JSON invalide (FastAPI répond 422 par défaut).
@app.exception_handler(RequestValidationError)
async def invalid_body(request: Request, exc: RequestValidationError) -> JSONResponse:
    errors = [{"field": ".".join(str(p) for p in e["loc"][1:]), "message": e["msg"]}
              for e in exc.errors()]
    return JSONResponse(status_code=400, content={"detail": "requête invalide", "errors": errors})


# Base arrêtée pendant un PUT : 503, le téléphone garde l'événement et réessaiera plus tard.
@app.exception_handler(OperationalError)
async def database_down(request: Request, exc: OperationalError) -> JSONResponse:
    return JSONResponse(status_code=503, content={"detail": "base de données injoignable"})


def require_key(x_api_key: str | None = Header(default=None)) -> None:
    """Si une clé est configurée, chaque PUT doit la présenter. Les GET restent ouverts."""
    expected = settings.hotrelay_api_key
    if not expected:
        return
    if x_api_key is None or not hmac.compare_digest(x_api_key, expected):
        raise HTTPException(status_code=401, detail="clé API absente ou invalide")


# ----------------------------------------------------------------------------------------------
# État du serveur
# ----------------------------------------------------------------------------------------------

@app.get("/api/health", response_model=Health, tags=["état"],
         summary="Le serveur répond-il ? (bouton « Tester » de l'app)")
def health(response: Response, db: Db = Depends(get_db)) -> Health:
    ok = database_ok(db)
    if not ok:
        response.status_code = 503  # le serveur tourne, mais il ne peut rien enregistrer
    return Health(status="ok" if ok else "degraded", database="ok" if ok else "error")


@app.get("/api/info", response_model=Info, tags=["état"],
         summary="Adresses du PC à saisir sur le téléphone hôte")
def info(db: Db = Depends(get_db)) -> Info:
    return Info(addresses=netinfo.local_addresses(), port=settings.hotrelay_port,
                database="ok" if database_ok(db) else "error")


# ----------------------------------------------------------------------------------------------
# Écriture : PUT idempotents envoyés par le téléphone hôte
# ----------------------------------------------------------------------------------------------

@app.put("/api/sessions/{session_id}", status_code=204, dependencies=[Depends(require_key)],
         tags=["écriture"], summary="Créer ou mettre à jour une session (fin incluse)")
def put_session(session_id: uuid.UUID, body: SessionIn, db: Db = Depends(get_db)) -> Response:
    journal.put_session(db, session_id, body)
    return Response(status_code=204)


@app.put("/api/sessions/{session_id}/participants/{device_id}", status_code=204,
         dependencies=[Depends(require_key)], tags=["écriture"],
         summary="Créer ou mettre à jour un participant")
def put_participant(session_id: uuid.UUID, device_id: int, body: ParticipantIn,
                    db: Db = Depends(get_db)) -> Response:
    if body.device_id != device_id:
        raise HTTPException(status_code=400, detail="deviceId du corps différent de l'adresse")
    try:
        journal.put_participant(db, session_id, body)
    except journal.UnknownSession:
        raise HTTPException(status_code=404, detail="session inconnue : envoyer la session d'abord")
    return Response(status_code=204)


@app.put("/api/sessions/{session_id}/transfers/{transfer_id}", status_code=204,
         dependencies=[Depends(require_key)], tags=["écriture"],
         summary="Créer ou mettre à jour un transfert")
def put_transfer(session_id: uuid.UUID, transfer_id: int, body: TransferIn,
                 db: Db = Depends(get_db)) -> Response:
    if body.transfer_id != transfer_id:
        raise HTTPException(status_code=400, detail="transferId du corps différent de l'adresse")
    try:
        journal.put_transfer(db, session_id, body)
    except journal.UnknownSession:
        raise HTTPException(status_code=404, detail="session inconnue : envoyer la session d'abord")
    return Response(status_code=204)


# ----------------------------------------------------------------------------------------------
# Lecture
# ----------------------------------------------------------------------------------------------

def _session_out(s: models.Session, participants: int, transfers: int) -> SessionOut:
    return SessionOut(id=s.id, host_name=s.host_name, host_ip=s.host_ip,
                      started_at=journal.as_utc(s.started_at), ended_at=journal.as_utc(s.ended_at),
                      status=journal.session_status(s), participants_count=participants,
                      transfers_count=transfers)


def _participant_out(p: models.Participant) -> ParticipantOut:
    return ParticipantOut(device_id=p.device_id, name=p.name, role=p.role,
                          joined_at=journal.as_utc(p.joined_at), left_at=journal.as_utc(p.left_at),
                          left_reason=p.left_reason)


def _transfer_fields(t: models.Transfer) -> dict:
    return dict(session_id=t.session_id, transfer_id=t.transfer_id, src_id=t.src_id,
                src_name=t.src_name, dst_id=t.dst_id, dst_name=t.dst_name, file_name=t.file_name,
                file_size=t.file_size, state=t.state, sha256=t.sha256,
                started_at=journal.as_utc(t.started_at), ended_at=journal.as_utc(t.ended_at),
                blocks_total=t.blocks_total, blocks_done=t.blocks_done, packets=t.packets,
                retries=t.retries, error_code=t.error_code, error=t.error)


@app.get("/api/sessions", response_model=list[SessionOut], response_model_by_alias=True,
         tags=["lecture"], summary="Sessions, les plus récentes d'abord")
def sessions(limit: int = Query(default=50, ge=1, le=500), db: Db = Depends(get_db)):
    return [_session_out(s, p, t) for s, p, t in journal.list_sessions(db, limit)]


@app.get("/api/sessions/{session_id}", response_model=SessionDetail,
         response_model_by_alias=True, tags=["lecture"],
         summary="Une session avec ses participants et ses transferts")
def session_detail(session_id: uuid.UUID, db: Db = Depends(get_db)):
    s = journal.get_session(db, session_id)
    if s is None:
        raise HTTPException(status_code=404, detail="session inconnue")
    base = _session_out(s, len(s.participants), len(s.transfers))
    return SessionDetail(**base.model_dump(),
                         participants=[_participant_out(p) for p in s.participants],
                         transfers=[TransferOut(**_transfer_fields(t)) for t in s.transfers])


@app.get("/api/transfers", response_model=list[TransferListItem], response_model_by_alias=True,
         tags=["lecture"], summary="Derniers transferts, toutes sessions confondues")
def transfers(limit: int = Query(default=50, ge=1, le=500), db: Db = Depends(get_db)):
    return [TransferListItem(**_transfer_fields(t), host_name=t.session.host_name)
            for t in journal.list_transfers(db, limit)]
