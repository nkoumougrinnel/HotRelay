"""Connexion à la base : un moteur SQLAlchemy et une session par requête."""
from collections.abc import Iterator

from sqlalchemy import create_engine, text
from sqlalchemy.engine import Engine
from sqlalchemy.orm import Session, sessionmaker

from .settings import settings


def make_engine(url: str) -> Engine:
    # pool_pre_ping : si PostgreSQL a redémarré, la connexion morte est remplacée au lieu d'échouer.
    # connect_timeout : une base absente répond « injoignable » en 2 s au lieu de bloquer la page.
    args = {"connect_timeout": 2} if url.startswith("postgresql") else {}
    return create_engine(url, pool_pre_ping=True, connect_args=args)


engine = make_engine(settings.database_url)
SessionLocal = sessionmaker(bind=engine, expire_on_commit=False)


def get_db() -> Iterator[Session]:
    """Dépendance FastAPI : ouvre une session pour la requête et la ferme après."""
    db = SessionLocal()
    try:
        yield db
    finally:
        db.close()


def database_ok(db: Session) -> bool:
    """true si la base répond (utilisé par /api/health, /api/info et l'en-tête des pages)."""
    try:
        db.execute(text("SELECT 1"))
        return True
    except Exception:  # base arrêtée, mauvais mot de passe… : on le dit, on ne plante pas
        db.rollback()
        return False
