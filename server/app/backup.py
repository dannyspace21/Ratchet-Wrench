"""
backup.py — Settings → Your data on the computer / Docker app: Back up and Restore (D174).

A backup is one zip file (".rwbackup", the phone's name for it, D158) holding EVERYTHING this server keeps, copied as it is
rather than re-written record by record, so nothing can be left out by accident:

  manifest.json            format, "source": "server", app version, database layout, when it was made, counts for the screen
  db/ratchet-wrench.db     the whole database: every account and its settings, vehicles, history, parts, specs, reminders,
                           schedule, warranty, recalls, Basket, Service Board, Pulse, connected phones ...  It is a
                           consistent copy taken with SQLite's own backup call, so the app keeps running while it is made.
  files/...                every file saved in the uploads folder: photos, receipts, manuals, Carfax reports, stickers

Restore works in two steps, like the phone: check() unpacks the file into a staging folder and checks it (a real
Ratchet Wrench server backup, a sound database, a layout this version can open) and returns what is in it; nothing has
changed yet.  apply() then swaps the server's data for the staged data.  The data from before the restore is moved
aside into "before-restore" (one copy, replaced by the next restore), and if anything fails the swap is undone.

A phone backup holds the phone's own database, which is laid out differently; it is refused with a message that says
where to restore it.
"""

from __future__ import annotations

import json
import os
import shutil
import sqlite3
import zipfile
from collections.abc import Callable
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path, PurePosixPath

from ._version import VERSION
from .config import get_settings

FORMAT = 1
EXTENSION = "rwbackup"
SOURCE = "server"
DB_ENTRY = "db/ratchet-wrench.db"
FILES = "files/"

Progress = Callable[[str, float], None]
Cancelled = Callable[[], bool]


class BackupError(Exception):
    """A message for the screen: the backup couldn't be made or read.  Nothing was changed."""


class BackupCancelled(Exception):
    pass


def file_name(today: datetime | None = None) -> str:
    return f"ratchet-wrench-backup-{(today or datetime.now()).date().isoformat()}.{EXTENSION}"


def work_dir() -> Path:
    """Where backups being made and restores being checked are kept.  Outside the uploads folder, so never backed up."""
    d = get_settings().data_dir / "backup-work"
    d.mkdir(parents=True, exist_ok=True, mode=0o700)
    return d


def previous_dir() -> Path:
    return get_settings().data_dir / "before-restore"


# ---------------------------------------------------------------------------------------------------------- counts

_COUNTS = {
    "users": "SELECT COUNT(*) FROM users",
    "vehicles": "SELECT COUNT(*) FROM vehicles WHERE deleted_at IS NULL",
    "records": "SELECT COUNT(*) FROM entries WHERE deleted_at IS NULL",
    "photos": "SELECT COUNT(*) FROM attachments WHERE deleted_at IS NULL AND category IN ('photo','receipt','vehicle_photo')",
    "documents": "SELECT COUNT(*) FROM attachments WHERE deleted_at IS NULL AND category NOT IN ('photo','receipt','vehicle_photo')",
    "reminders": "SELECT (SELECT COUNT(*) FROM reminders WHERE deleted_at IS NULL) + (SELECT COUNT(*) FROM schedule_items WHERE deleted_at IS NULL)",
}


def _db_counts(db_path: Path) -> dict[str, int]:
    out = {k: 0 for k in _COUNTS}
    if not db_path.exists():
        return out
    con = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    try:
        for key, sql in _COUNTS.items():
            try:
                out[key] = int(con.execute(sql).fetchone()[0] or 0)
            except sqlite3.Error:
                pass
    finally:
        con.close()
    return out


def _files(root: Path) -> list[Path]:
    if not root.exists():
        return []
    return sorted(p for p in root.rglob("*") if p.is_file() and not p.is_symlink())


