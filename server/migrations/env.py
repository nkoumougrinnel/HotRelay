"""Alembic : applique les migrations sur la base de DATABASE_URL (même réglage que le serveur)."""
from alembic import context
from sqlalchemy import create_engine

from app.models import Base
from app.settings import settings

target_metadata = Base.metadata


def run() -> None:
    url = context.config.attributes.get("database_url") or settings.database_url
    if context.is_offline_mode():
        context.configure(url=url, target_metadata=target_metadata, literal_binds=True)
        with context.begin_transaction():
            context.run_migrations()
        return
    engine = create_engine(url)
    with engine.connect() as connection:
        context.configure(connection=connection, target_metadata=target_metadata)
        with context.begin_transaction():
            context.run_migrations()


run()
