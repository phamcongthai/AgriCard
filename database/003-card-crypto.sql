-- Apply to an existing main database; never deletes employee/account/permission data.
ALTER TABLE cards ADD COLUMN IF NOT EXISTS crypto_version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE cards ADD COLUMN IF NOT EXISTS rsa_public_key TEXT;