def summary() -> dict:
    """What is on this server now, for Settings → Your data."""
    s = get_settings()
    files = _files(s.upload_dir)
    return {**_db_counts(s.db_path), "files": len(files), "bytes": sum(p.stat().st_size for p in files)}


# ---------------------------------------------------------------------------------------------------------- back up

def _db_version(con: sqlite3.Connection) -> int:
    return int(con.execute("PRAGMA user_version").fetchone()[0] or 0)


def build(target: Path, progress: Progress = lambda *_: None, cancelled: Cancelled = lambda: False) -> dict:
    """Write the whole backup to `target`.  Returns the manifest.  Raises BackupCancelled (and removes the part-made
    file) when `cancelled()` turns true."""
    s = get_settings()
    snap = target.with_suffix(".db-snapshot")
    try:
        progress("Copying the database…", 0.0)
        src = sqlite3.connect(str(s.db_path))
        dst = sqlite3.connect(str(snap))
        try:
            src.backup(dst)   # a consistent copy, WAL included, while the app keeps running
            version = _db_version(dst)
        finally:
            dst.close()
            src.close()
        files = _files(s.upload_dir)
        total = sum(p.stat().st_size for p in files) or 1
        manifest = {
            "format": FORMAT, "app": "Ratchet Wrench", "source": SOURCE, "app_version": VERSION, "db_version": version,
            "created": datetime.now(timezone.utc).isoformat(timespec="seconds"),
            **_db_counts(snap), "files": len(files), "bytes": sum(p.stat().st_size for p in files),
        }
        done = 0
        with zipfile.ZipFile(target, "w", allowZip64=True) as z:
            z.writestr("manifest.json", json.dumps(manifest, indent=2), compress_type=zipfile.ZIP_DEFLATED)
            z.write(snap, DB_ENTRY, compress_type=zipfile.ZIP_DEFLATED)
            for i, p in enumerate(files, 1):
                if cancelled():
                    raise BackupCancelled()
                progress(f"Saving file {i} of {len(files)}…", done / total)
                rel = p.relative_to(s.upload_dir).as_posix()
                # photos and PDFs are already packed; storing them as they are is much faster and hardly bigger
                z.write(p, FILES + rel, compress_type=zipfile.ZIP_STORED)
                done += p.stat().st_size
        if cancelled():
            raise BackupCancelled()
        progress("Done", 1.0)
        return manifest
    except BaseException:
        target.unlink(missing_ok=True)
        raise
    finally:
        snap.unlink(missing_ok=True)


# ---------------------------------------------------------------------------------------------------------- restore

@dataclass
class Checked:
    staging: Path
    manifest: dict


def _safe_name(name: str) -> str | None:
    """The path inside the zip, or None if it tries to climb out (../, absolute paths, drive letters)."""
    p = PurePosixPath(name.replace("\\", "/"))
    if p.is_absolute() or any(part in ("..", "") for part in p.parts) or ":" in name:
        return None
    return p.as_posix()


