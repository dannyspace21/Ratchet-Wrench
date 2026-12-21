"""D181: a forgotten password can be reset by an administrator, or from the server itself."""

from conftest import login_android, make_user

from app import reset_password as cli


def test_admin_resets_someone_elses_password(client):
    admin = login_android(client)
    other = make_user(client, admin, "sam")
    uid = next(u["id"] for u in client.get("/api/auth/users", headers=admin).json() if u["username"] == "sam")
    # Not an administrator: refused.
    assert client.post(f"/api/auth/users/{uid}/password", json={"password": "brand-new-pass-1"}, headers=other).status_code == 403
    # Too short: refused with the rule.
    r = client.post(f"/api/auth/users/{uid}/password", json={"password": "short"}, headers=admin)
    assert r.status_code == 400 and "at least" in r.json()["detail"]
    r = client.post(f"/api/auth/users/{uid}/password", json={"password": "brand-new-pass-1"}, headers=admin)
    assert r.status_code == 200, r.text
    assert client.get("/api/auth/me", headers=other).status_code == 401        # signed out everywhere
    assert client.post("/api/auth/login", json={"username": "sam", "password": "another-long-password"}).status_code == 401
    login_android(client, "sam", "brand-new-pass-1")
    assert client.get("/api/auth/me", headers=admin).status_code == 200        # the administrator stays signed in


def test_reset_from_the_server_prints_a_working_password(client, capsys):
    admin = login_android(client)
    for _ in range(12):   # lock the account with wrong passwords first
        client.post("/api/auth/login", json={"username": "admin", "password": "wrong-password-xx"})
    assert cli.main([]) == 2
    assert "admin" in capsys.readouterr().out
    assert cli.main(["nobody"]) == 1
    capsys.readouterr()
    assert cli.main(["ADMIN"]) == 0
    out = capsys.readouterr().out
    password = out.split("New password for admin:")[1].split()[0]
    assert len(password) == 14
    assert client.get("/api/auth/me", headers=admin).status_code == 401
    login_android(client, "admin", password)   # unlocked, and the new password works
