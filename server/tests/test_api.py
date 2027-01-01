"""API du journal : PUT idempotents, ordre, statuts calculés, clé API, validation."""
from datetime import datetime, timedelta, timezone

from sqlalchemy import func, select

from app import models
from app.settings import settings

from .conftest import SID, iso, participant_body, session_body, transfer_body

SHA = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"


def count(db, model):
    return db.scalar(select(func.count()).select_from(model))


def test_health(client):
    r = client.get("/api/health")
    assert r.status_code == 200
    assert r.json() == {"status": "ok", "database": "ok"}


def test_info_donne_le_port_et_des_adresses_privees(client):
    r = client.get("/api/info").json()
    assert r["port"] == settings.hotrelay_port
    assert r["database"] == "ok"
    assert all(not a.startswith("127.") for a in r["addresses"])


def test_session_creee_puis_lue(client):
    assert client.put(f"/api/sessions/{SID}", json=session_body()).status_code == 204
    r = client.get(f"/api/sessions/{SID}")
    assert r.status_code == 200
    body = r.json()
    assert body["hostName"] == "Hote Test"
    assert body["status"] == "ACTIVE"
    assert body["participants"] == [] and body["transfers"] == []


def test_put_repetes_une_seule_ligne(client, db):
    """Critère 3 : deux PUT identiques = une seule ligne en base."""
    s, p, t = session_body(), participant_body(1), transfer_body()
    for _ in range(2):
        assert client.put(f"/api/sessions/{SID}", json=s).status_code == 204
        assert client.put(f"/api/sessions/{SID}/participants/1", json=p).status_code == 204
        assert client.put(f"/api/sessions/{SID}/transfers/{t['transferId']}", json=t).status_code == 204
    assert count(db, models.Session) == 1
    assert count(db, models.Participant) == 1
    assert count(db, models.Transfer) == 1


def test_participant_avant_la_session_404(client):
    r = client.put(f"/api/sessions/{SID}/participants/1", json=participant_body(1))
    assert r.status_code == 404
    r = client.put(f"/api/sessions/{SID}/transfers/16777217", json=transfer_body())
    assert r.status_code == 404


def test_transfert_suit_ses_etats_jusqu_a_reussi(client):
    client.put(f"/api/sessions/{SID}", json=session_body())
    tid = 0x01000001
    for state, extra in [("WAITING_ACCEPT", {}), ("SENDING", {"blocksDone": 120}),
                         ("VERIFYING", {"blocksDone": 240, "sha256": SHA}),
                         ("COMPLETED", {"blocksDone": 240, "sha256": SHA,
                                        "endedAt": iso(datetime.now(timezone.utc))})]:
        r = client.put(f"/api/sessions/{SID}/transfers/{tid}", json=transfer_body(tid, state=state, **extra))
        assert r.status_code == 204
    t = client.get(f"/api/sessions/{SID}").json()["transfers"][0]
    assert t["state"] == "COMPLETED" and t["sha256"] == SHA and t["blocksDone"] == 240


def test_progression_tardive_n_efface_pas_la_fin(client):
    """Un renvoi réseau d'une progression après COMPLETED ne fait pas revenir à « En cours »."""
    client.put(f"/api/sessions/{SID}", json=session_body())
    tid = 0x01000001
    done = transfer_body(tid, state="COMPLETED", blocksDone=240, sha256=SHA,
                         endedAt=iso(datetime.now(timezone.utc)))
    client.put(f"/api/sessions/{SID}/transfers/{tid}", json=done)
    client.put(f"/api/sessions/{SID}/transfers/{tid}", json=transfer_body(tid, state="SENDING", blocksDone=10))
    t = client.get(f"/api/sessions/{SID}").json()["transfers"][0]
    assert t["state"] == "COMPLETED" and t["blocksDone"] == 240


def test_destinataire_injoignable_finit_en_echec(client):
    """Critère 10 : le transfert finit en FAILED « destinataire injoignable », jamais bloqué."""
    client.put(f"/api/sessions/{SID}", json=session_body())
    tid = 0x01000001
    client.put(f"/api/sessions/{SID}/transfers/{tid}", json=transfer_body(tid, state="SENDING"))
    failed = transfer_body(tid, state="FAILED", errorCode=3, error="destinataire injoignable",
                           endedAt=iso(datetime.now(timezone.utc)))
    assert client.put(f"/api/sessions/{SID}/transfers/{tid}", json=failed).status_code == 204
    t = client.get(f"/api/sessions/{SID}").json()["transfers"][0]
    assert t["state"] == "FAILED" and t["error"] == "destinataire injoignable"
    page = client.get(f"/sessions/{SID}").text
    assert "Échec" in page and "destinataire injoignable" in page


# ----------------------------------------------------------------------------------------------
# Statut calculé : ACTIVE, ENDED, INTERRUPTED
# ----------------------------------------------------------------------------------------------

def test_statut_termine_avec_ended_at(client):
    client.put(f"/api/sessions/{SID}", json=session_body(endedAt=iso(datetime.now(timezone.utc))))
    assert client.get(f"/api/sessions/{SID}").json()["status"] == "ENDED"


def test_rappel_sans_ended_at_ne_rouvre_pas_la_session(client):
    body = session_body()
    client.put(f"/api/sessions/{SID}", json={**body, "endedAt": iso(datetime.now(timezone.utc))})
    client.put(f"/api/sessions/{SID}", json=body)  # rappel des 30 s arrivé en retard
    assert client.get(f"/api/sessions/{SID}").json()["status"] == "ENDED"