def check(src: Path, staging: Path, cancelled: Cancelled = lambda: False) -> Checked:
    """Unpack the backup at `src` into `staging` and make sure it can be restored.  Nothing on the server changes."""
    from .migrations import latest_version

    if staging.exists():
        shutil.rmtree(staging)
    staging.mkdir(parents=True, mode=0o700)
    try:
        try:
            z = zipfile.ZipFile(src)
        except (zipfile.BadZipFile, OSError):
            raise BackupError("This isn't a Ratchet Wrench backup file (.rwbackup).") from None
        with z:
            try:
                manifest = json.loads(z.read("manifest.json"))
            except (KeyError, ValueError):
                raise BackupError("This isn't a Ratchet Wrench backup file (.rwbackup).") from None
            if not isinstance(manifest, dict) or manifest.get("app") != "Ratchet Wrench":
                raise BackupError("This isn't a Ratchet Wrench backup file (.rwbackup).")
            if manifest.get("source") != SOURCE:
                raise BackupError("This backup was made on the phone. Restore it in the phone app: Settings > Your data > "
                                  "Restore. To bring a phone's data here, connect the phone in Settings > Connect a phone.")
            if int(manifest.get("format") or 0) > FORMAT:
                raise BackupError("This backup was made by a newer version of Ratchet Wrench. Update this server first.")
            names = z.namelist()
            if DB_ENTRY not in names:
                raise BackupError("This backup has no database in it, so it can't be restored.")
            for info in z.infolist():
                if cancelled():
                    raise BackupCancelled()
                if info.is_dir() or info.filename == "manifest.json":
                    continue
                name = _safe_name(info.filename)
                if name is None or not (name == DB_ENTRY or name.startswith(FILES)):
                    raise BackupError("This backup file is damaged or has been changed, so it can't be restored.")
                out = staging / name
                out.parent.mkdir(parents=True, exist_ok=True)
                try:
                    with z.open(info) as r, open(out, "wb") as w:
                        shutil.copyfileobj(r, w, 1024 * 1024)
                except (zipfile.BadZipFile, OSError, EOFError) as exc:
                    raise BackupError(f"This backup file is damaged ({exc}), so it can't be restored.") from None

        db = staging / DB_ENTRY
        try:
            con = sqlite3.connect(str(db))
            try:
                ok = con.execute("PRAGMA integrity_check").fetchone()[0]
                tables = {r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='table'")}
                version = _db_version(con)
            finally:
                con.close()
        except sqlite3.Error:
            raise BackupError("The database in this backup is damaged, so it can't be restored.") from None
        if ok != "ok" or not {"users", "vehicles", "entries", "attachments"} <= tables:
            raise BackupError("The database in this backup is damaged, so it can't be restored.")
        if version > latest_version():
            raise BackupError("This backup was made by a newer version of Ratchet Wrench. Update this server first.")
        counts = _db_counts(db)
        if counts["users"] == 0:
            raise BackupError("This backup has no accounts in it, so no one could sign in after restoring it.")
        manifest.update(counts)
        return Checked(staging, manifest)
    except BaseException:
        shutil.rmtree(staging, ignore_errors=True)
        raise


def _move(src: Path, dst: Path) -> None:
    if src.exists():
        dst.parent.mkdir(parents=True, exist_ok=True)
        os.replace(src, dst)


def apply(c: Checked) -> None:
    """Swap the server's data for the checked backup.  The old data goes to before-restore/; any failure puts it back."""
    from .database import init_db, reset_engine

    s = get_settings()
    prev = previous_dir()
    if prev.exists():
        shutil.rmtree(prev)
    prev.mkdir(parents=True, mode=0o700)
    db_files = [s.db_path, s.db_path.with_name(s.db_path.name + "-wal"), s.db_path.with_name(s.db_path.name + "-shm")]
    reset_engine()   # close the open database before its file is moved
    moved: list[tuple[Path, Path]] = []
    try:
        for p in [*db_files, s.upload_dir]:
            if p.exists():
                _move(p, prev / p.name)
                moved.append((p, prev / p.name))
        _move(c.staging / DB_ENTRY, s.db_path)
        staged_files = c.staging / FILES.rstrip("/")
        if staged_files.exists():
            _move(staged_files, s.upload_dir)
        s.upload_dir.mkdir(parents=True, exist_ok=True, mode=0o700)
        init_db()   # opens it and brings an older backup up to this version's layout
    except BaseException:
        reset_engine()
        for p in [*db_files, s.upload_dir]:
            if p.is_dir():
                shutil.rmtree(p, ignore_errors=True)
            else:
                p.unlink(missing_ok=True)
        for original, aside in moved:
            _move(aside, original)
        s.upload_dir.mkdir(parents=True, exist_ok=True, mode=0o700)
        init_db()
        raise
    finally:
        shutil.rmtree(c.staging, ignore_errors=True)
