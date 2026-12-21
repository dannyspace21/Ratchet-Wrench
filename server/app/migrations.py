"""
migrations.py — upgrades an EXISTING database to the newest layout.

Why this exists: `Base.metadata.create_all()` only creates tables that are missing.  It never adds a column to a
table that already exists, so a new column would be silently absent on every installed copy (the desktop app, the
Docker volume) and the server would fail on first use.  This module closes that gap.

How it works (kept deliberately small — no extra dependency):

  * The database's own `PRAGMA user_version` number says which layout it has.
  * Version 1 is the layout of every release up to and including 1.0.54 (the baseline).
  * `MIGRATIONS` lists the steps to go from N-1 to N.  Each step is a plain function taking a connection.
  * A brand-new database is created complete by create_all and stamped with the newest version.
  * An old database (tables present, version 0) is treated as version 1, then upgraded step by step.
  * Before the first pending step a copy of the database file is saved next to it (`*.bak-before-vN`), so a person
    can always go back; each step runs in its own transaction, so a failing step changes nothing and the app refuses
    to start with a clear message instead of running on a half-upgraded file.

Rules for writing a step: only ADD (columns with defaults / nullable, tables, indexes) — never drop or rewrite a
person's data — and make it safe to run twice (`add_column` checks first).
"""

from __future__ import annotations

import logging
import shutil
from collections.abc import Callable
from pathlib import Path

from sqlalchemy.engine import Connection, Engine

log = logging.getLogger("ratchet.migrations")

BASELINE = 1  # the layout shipped through release 1.0.54

Step = Callable[[Connection], None]

def _itemized_costs(conn: Connection) -> None:
    """Issue #18 phase 5: optional parts / labor / other split of an entry's cost (the total stays in cost_cents)."""
    for column in ("parts_cost_cents", "labor_cost_cents", "other_cost_cents"):
        add_column(conn, "entries", column, "INTEGER")


def _entry_parts(conn: Connection) -> None:
    """Issue #18 phase 6: the parts installed in an entry.  (create_all already makes the table on an upgraded file;
    this makes sure the step is complete on its own too.)"""
    conn.exec_driver_sql(
        "CREATE TABLE IF NOT EXISTS entry_parts ("
        "id VARCHAR(36) NOT NULL PRIMARY KEY, owner_id VARCHAR(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE, "
        "created_at DATETIME NOT NULL, updated_at DATETIME NOT NULL, deleted_at DATETIME, server_modified_at DATETIME NOT NULL, "
        "vehicle_id VARCHAR(36) NOT NULL REFERENCES vehicles(id) ON DELETE CASCADE, "
        "entry_id VARCHAR(36) NOT NULL REFERENCES entries(id) ON DELETE CASCADE, "
        "name VARCHAR(128) NOT NULL, brand VARCHAR(64) NOT NULL, part_number VARCHAR(64) NOT NULL, origin VARCHAR(12) NOT NULL, "
        "quantity INTEGER NOT NULL, unit_cost_cents INTEGER, notes TEXT NOT NULL, part_id VARCHAR(36))")
    for column in ("owner_id", "server_modified_at", "vehicle_id", "entry_id"):
        conn.exec_driver_sql(f"CREATE INDEX IF NOT EXISTS ix_entry_parts_{column} ON entry_parts ({column})")


def _purchase_info(conn: Connection) -> None:
    """Issue #17: how a vehicle was acquired.  Every column is optional ("not entered" is NULL / empty, never zero), so every
    existing vehicle keeps working unchanged.  (Room for a later "estimated market value": one more nullable column, one more step.)"""
    add_column(conn, "vehicles", "purchase_price_cents", "INTEGER")
    add_column(conn, "vehicles", "purchase_date", "DATE")
    add_column(conn, "vehicles", "purchase_mileage", "INTEGER")
    add_column(conn, "vehicles", "purchase_type", "VARCHAR(8) NOT NULL DEFAULT ''")


def _kind_confirmed(conn: Connection) -> None:
    """Issue #67: "Keep as is" on a record's suggested category is now saved with the record (and synced), not only on one device."""
    add_column(conn, "entries", "kind_confirmed", "BOOLEAN NOT NULL DEFAULT 0")


def _quick_services(conn: Connection) -> None:
    """The Quick Log row on Add Service is a per-user setting shared by the web app and the phone."""
    if not conn.exec_driver_sql("SELECT 1 FROM sqlite_master WHERE type='table' AND name='user_settings'").first():
        return  # a fresh table is created with the column by create_all
    add_column(conn, "user_settings", "quick_services", "VARCHAR(600) NOT NULL DEFAULT ''")


