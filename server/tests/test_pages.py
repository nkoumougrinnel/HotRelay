"""Pages HTML : vraies données, échappement, aucun exemple en dur, aucune ressource Internet."""
import html
import re
from datetime import datetime, timedelta, timezone
from pathlib import Path

from sqlalchemy import select

from app import models

from .conftest import SID, iso, participant_body, session_body, transfer_body

APP = Path(__file__).parent.parent / "app"
# Noms, fichiers et adresses des maquettes : ils ne doivent apparaître nulle part dans le code
MOCKUP_SAMPLES = ["Koffi", "Awa", "Aïcha", "Moussa", "Paul", "photo.jpg", "rapport_tp_reseau",
                  "consignes_tp", "video_demo", "192.168.43.112", "10.42.118.1", "55c64d0f"]


def test_accueil_sans_session(client):
    r = client.get("/")
    assert r.status_code == 200
    assert "Aucune session en cours" in r.text
    assert "Serveur actif, base connectée" in r.text
    assert "Aucune session pour l'instant" in r.text


def test_accueil_redirige_vers_la_session_en_cours(client):
    client.put(f"/api/sessions/{SID}", json=session_body())
    r = client.get("/", follow_redirects=False)
    assert r.status_code == 302 and r.headers["location"] == f"/sessions/{SID}"


def test_accueil_liste_les_sessions_passees(client):
    client.put(f"/api/sessions/{SID}", json=session_body(endedAt=iso(datetime.now(timezone.utc))))
    text = html.unescape(client.get("/").text)  # l'apostrophe est échappée en &#39;
    assert "Aujourd'hui" in text and "Terminée" in text and "Relais : Hote Test, 192.168.43.1" in text


def test_session_en_cours_s_actualise(client):
    client.put(f"/api/sessions/{SID}", json=session_body())
    client.put(f"/api/sessions/{SID}/participants/0", json=participant_body(0, name="Relais Test"))
    client.put(f"/api/sessions/{SID}/participants/1", json=participant_body(1))
    client.put(f"/api/sessions/{SID}/transfers/16777217", json=transfer_body(state="SENDING", blocksDone=60))
    page = client.get(f"/sessions/{SID}").text
    assert "Session du " in page and "Page actualisée toutes les 2 s" in page
    assert 'data-refresh="2000"' in page
    assert "Relais, ID 0" in page and "ID 1, depuis" in page
    assert "En cours, 25 %" in page and "Client 1 → Client 2" in page and "à la fin" in page


def test_session_terminee_ne_s_actualise_plus(client):
    client.put(f"/api/sessions/{SID}", json=session_body(endedAt=iso(datetime.now(timezone.utc))))
    page = client.get(f"/sessions/{SID}").text
    assert "Terminée à" in page and "data-refresh" not in page
    assert "Noms et adresses tels qu'ils étaient pendant cette session" in page


def test_transfert_non_fini_d_une_session_interrompue_affiche_echec(client, db):
    client.put(f"/api/sessions/{SID}", json=session_body())
    client.put(f"/api/sessions/{SID}/transfers/16777217", json=transfer_body(state="SENDING"))
    row = db.scalar(select(models.Session))
    row.updated_at = datetime.now(timezone.utc) - timedelta(minutes=3)
    db.commit()
    page = client.get(f"/sessions/{SID}").text
    assert "Interrompue" in page and "session interrompue" in page
    # c'est un affichage : la base garde SENDING
    assert client.get(f"/api/sessions/{SID}").json()["transfers"][0]["state"] == "SENDING"


def test_detail_d_un_transfert_reussi(client):
    sha = "ab" * 32
    client.put(f"/api/sessions/{SID}", json=session_body())
    client.put(f"/api/sessions/{SID}/participants/0", json=participant_body(0, name="Relais Test"))
    start = datetime.now(timezone.utc) - timedelta(seconds=12)
    client.put(f"/api/sessions/{SID}/transfers/16777218", json=transfer_body(
        16777218, state="COMPLETED", sha256=sha, blocksDone=240, packets=242, retries=2,
        startedAt=iso(start), endedAt=iso(start + timedelta(seconds=12))))
    page = client.get(f"/sessions/{SID}/transfers/16777218").text
    assert "Réussi" in page and "Empreinte SHA-256 confirmée par le destinataire" in page
    assert sha in page and "240 / 240" in page and "242" in page
    assert "20 Ko/s" in page and "01000002" in page
    assert "Relais Test" in page and "Hôte, ID 0" in page and "reçu à" in page


def test_pages_inconnues_404(client):
    assert client.get("/sessions/11111111-2222-4333-8444-555555555555").status_code == 404
    client.put(f"/api/sessions/{SID}", json=session_body())
    assert client.get(f"/sessions/{SID}/transfers/99").status_code == 404


def test_noms_venus_du_telephone_echappes(client):
    """Un nom ou un fichier piégé s'affiche comme du texte, il ne s'exécute pas."""
    evil = '<script>alert("x")</script>'
    client.put(f"/api/sessions/{SID}", json=session_body(hostName=evil))
    client.put(f"/api/sessions/{SID}/participants/1", json=participant_body(1, name=evil))
    client.put(f"/api/sessions/{SID}/transfers/16777217",
               json=transfer_body(fileName=evil + ".jpg", srcName=evil, error=evil, state="FAILED",
                                  endedAt=iso(datetime.now(timezone.utc))))
    for url in (f"/sessions/{SID}", f"/sessions/{SID}/transfers/16777217"):
        page = client.get(url).text
        assert "<script>alert" not in page
        assert "&lt;script&gt;alert" in page
    # l'accueil (liste) aussi, une fois la session terminée
    client.put(f"/api/sessions/{SID}", json=session_body(hostName=evil, endedAt=iso(datetime.now(timezone.utc))))
    page = client.get("/").text
    assert "<script>alert" not in page and "&lt;script&gt;alert" in page


def test_swagger_servi_en_local(client):
    page = client.get("/docs").text
    assert "/static/swagger/swagger-ui-bundle.js" in page
    assert "/static/swagger/swagger-ui.css" in page
    assert "cdn." not in page and "unpkg" not in page
    assert client.get("/static/swagger/swagger-ui-bundle.js").status_code == 200
    assert client.get("/openapi.json").status_code == 200


def test_aucune_ressource_internet_dans_les_pages():
    """Critère 9 : rien ne se charge depuis Internet (CDN, Google Fonts)."""
    files = list((APP / "templates").glob("*.html")) + [
        APP / "static" / n for n in ("tokens.css", "hotrelay.css", "journal.css", "refresh.js")]
    for f in files:
        text = f.read_text(encoding="utf-8")
        urls = re.findall(r"(?:src|href|url)\s*[=(]\s*[\"']?(https?://[^\"') ]+)", text)
        assert not urls, f"{f.name} charge {urls}"


def test_aucun_exemple_des_maquettes_dans_le_code():
    files = [p for p in APP.rglob("*") if p.suffix in (".py", ".html", ".css", ".js")
             and "swagger" not in p.parts]
    for f in files:
        text = f.read_text(encoding="utf-8")
        for sample in MOCKUP_SAMPLES:  # mot entier : « Awa » ne doit pas accrocher « AwareDatetime »
            assert not re.search(rf"(?<!\w){re.escape(sample)}(?!\w)", text), f"« {sample} » dans {f.name}"
