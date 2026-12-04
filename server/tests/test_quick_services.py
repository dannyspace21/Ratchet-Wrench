"""Issue #81: the Quick Log row is a per-user setting, so the web app and the phone show the same services."""
from sqlalchemy import create_engine, text


def test_the_quick_log_row_is_saved_and_returned_with_the_settings(client, admin):
    assert client.get("/api/auth/settings", headers=admin).json()["quick_services"] == ""
    r = client.put("/api/auth/settings", json={"quick_services": "oil_filter,wipers"}, headers=admin)
    assert r.status_code == 200 and r.json()["quick_services"] == "oil_filter,wipers"
    assert client.get("/api/auth/settings", headers=admin).json()["quick_services"] == "oil_filter,wipers"
    # the phone gets it with its sync
    assert client.get("/api/sync", headers=admin).json()["settings"]["quick_services"] == "oil_filter,wipers"
    # an empty value puts the usual five back
    assert client.put("/api/auth/settings", json={"quick_services": ""}, headers=admin).json()["quick_services"] == ""


def test_the_row_refuses_anything_that_is_not_a_list_of_type_keys(client, admin):
    for bad in ["Oil Filter", "a;b", "x" * 601, "oil filter"]:
        assert client.put("/api/auth/settings", json={"quick_services": bad}, headers=admin).status_code == 422, bad


def test_other_settings_do_not_clear_the_row(client, admin):
    client.put("/api/auth/settings", json={"quick_services": "oil_filter"}, headers=admin)
    client.put("/api/auth/settings", json={"theme": "dark"}, headers=admin)
    assert client.get("/api/auth/settings", headers=admin).json()["quick_services"] == "oil_filter"


def test_an_old_database_gets_the_column_and_keeps_its_settings(tmp_path):
    from app.migrations import MIGRATIONS
    step = dict((v, f) for v, _d, f in MIGRATIONS)[6]
    engine = create_engine(f"sqlite:///{tmp_path / 'old.db'}")
    with engine.begin() as conn:
        conn.execute(text("CREATE TABLE user_settings (user_id VARCHAR(36) PRIMARY KEY, theme VARCHAR(8) NOT NULL DEFAULT 'system')"))
        conn.execute(text("INSERT INTO user_settings (user_id, theme) VALUES ('u1', 'dark')"))
        step(conn)
        step(conn)   # running it again changes nothing
        row = conn.execute(text("SELECT theme, quick_services FROM user_settings")).one()
    assert tuple(row) == ("dark", "")