def _report_name(conn: Connection) -> None:
    """Issue #86: the name printed as "Prepared by" on the complete report's cover, shared by the web app and the phone."""
    if not conn.exec_driver_sql("SELECT 1 FROM sqlite_master WHERE type='table' AND name='user_settings'").first():
        return
    add_column(conn, "user_settings", "report_name", "VARCHAR(120) NOT NULL DEFAULT ''")


def _service_board(conn: Connection) -> None:
    """D143: Service Board jobs, the time a job took (entries.minutes), a basket item's job, and the shop labor rate."""
    conn.exec_driver_sql(
        "CREATE TABLE IF NOT EXISTS jobs ("
        "id VARCHAR(36) NOT NULL PRIMARY KEY, owner_id VARCHAR(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE, "
        "created_at DATETIME NOT NULL, updated_at DATETIME NOT NULL, deleted_at DATETIME, server_modified_at DATETIME NOT NULL, "
        "vehicle_id VARCHAR(36) NOT NULL REFERENCES vehicles(id) ON DELETE CASCADE, "
        "title VARCHAR(128) NOT NULL, type_key VARCHAR(64) NOT NULL, reminder_id VARCHAR(36), recall_id VARCHAR(36), "
        "status VARCHAR(12) NOT NULL, started_at DATETIME, done_at DATETIME, entry_id VARCHAR(36), notes TEXT NOT NULL)")
    for column in ("owner_id", "server_modified_at", "vehicle_id"):
        conn.exec_driver_sql(f"CREATE INDEX IF NOT EXISTS ix_jobs_{column} ON jobs ({column})")
    if conn.exec_driver_sql("SELECT 1 FROM sqlite_master WHERE type='table' AND name='entries'").first():
        add_column(conn, "entries", "minutes", "INTEGER")
    if conn.exec_driver_sql("SELECT 1 FROM sqlite_master WHERE type='table' AND name='shopping_items'").first():
        add_column(conn, "shopping_items", "job_id", "VARCHAR(36)")
    if conn.exec_driver_sql("SELECT 1 FROM sqlite_master WHERE type='table' AND name='user_settings'").first():
        add_column(conn, "user_settings", "shop_rate_cents", "INTEGER")


def _warranty(conn: Connection) -> None:
    """Issue #117: warranty coverages read from a booklet."""
    conn.exec_driver_sql(
        "CREATE TABLE IF NOT EXISTS warranty_items ("
        "id VARCHAR(36) NOT NULL PRIMARY KEY, owner_id VARCHAR(36) NOT NULL REFERENCES users(id) ON DELETE CASCADE, "
        "created_at DATETIME NOT NULL, updated_at DATETIME NOT NULL, deleted_at DATETIME, server_modified_at DATETIME NOT NULL, "
        "vehicle_id VARCHAR(36) NOT NULL REFERENCES vehicles(id) ON DELETE CASCADE, attachment_id VARCHAR(36), "
        "\"key\" VARCHAR(32) NOT NULL, name VARCHAR(128) NOT NULL, months INTEGER, distance INTEGER, unit VARCHAR(2) NOT NULL, "
        "start_date DATE, start_mileage INTEGER, page VARCHAR(32) NOT NULL, quote TEXT NOT NULL, sort INTEGER NOT NULL)")
    for column in ("owner_id", "server_modified_at", "vehicle_id"):
        conn.exec_driver_sql(f"CREATE INDEX IF NOT EXISTS ix_warranty_items_{column} ON warranty_items ({column})")


def _connected_devices(conn: Connection) -> None:
    """D171: Settings > Connected devices (name, make and model, system, app version, last address of each login)."""
    if not conn.exec_driver_sql("SELECT 1 FROM sqlite_master WHERE type='table' AND name='auth_tokens'").first():
        return   # a very old or partial database: the table is created whole, with these columns, at start-up
    for column, size in (("device_name", 64), ("device_model", 96), ("device_os", 48), ("app_version", 24), ("last_ip", 64)):
        add_column(conn, "auth_tokens", column, f"VARCHAR({size}) NOT NULL DEFAULT ''")


