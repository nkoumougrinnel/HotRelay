"""Pages de consultation (maquettes serveur-1 à serveur-4).

Rendu côté serveur avec Jinja2 : l'échappement automatique transforme « <script> » dans un nom
de fichier ou d'appareil en texte inoffensif. Les données sont celles de la base, aucun exemple
n'est écrit dans le code.
"""
import uuid
from collections import OrderedDict
from pathlib import Path

from fastapi import APIRouter, Depends, HTTPException, Request
from fastapi.responses import HTMLResponse, RedirectResponse
from fastapi.templating import Jinja2Templates
from sqlalchemy.orm import Session as Db

from . import display, journal, netinfo
from .db import database_ok, get_db
from .settings import settings

templates = Jinja2Templates(directory=Path(__file__).parent / "templates")
templates.env.globals["d"] = display  # les gabarits appellent d.size(…), d.hm(…)…

router = APIRouter(include_in_schema=False)

# Actualisation automatique (static/refresh.js) : accueil et session en cours
HOME_REFRESH_MS = 5000
ACTIVE_REFRESH_MS = 2000


def _header(db: Db) -> dict:
    addresses = netinfo.local_addresses()
    return {
        "db_ok": database_ok(db),
        "address": f"{addresses[0]}:{settings.hotrelay_port}" if addresses else None,
        "addresses": addresses,
        "port": settings.hotrelay_port,
    }


def _session_cards(db: Db) -> list[dict]:
    return [{"s": s, "status": journal.session_status(s), "participants": p, "transfers": t}
            for s, p, t in journal.list_sessions(db, limit=50)]


def _grouped(cards: list[dict]) -> "OrderedDict[str, list[dict]]":
    """Liste latérale groupée par jour : « Aujourd'hui, 31 décembre », « Hier, 30 décembre »…"""
    ref = display.today()
    groups: OrderedDict[str, list[dict]] = OrderedDict()
    for c in cards:
        day = display.local(c["s"].started_at).date()
        groups.setdefault(display.day_heading(day, ref), []).append(c)
    return groups


@router.get("/", response_class=HTMLResponse)
def home(request: Request, db: Db = Depends(get_db)):
    """Accueil (serveur-1). S'il y a une session en cours, on l'affiche directement."""
    header = _header(db)
    cards: list[dict] = []
    if header["db_ok"]:
        active = journal.active_session(db)
        if active is not None:
            return RedirectResponse(f"/sessions/{active.id}", status_code=302)
        cards = _session_cards(db)
    return templates.TemplateResponse(request, "home.html", {
        **header, "cards": cards, "ref": display.today(), "refresh_ms": HOME_REFRESH_MS})


@router.get("/sessions/{session_id}", response_class=HTMLResponse)
def session_page(request: Request, session_id: uuid.UUID, db: Db = Depends(get_db)):
    """Session en cours (serveur-2) ou passée (serveur-4)."""
    s = journal.get_session(db, session_id)
    if s is None:
        raise HTTPException(status_code=404, detail="session inconnue")
    status = journal.session_status(s)
    return templates.TemplateResponse(request, "session.html", {
        **_header(db), "s": s, "status": status, "groups": _grouped(_session_cards(db)),
        "refresh_ms": ACTIVE_REFRESH_MS if status == "ACTIVE" else None})


@router.get("/sessions/{session_id}/transfers/{transfer_id}", response_class=HTMLResponse)
def transfer_page(request: Request, session_id: uuid.UUID, transfer_id: int,
                  db: Db = Depends(get_db)):
    """Détail d'un transfert (serveur-3)."""
    t = journal.get_transfer(db, session_id, transfer_id)
    if t is None:
        raise HTTPException(status_code=404, detail="transfert inconnu")
    status = journal.session_status(t.session)
    host = next((p for p in t.session.participants if p.device_id == 0), None)
    return templates.TemplateResponse(request, "transfer.html", {
        **_header(db), "t": t, "s": t.session, "status": status,
        "ts": display.transfer_status(t, status),
        "host_name": host.name if host else t.session.host_name,
        "refresh_ms": ACTIVE_REFRESH_MS if status == "ACTIVE" and t.state not in
        ("COMPLETED", "FAILED", "CANCELLED") else None})
