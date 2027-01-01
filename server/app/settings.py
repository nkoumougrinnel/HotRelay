"""Réglages lus dans les variables d'environnement ou le fichier .env."""
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_file=".env", extra="ignore")

    # Base PostgreSQL (docker-compose.yml). Les tests peuvent passer une base SQLite.
    database_url: str = "postgresql+psycopg://hotrelay:hotrelay@localhost:5432/hotrelay"
    # Vide = pas de clé. Sinon, exigée dans l'en-tête X-Api-Key de chaque PUT.
    hotrelay_api_key: str = ""
    # Port affiché sur la page d'accueil (celui passé à uvicorn).
    hotrelay_port: int = 8080


settings = Settings()
