# Internal penetration test scripts

White-box attack probes used for the internal pen test of 10 December 2026
(report: `docs/PENTEST-INTERNAL-2026-12-10.md`). They are a regression check for
the build team. They do not replace the independent pen test.

**Run them only against a local or staging API that you own.** They create
tenants, lock a demo user, change a password and flood rate limits.

## Prerequisites

- API running in the `dev` profile on `localhost:8417` with the demo seed
  (`start_payops360.bat`), Python 3.10+, and `psql` at
  `C:\Program Files\PostgreSQL\18\bin\psql.exe` (used to read one-time codes
  from `email_outbox` and object IDs from the database).
- Round 3 locks `owner.b@example.test` for 15 minutes (MFA brute-force check).
- A second tenant: sign up `owner.b@example.test` with password
  `Gx7#kLq2!vRm9pZt` and verify the e-mail (the link is in the dev mailbox).
  The first run enrols MFA and stores the TOTP seed in `tenantB.secret`.

## Run

```bash
mkdir -p pentest-run && cd pentest-run
curl -s http://localhost:8417/api-docs -o openapi.json
export PAYOPS_ADMIN_PASSWORD='<the dev admin password>'
python ../scripts/security/pentest_round1.py openapi.json   # broad sweep
python ../scripts/security/pentest_round2.py                # IDOR replay, input limits, XFF spoof
python ../scripts/security/pentest_round3.py                # sessions, MFA brute force, one-time tokens
```

Each script prints `PASS`/`FAIL` per check and a summary; every check must pass.
Round 1 is the broad sweep. Round 2 repeats the input-limit checks after a pause
(round 1's injection sweep uses up the per-user rate limit) and tests
X-Forwarded-For spoofing from the machine's LAN address (loopback is a trusted
proxy). Round 3 covers sessions, MFA brute force and one-time tokens. In the
`dev` profile `/actuator/health` shows details; production does not.
