# Runbook: key rotation

> **For**: the operator who deploys the system, with the PM's approval.
> **Source**: ADR-004 §2.3 (keys live only in the secret store) and the release audit (KM-1).
> **Rule**: never put a key in Git, a chat or a ticket. Each step below changes the Kubernetes Secret named in `secrets.existingSecret` (`school-sms-secrets`), then runs `helm upgrade` or `kubectl rollout restart` so the pods read it again.

| Key | How often | Secret keys |
|---|---|---|
| JWT signing key (ES256, P-256) | Every 90 days, and at once after a suspected leak | `APP_SECURITY_JWT_PRIVATE_KEY`, `APP_SECURITY_JWT_PUBLIC_KEY`, `APP_SECURITY_JWT_KEY_ID`, and during a rotation `APP_SECURITY_JWT_PREVIOUS_PUBLIC_KEY`, `APP_SECURITY_JWT_PREVIOUS_KEY_ID` |
| Column key (AES-256-GCM, class S fields) | Yearly | `APP_CRYPTO_KEYS`, `APP_CRYPTO_ACTIVE_KEY_ID` |
| File-signing key (download links) | Yearly | `APP_FILES_SIGNING_KEY` |
| Database passwords | Yearly, or when a person with access leaves | `DB_PASSWORD`, `DB_OWNER_PASSWORD` |
| Telegram bot token and webhook secret | When exposed | the Telegram keys of the deployment |

## 1. JWT signing key (two active keys)

Access tokens live 15 minutes. Refresh tokens are opaque and stored in the database, so they are not affected.

1. Make a new key pair on a trusted PC:
   `openssl ecparam -name prime256v1 -genkey -noout | openssl pkcs8 -topk8 -nocrypt -out new.key`, then
   `openssl ec -in new.key -pubout -out new.pub`.
2. In the Secret:
   - Copy the current `APP_SECURITY_JWT_PUBLIC_KEY` to `APP_SECURITY_JWT_PREVIOUS_PUBLIC_KEY`.
   - Copy the current key ID (`APP_SECURITY_JWT_KEY_ID`, default `sms-1`) to `APP_SECURITY_JWT_PREVIOUS_KEY_ID`.
   - Put the new pair in `APP_SECURITY_JWT_PRIVATE_KEY` / `APP_SECURITY_JWT_PUBLIC_KEY`.
   - Set a new key ID in `APP_SECURITY_JWT_KEY_ID`, for example `sms-2`. It must differ from the previous one, or the app refuses to start.
3. Restart the api pods. New tokens use the new key. Tokens signed with the old key are still accepted.
4. After at least 15 minutes (one access-token lifetime), remove both `PREVIOUS` keys from the Secret and restart again.
5. Delete `new.key` and `new.pub` from the PC securely.

**After a leak:** skip the overlap. Put in the new pair without `PREVIOUS` keys. Everyone has to sign in again; their refresh tokens still work.

## 2. Column key (class S fields)

1. Make a key: `openssl rand -base64 32`.
2. Add it to `APP_CRYPTO_KEYS` under a new ID, keeping the old ones, for example `1:<old>,2:<new>`. Set `APP_CRYPTO_ACTIVE_KEY_ID=2`.
3. Restart. New and changed values use key 2. Existing values still decrypt with key 1, because each value stores its key ID.
4. **Gap:** no re-encryption job exists yet, so key 1 must stay until one is built. Never remove a key ID while values still use it: run `select sensitive_key_id, count(*) from students group by 1` first. A report refresh that cannot decrypt values now FAILs (MN-08), so a wrong key shows up the next night.

## 3. File-signing key

1. Make one: `openssl rand -base64 32`, and replace `APP_FILES_SIGNING_KEY`.
2. Restart. Download links signed with the old key stop working; users just open the file again.

## 4. Database passwords

1. `alter role sms_app password '<new>'` (and `sms_owner`) as an administrator.
2. Update `DB_PASSWORD` / `DB_OWNER_PASSWORD` and restart. PgBouncer's user list must be updated at the same time.

## 5. Telegram

1. Ask @BotFather for a new token (`/revoke`), and make a new webhook secret of at least 32 characters.
2. Update the Secret and restart.
3. Register the webhook again with the new token and secret: call Telegram's `setWebhook` with the bot's webhook URL and `secret_token` set to the new secret. The app does not do this by itself. Until then, Telegram's calls are refused (401).

## Record

| Date | Key | By | Approved (PM) |
|---|---|---|---|
| | | | |
