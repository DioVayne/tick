-- Een bevestigings- of herstellink uit een mail hoort bij het adres waar hij heen ging (src/links.ts): hij werkt alleen
-- zolang dat nog het adres van het account is. Links van de beheerder (niet gemaild) houden NULL.
ALTER TABLE account_links ADD COLUMN email TEXT COLLATE NOCASE;

-- Links die nu openstaan, gingen naar het huidige adres: dat adres erbij, zodat ze blijven werken.
UPDATE account_links SET email = (SELECT u.email FROM users u WHERE u.id = account_links.user_id)
  WHERE used_at IS NULL AND user_id IS NOT NULL AND created_by = user_id AND kind IN ('verify', 'reset');

-- Uitgelogde sessies (src/auth.ts): een sessiecookie draagt een sessie-id dat bij verlengen gelijk blijft. Na "Uitloggen"
-- staat dat id hier tot de langst mogelijke looptijd voorbij is, zodat de cookie (en een verlenging ervan) niets meer kan,
-- zonder je andere apparaten uit te loggen.
CREATE TABLE ended_sessions (
  sid        TEXT PRIMARY KEY,
  user_id    TEXT NOT NULL,
  expires_at TEXT NOT NULL
);
CREATE INDEX idx_ended_sessions_expires ON ended_sessions (expires_at);
