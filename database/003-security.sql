-- Additive migration. Never resets cards or existing user data.
CREATE TABLE IF NOT EXISTS biometric_keys(user_id BIGINT PRIMARY KEY REFERENCES app_users,public_key TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS security_challenges(id TEXT PRIMARY KEY,user_id BIGINT NOT NULL REFERENCES app_users,payload TEXT NOT NULL,intent_hash TEXT NOT NULL,session_hash TEXT NOT NULL,expires_at TIMESTAMPTZ NOT NULL);
CREATE TABLE IF NOT EXISTS command_nonces(id TEXT PRIMARY KEY,created_at TIMESTAMPTZ NOT NULL DEFAULT now());
ALTER TABLE cards ADD COLUMN IF NOT EXISTS auth_key_cipher TEXT;

CREATE TABLE IF NOT EXISTS mqtt_sequences(device_id BIGINT PRIMARY KEY REFERENCES devices,seq BIGINT NOT NULL);
CREATE TABLE IF NOT EXISTS device_heartbeats(device_id BIGINT PRIMARY KEY REFERENCES devices,last_seen TIMESTAMPTZ NOT NULL);
