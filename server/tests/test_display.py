"""Textes français des pages et choix de l'adresse affichée (fonctions pures)."""
import uuid
from datetime import date, datetime, timezone

from app import display, models
from app.netinfo import sort_addresses


def test_tailles_comme_dans_l_app():
    assert display.size(512) == "512 o"
    assert display.size(240 * 1024) == "240 Ko"
    assert display.size(int(1.8 * 1024 * 1024)) == "1,8 Mo"
    assert display.size(38 * 1024 * 1024) == "38,0 Mo"


def test_durees():
    assert display.duration(59) == "59 s"
    assert display.duration(130) == "2 min 10 s"
    assert display.duration(120) == "2 min"
    assert display.duration(3900) == "1 h 05 min"
    assert display.duration(-3) == "0 s"  # horloges décalées : jamais de durée négative


def test_jours():
    ref = date(2026, 12, 31)
    assert display.day_heading(date(2026, 12, 31), ref) == "Aujourd'hui, 31 décembre"
    assert display.day_heading(date(2026, 12, 30), ref) == "Hier, 30 décembre"
    assert display.day_heading(date(2026, 12, 2), ref) == "2 décembre"
    assert display.day_heading(date(2025, 8, 1), ref) == "1er août 2025"
    assert display.day_heading(date(2027, 1, 1), date(2027, 1, 1)) == "Aujourd'hui, 1er janvier"
    assert display.day_name(date(2026, 12, 30), ref) == "Hier"


def test_titre_de_session():
    start = datetime(2026, 12, 31, 14, 1, tzinfo=timezone.utc).astimezone()  # 14:01 heure locale ?
    s = models.Session(id=uuid.uuid4(), host_name="h", started_at=start)
    local = start.astimezone()
    day = "1er" if local.day == 1 else local.day
    month = display.MONTHS[local.month - 1]
    assert display.session_title(s, local.date()) == f"Session du {day} {month}, {local:%H:%M}"


def _t(state, **kw):
    base = dict(transfer_id=1, state=state, blocks_total=100, blocks_done=64, error=None,
                error_code=None, sha256=None, file_size=1000,
                started_at=datetime(2026, 1, 1, tzinfo=timezone.utc), ended_at=None)
    base.update(kw)
    return models.Transfer(**base)


def test_mots_de_statut():
    assert display.transfer_status(_t("SENDING"), "ACTIVE").word == "En cours, 64 %"
    assert display.transfer_status(_t("WAITING_ACCEPT"), "ACTIVE").word == "En attente"
    assert display.transfer_status(_t("VERIFYING"), "ACTIVE").word == "Vérification"
    assert display.transfer_status(_t("COMPLETED"), "ENDED").word == "Réussi"
    assert display.transfer_status(_t("CANCELLED"), "ENDED").word == "Annulé"
    failed = display.transfer_status(_t("FAILED", error="participant parti"), "ENDED")
    assert (failed.word, failed.reason) == ("Échec", "participant parti")
    by_code = display.transfer_status(_t("FAILED", error_code=3), "ENDED")
    assert by_code.reason == "erreur 3"


def test_session_interrompue_transfert_non_fini_en_echec():
    st = display.transfer_status(_t("SENDING"), "INTERRUPTED")
    assert (st.word, st.reason) == ("Échec", "session interrompue")
    # un transfert déjà réussi reste réussi
    assert display.transfer_status(_t("COMPLETED"), "INTERRUPTED").word == "Réussi"


def test_colonne_sha():
    assert display.sha_short(_t("SENDING")) == ("à la fin", False)
    assert display.sha_short(_t("CANCELLED")) == ("aucune", False)
    assert display.sha_short(_t("COMPLETED", sha256="55" * 32)) == ("55555555…", True)


def test_identifiant_hexadecimal():
    assert display.transfer_hex(_t("COMPLETED", transfer_id=0x01000002)) == "01000002"


def test_adresse_wifi_en_premier_virtuelles_a_la_fin():
    interfaces = {
        "lo": ["127.0.0.1"],
        "docker0": ["172.17.0.1"],
        "enp3s0": ["192.168.1.20"],
        "wlp2s0": ["192.168.43.50"],
        "vboxnet0": ["192.168.56.1"],
        "tun0": ["8.8.4.4"],           # publique : ignorée
        "eth1": ["169.254.3.4"],       # lien local : ignorée
    }
    assert sort_addresses(interfaces) == ["192.168.43.50", "192.168.1.20", "172.17.0.1", "192.168.56.1"]


def test_noms_windows():
    assert sort_addresses({"Ethernet": ["10.0.0.5"], "Wi-Fi": ["192.168.43.7"]})[0] == "192.168.43.7"