# (target version, description, function).  Append only; never edit a released step.
MIGRATIONS: list[tuple[int, str, Step]] = [
    (2, "itemized costs on entries (parts / labor / other)", _itemized_costs),
    (3, "parts installed in an entry (entry_parts)", _entry_parts),
    (4, "how a vehicle was acquired (price, date, mileage, type)", _purchase_info),
    (5, "owner kept a record's category (entries.kind_confirmed)", _kind_confirmed),
    (6, "Quick Log services shared between devices (user_settings.quick_services)", _quick_services),
    (7, "Prepared-by name on the report cover (user_settings.report_name)", _report_name),
    (8, "Service Board jobs, job minutes, basket item job, shop labor rate", _service_board),
    (9, "warranty coverages (warranty_items)", _warranty),
    (10, "connected devices: name, make and model, system, app version, last address (auth_tokens)", _connected_devices),
]


def latest_version(migrations: list[tuple[int, str, Step]] | None = None) -> int:
    steps = MIGRATIONS if migrations is None else migrations
    return max([BASELINE] + [v for v, _, _ in steps])


def add_column(conn: Connection, table: str, column: str, ddl: str) -> None:
    """ALTER TABLE ... ADD COLUMN, but only if the column isn't there yet.  `ddl` is e.g. "TEXT NOT NULL DEFAULT ''".

    Table and column names come from the code of a migration step (never from a user), but are still checked.
    """
    for name in (table, column):
        if not name.replace("_", "").isalnum():
            raise ValueError(f"unsafe SQL name: {name!r}")
    # DDL can't take bound parameters; the names are validated above and `ddl` is written in the migration step's own code.
    have = {row[1] for row in conn.exec_driver_sql(f"PRAGMA table_info({table})")}  # nosemgrep
    if column not in have:
        conn.exec_driver_sql(f"ALTER TABLE {table} ADD COLUMN {column} {ddl}")  # nosemgrep


def get_version(conn: Connection) -> int:
    return int(conn.exec_driver_sql("PRAGMA user_version").scalar() or 0)


def _set_version(conn: Connection, version: int) -> None:
    conn.exec_driver_sql(f"PRAGMA user_version = {int(version)}")  # PRAGMA can't take bound parameters; int() makes it safe  # nosemgrep


class MigrationError(RuntimeError):
    pass


def backup_before(db_path: Path, version: int) -> Path | None:
    """Copy the database file (and its WAL) before the first upgrade step.  Returns the copy, or None for in-memory/missing files."""
    if not db_path.exists():
        return None
    target = db_path.with_name(f"{db_path.name}.bak-before-v{version}")
    if not target.exists():  # keep the oldest copy if a start is retried
        shutil.copy2(db_path, target)
    return target


def upgrade(engine: Engine, *, existing: bool, db_path: Path | None = None,
            migrations: list[tuple[int, str, Step]] | None = None) -> int:
    """Bring the database to the newest version.  `existing` says the tables were already there before create_all ran.

    Returns the version the database is at afterwards.
    """
    steps = sorted(MIGRATIONS if migrations is None else migrations, key=lambda s: s[0])
    newest = latest_version(steps)
    versions = [v for v, _, _ in steps]
    if len(set(versions)) != len(versions) or any(v <= BASELINE for v in versions):
        raise MigrationError("migration list is invalid (duplicate or <= baseline version numbers)")

    with engine.begin() as conn:
        current = get_version(conn)
        if current == 0:
            current = BASELINE if existing else newest   # old unversioned file = baseline; fresh file is already complete
            _set_version(conn, current)
    if current > newest:
        raise MigrationError(
            f"This database is from a newer Ratchet Wrench (layout {current}; this version understands up to {newest}). "
            "Update the app instead of opening it with an older one.")

    pending = [s for s in steps if s[0] > current]
    if pending and db_path is not None:
        saved = backup_before(db_path, current)
        if saved:
            log.warning("Database backed up to %s before upgrading", saved)
    for version, description, fn in pending:
        try:
            # One explicit transaction per step: all or nothing.  (SQLite's DDL is transactional, but Python's sqlite3
            # driver doesn't open a transaction for it on its own — so AUTOCOMMIT + BEGIN/COMMIT by hand.)
            with engine.connect().execution_options(isolation_level="AUTOCOMMIT") as conn:
                conn.exec_driver_sql("BEGIN")
                try:
                    fn(conn)
                    _set_version(conn, version)
                    conn.exec_driver_sql("COMMIT")
                except BaseException:
                    conn.exec_driver_sql("ROLLBACK")
                    raise
        except Exception as exc:  # noqa: BLE001
            raise MigrationError(f"Upgrading your data to layout {version} ({description}) failed: {exc}. "
                                 "Nothing was changed; your data is untouched.") from exc
        log.info("Database upgraded to layout %s: %s", version, description)
        current = version
    return current
