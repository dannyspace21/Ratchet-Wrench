"""Database migrations: new columns must reach EXISTING databases (create_all alone never adds them)."""

import sqlite3
from pathlib import Path

import pytest
from sqlalchemy import create_engine, text

from app import migrations as mig
from app.migrations import MigrationError, add_column, get_version, upgrade


def _engine(path: Path):
    return create_engine(f"sqlite:///{path}")


def _old_db(path: Path) -> None:
    """A database as 1.0.x created it: tables present, user_version 0, a real row in it."""
    con = sqlite3.connect(path)
    con.executescript("""
        CREATE TABLE entries (id TEXT PRIMARY KEY, kind TEXT NOT NULL DEFAULT 'maintenance', type_key TEXT NOT NULL DEFAULT 'custom');
        INSERT INTO entries (id, kind, type_key) VALUES ('e1', 'repair', 'brake_pads');
    """)
    con.commit(); con.close()


def _step_add_subtype(conn):
    add_column(conn, "entries", "subtype_key", "TEXT NOT NULL DEFAULT ''")


def test_old_database_is_upgraded_and_keeps_its_data(tmp_path):
    db = tmp_path / "rw.db"; _old_db(db)
    eng = _engine(db)
    steps = [(2, "subtype", _step_add_subtype)]
    assert upgrade(eng, existing=True, db_path=db, migrations=steps) == 2
    with eng.connect() as c:
        assert get_version(c) == 2
        row = c.execute(text("SELECT id, kind, type_key, subtype_key FROM entries")).one()
    assert tuple(row) == ("e1", "repair", "brake_pads", "")          # data kept, new column defaulted
    assert (tmp_path / "rw.db.bak-before-v1").exists()                 # a copy was saved first


def test_fresh_database_is_stamped_latest_without_running_steps(tmp_path):
    db = tmp_path / "fresh.db"; eng = _engine(db)
    with eng.begin() as c: c.execute(text("CREATE TABLE entries (id TEXT, subtype_key TEXT)"))  # create_all already made the newest layout
    ran = []
    steps = [(2, "never runs", lambda conn: ran.append(1))]
    assert upgrade(eng, existing=False, db_path=db, migrations=steps) == 2
    assert ran == [] and not list(tmp_path.glob("*.bak-*"))


def test_running_twice_is_harmless(tmp_path):
    db = tmp_path / "rw.db"; _old_db(db); eng = _engine(db)
    steps = [(2, "subtype", _step_add_subtype)]
    upgrade(eng, existing=True, db_path=db, migrations=steps)
    assert upgrade(eng, existing=True, db_path=db, migrations=steps) == 2
    with eng.begin() as c:
        add_column(c, "entries", "subtype_key", "TEXT")                # second add is a no-op, no error


def test_failing_step_changes_nothing_and_says_so(tmp_path):
    db = tmp_path / "rw.db"; _old_db(db); eng = _engine(db)

    def bad(conn):
        add_column(conn, "entries", "half_done", "TEXT")
        raise RuntimeError("boom")
    with pytest.raises(MigrationError, match="Nothing was changed"):
        upgrade(eng, existing=True, db_path=db, migrations=[(2, "bad", bad)])
    with eng.connect() as c:
        assert get_version(c) == 1
        assert "half_done" not in {r[1] for r in c.execute(text("PRAGMA table_info(entries)"))}   # rolled back
        assert c.execute(text("SELECT count(*) FROM entries")).scalar() == 1


def test_steps_run_in_order_and_a_database_from_the_future_is_refused(tmp_path):
    db = tmp_path / "rw.db"; _old_db(db); eng = _engine(db)
    order = []
    steps = [(3, "c", lambda conn: order.append(3)), (2, "b", lambda conn: order.append(2))]
    assert upgrade(eng, existing=True, db_path=db, migrations=steps) == 3 and order == [2, 3]
    with pytest.raises(MigrationError, match="newer Ratchet Wrench"):
        upgrade(eng, existing=True, db_path=db, migrations=[(2, "b", lambda conn: None)])


def test_bad_migration_lists_and_unsafe_names_are_rejected(tmp_path):
    eng = _engine(tmp_path / "x.db")
    with pytest.raises(MigrationError):
        upgrade(eng, existing=True, migrations=[(2, "a", lambda c: None), (2, "dup", lambda c: None)])
    with pytest.raises(MigrationError):
        upgrade(eng, existing=True, migrations=[(1, "baseline", lambda c: None)])
    with eng.begin() as c:
        with pytest.raises(ValueError):
            add_column(c, "entries; DROP TABLE entries", "x", "TEXT")


def test_the_real_app_stamps_its_database(client):
    """Start-up (init_db) on a brand-new database leaves it at the newest version."""
    from app.database import get_engine
    with get_engine().connect() as c:
        assert get_version(c) == mig.latest_version()


def test_real_steps_upgrade_a_1_0_54_database_for_itemized_costs_and_entry_parts(tmp_path):
    """The two real steps (issue #18, phases 5-6) on a file shaped like release 1.0.54: data kept, new columns empty (not zero)."""
    db = tmp_path / "rw.db"
    con = sqlite3.connect(db)
    con.executescript("""
        CREATE TABLE users (id TEXT PRIMARY KEY);
        CREATE TABLE vehicles (id TEXT PRIMARY KEY);
        CREATE TABLE entries (id TEXT PRIMARY KEY, kind TEXT NOT NULL DEFAULT 'maintenance', cost_cents INTEGER);
        INSERT INTO entries (id, kind, cost_cents) VALUES ('e1', 'repair', 38450), ('e2', 'maintenance', NULL);
    """)
    con.commit(); con.close()
    eng = _engine(db)
    assert upgrade(eng, existing=True, db_path=db) == mig.latest_version() >= 3
    with eng.connect() as c:
        cols = {r[1] for r in c.execute(text("PRAGMA table_info(entries)"))}
        rows = [tuple(r) for r in c.execute(text("SELECT id, kind, cost_cents, parts_cost_cents, labor_cost_cents, other_cost_cents FROM entries ORDER BY id"))]
        parts_cols = {r[1] for r in c.execute(text("PRAGMA table_info(entry_parts)"))}
    assert {"parts_cost_cents", "labor_cost_cents", "other_cost_cents"} <= cols
    assert rows == [("e1", "repair", 38450, None, None, None), ("e2", "maintenance", None, None, None, None)]
    assert {"entry_id", "name", "brand", "part_number", "origin", "quantity", "unit_cost_cents", "notes", "part_id"} <= parts_cols
    assert upgrade(eng, existing=True, db_path=db) == mig.latest_version()      # and a second start changes nothing