def test_interrompue_apres_90_s_sans_nouvelles(client, db):
    """Critère 7 : l'app de l'hôte est tuée, plus de PUT ; 90 s plus tard : « Interrompue »."""
    client.put(f"/api/sessions/{SID}", json=session_body())
    row = db.scalar(select(models.Session))
    row.updated_at = datetime.now(timezone.utc) - timedelta(seconds=91)
    db.commit()
    assert client.get(f"/api/sessions/{SID}").json()["status"] == "INTERRUPTED"
    # 89 s : encore en cours
    row.updated_at = datetime.now(timezone.utc) - timedelta(seconds=89)
    db.commit()
    assert client.get(f"/api/sessions/{SID}").json()["status"] == "ACTIVE"


def test_fin_recue_en_retard_passe_a_terminee(client, db):
    client.put(f"/api/sessions/{SID}", json=session_body())
    row = db.scalar(select(models.Session))
    row.updated_at = datetime.now(timezone.utc) - timedelta(minutes=10)
    db.commit()
    assert client.get(f"/api/sessions/{SID}").json()["status"] == "INTERRUPTED"
    client.put(f"/api/sessions/{SID}", json=session_body(endedAt=iso(datetime.now(timezone.utc))))
    assert client.get(f"/api/sessions/{SID}").json()["status"] == "ENDED"


def test_chaque_put_rafraichit_updated_at(client, db):
    body = session_body()
    client.put(f"/api/sessions/{SID}", json=body)
    row = db.scalar(select(models.Session))
    row.updated_at = datetime.now(timezone.utc) - timedelta(minutes=5)
    db.commit()
    client.put(f"/api/sessions/{SID}", json=body)  # même contenu
    db.expire_all()
    age = datetime.now(timezone.utc) - db.scalar(select(models.Session)).updated_at.replace(tzinfo=timezone.utc)
    assert age < timedelta(seconds=5)


def test_liste_des_sessions_avec_compteurs(client):
    client.put(f"/api/sessions/{SID}", json=session_body())
    for i in (0, 1, 2):
        client.put(f"/api/sessions/{SID}/participants/{i}", json=participant_body(i))
    client.put(f"/api/sessions/{SID}/transfers/16777217", json=transfer_body())
    [s] = client.get("/api/sessions").json()
    assert s["participantsCount"] == 3 and s["transfersCount"] == 1 and s["status"] == "ACTIVE"
    [t] = client.get("/api/transfers").json()
    assert t["hostName"] == "Hote Test" and t["sessionId"] == SID


def test_deux_sessions_gardent_leurs_noms(client):
    """Critère 8 : une nouvelle session avec un autre relais ne change pas la première."""
    other = "11111111-2222-4333-8444-555555555555"
    client.put(f"/api/sessions/{SID}", json=session_body(hostName="Premier", hostIp="192.168.43.1"))
    client.put(f"/api/sessions/{SID}/participants/1", json=participant_body(1, name="Ancien nom"))
    client.put(f"/api/sessions/{other}", json=session_body(hostName="Second", hostIp="10.42.0.1"))
    client.put(f"/api/sessions/{other}/participants/1", json=participant_body(1, name="Nouveau nom"))
    first = client.get(f"/api/sessions/{SID}").json()
    assert first["hostName"] == "Premier" and first["hostIp"] == "192.168.43.1"
    assert first["participants"][0]["name"] == "Ancien nom"


# ----------------------------------------------------------------------------------------------
# Validation et clé API
# ----------------------------------------------------------------------------------------------

def test_corps_invalides_400(client):
    client.put(f"/api/sessions/{SID}", json=session_body())
    url = f"/api/sessions/{SID}/transfers/16777217"
    bad = [
        transfer_body(sha256="pas-une-empreinte"),
        transfer_body(srcId=2, dstId=2),
        transfer_body(state="PERDU"),
        transfer_body(startedAt="2026-12-13T14:05:00"),  # sans fuseau
        transfer_body(fileSize=-1),
        {k: v for k, v in transfer_body().items() if k != "fileName"},
    ]
    for body in bad:
        assert client.put(url, json=body).status_code == 400, body
    assert client.put(f"/api/sessions/{SID}", json=session_body(hostName="")).status_code == 400
    assert client.put(f"/api/sessions/pas-un-uuid", json=session_body()).status_code == 400
    assert client.put(f"/api/sessions/{SID}/participants/1",
                      json=participant_body(1, role="ADMIN")).status_code == 400


def test_numero_de_l_adresse_different_du_corps_400(client):
    client.put(f"/api/sessions/{SID}", json=session_body())
    assert client.put(f"/api/sessions/{SID}/participants/2", json=participant_body(1)).status_code == 400
    assert client.put(f"/api/sessions/{SID}/transfers/5", json=transfer_body(6)).status_code == 400


def test_cle_api_exigee_pour_les_put_seulement(client):
    settings.hotrelay_api_key = "secret-demo"
    url = f"/api/sessions/{SID}"
    assert client.put(url, json=session_body()).status_code == 401
    assert client.put(url, json=session_body(), headers={"X-Api-Key": "mauvaise"}).status_code == 401
    assert client.put(url, json=session_body(), headers={"X-Api-Key": "secret-demo"}).status_code == 204
    assert client.get(url).status_code == 200  # la consultation reste ouverte
    assert client.get("/api/health").status_code == 200
