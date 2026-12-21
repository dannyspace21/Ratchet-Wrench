"""
reset_password.py — set a new password for an account from the server itself (D181).

For the person who runs the server and forgot their own password (no one else can reset it for them):

    sudo docker exec -it ratchet-wrench python -m app.reset_password            (lists the accounts)
    sudo docker exec -it ratchet-wrench python -m app.reset_password <username>

It prints a new random password, unlocks the account and signs it out everywhere.  Sign in with the new
password, then change it in Settings > Account.  Only someone who can run commands on the server can do this.
"""

from __future__ import annotations

import secrets
import sys

from sqlalchemy import func, select

from .database import init_db, session_scope
from .models import User
from .routers.auth import reset_user_password

# Easy to read and type: no 0/O, 1/l/I.
_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"


def new_password() -> str:
    """Three groups of four, e.g. 'kq7m-4tzr-p9wd' (about 71 bits)."""
    return "-".join("".join(secrets.choice(_ALPHABET) for _ in range(4)) for _ in range(3))


def main(argv: list[str]) -> int:
    init_db()
    db = session_scope()
    try:
        users = db.scalars(select(User).order_by(User.username)).all()
        if len(argv) != 1:
            print("Which account? Run again with its username:")
            for u in users:
                print(f"  {u.username}{'  (administrator)' if u.is_admin else ''}")
            print("\n  python -m app.reset_password <username>")
            return 2
        user = db.scalar(select(User).where(func.lower(User.username) == argv[0].strip().lower()))
        if user is None:
            print(f"There's no account named {argv[0]!r}. Accounts: {', '.join(u.username for u in users) or 'none'}")
            return 1
        password = new_password()
        reset_user_password(db, user, password)
        print(f"New password for {user.username}:  {password}")
        print("The account is unlocked and signed out everywhere. Sign in with this password, then change it in")
        print("Settings > Account. Phones connected to this account need to connect again (scan the QR code).")
        return 0
    finally:
        db.close()


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
