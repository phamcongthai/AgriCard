# Run from any directory. The disposable PostgreSQL container has no network or demo volume.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$schema = Join-Path $root 'database/001-schema.sql'
$reset = Join-Path $root 'scripts/sql/reset-legacy-cards.sql'
$postgres = @(
    'initdb -D /tmp/test-db -A trust --no-locale -E UTF8 > /dev/null'
    "pg_ctl -D /tmp/test-db -o '-k /tmp' -l /tmp/postgres.log -w start > /dev/null"
    'exec psql -X -q -h /tmp -U postgres -d postgres -v ON_ERROR_STOP=1 -f -'
) -join ' && '

@'
\i /schema.sql
INSERT INTO app_users (id, username, password_hash, full_name, role)
VALUES (1, 'retry', 'fixture', 'Retry', 'NV'), (2, 'legacy', 'fixture', 'Legacy', 'NV');
INSERT INTO card_requests (id, user_id, full_name, dob, cccd, photo, pin_cipher)
VALUES (10, 1, 'Retry', '2000-01-01', '000000000001', 'photo', 'cipher'),
       (20, 2, 'Legacy', '2000-01-01', '000000000002', 'photo', 'cipher');

-- A legacy-only card serves as a control for the default reset.
INSERT INTO cards (id, user_id, request_id, serial, aid, status, profile_ascii, photo, pin_cipher)
VALUES (3, 2, 20, 'legacy', 'aid3', 'ACTIVE', 'profile', 'photo', 'cipher');
UPDATE card_requests SET status='ISSUED' WHERE id=20;

-- The first attempt fails before the backend can register the v2 key.
UPDATE card_requests SET status='PROVISIONING' WHERE id=10;
INSERT INTO cards (id, user_id, request_id, serial, aid, status, profile_ascii, photo, pin_cipher)
VALUES (1, 1, 10, 'first', 'aid1', 'PROVISIONING', 'profile', 'photo', 'cipher');
UPDATE cards SET status='FAILED' WHERE id=1;
UPDATE card_requests SET status='FAILED' WHERE id=10;

-- The backend retries the same request with a new card ID and completes issuance.
UPDATE card_requests SET status='PROVISIONING' WHERE id=10;
INSERT INTO cards (id, user_id, request_id, serial, aid, status, profile_ascii, photo, pin_cipher)
VALUES (2, 1, 10, 'retry', 'aid2', 'PROVISIONING', 'profile', 'photo', 'cipher');
UPDATE cards SET status='ACTIVE', crypto_version=2, rsa_public_key='fixture-key' WHERE id=2;
UPDATE card_requests SET status='ISSUED' WHERE id=10;

\set all_cards false
\i /reset.sql
DO $$
BEGIN
    IF (SELECT status FROM cards WHERE id=2 AND request_id=10 AND crypto_version=2
        AND rsa_public_key='fixture-key') IS DISTINCT FROM 'ACTIVE' THEN
        RAISE EXCEPTION 'Expected the successfully reissued v2 card to remain ACTIVE';
    END IF;
    IF (SELECT status FROM card_requests WHERE id=10) IS DISTINCT FROM 'ISSUED' THEN
        RAISE EXCEPTION 'Expected the request shared by both attempts to remain ISSUED';
    END IF;
    IF EXISTS (SELECT 1 FROM cards WHERE id IN (1,3))
       OR (SELECT status FROM card_requests WHERE id=20) IS DISTINCT FROM 'REVOKED' THEN
        RAISE EXCEPTION 'Expected legacy rows removed and the legacy-only request revoked';
    END IF;
END $$;
\echo PASS legacy reset: v2 ACTIVE, shared request ISSUED, legacy-only request REVOKED

\set all_cards true
\i /reset.sql
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM cards)
       OR (SELECT status FROM card_requests WHERE id=10) IS DISTINCT FROM 'REVOKED' THEN
        RAISE EXCEPTION 'Expected full reset to remove the v2 card and revoke its request';
    END IF;
END $$;
\echo PASS full reset: v2 removed and shared request REVOKED
'@ | docker run --rm -i --network none --user postgres --entrypoint sh `
    --mount "type=bind,source=$schema,target=/schema.sql,readonly" `
    --mount "type=bind,source=$reset,target=/reset.sql,readonly" `
    postgres:17-alpine -ec $postgres
if ($LASTEXITCODE -ne 0) { throw 'Legacy card reset regression failed.' }
