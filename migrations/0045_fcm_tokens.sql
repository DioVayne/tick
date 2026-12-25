-- Q-95: push naar de native Android-app via Firebase Cloud Messaging (src/fcm.ts).
--
-- Een browser heeft een rij in push_subscriptions (web push); de native app heeft geen browser en meldt hier zijn
-- FCM-token (POST /api/push/fcm). Bij elke melding die als web push uitgaat, krijgt elk token van die persoon dezelfde
-- inhoud als data-bericht. Zonder FCM-instellingen (FCM_* in wrangler.jsonc) blijft de tabel leeg en wordt hij niet
-- gelezen.
--
-- token: het registratietoken van Firebase voor één installatie van de app; van één persoon tegelijk.
-- key_id: de sleutel (api_keys.id, of 'env-api') waarmee de app het token meldde; NULL bij een sessie. Wordt die
--   sleutel ingetrokken (Instellingen, opnieuw koppelen), dan gaat het token mee: een ingetrokken telefoon krijgt
--   geen meldingen meer. Geen verwijzing naar api_keys, want 'env-api' is daar geen rij.
-- kind: 'fid' (installatie-ID van Firebase; dat meldt de native app, en de server stuurt dan met het veld `fid`) of
--   'token' (registratietoken, de oudere soort; een adres zonder soort is dat).
-- app: het Android-package dat het token meldde (een sleutel uit FCM_APPS).
-- locale: taal van de app ('en' of 'nl'), zoals bij push_subscriptions; NULL = de standaardtaal.
-- created_at: wanneer dit token (voor deze persoon en sleutel) gemeld is; de oudste vervallen boven de grens per persoon.
--
-- Wordt een account verwijderd, dan gaan zijn tokens mee (deleteUserStmts in src/users.ts).
CREATE TABLE fcm_tokens (
  token TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  key_id TEXT,
  app TEXT NOT NULL,
  locale TEXT,
  created_at TEXT NOT NULL,
  kind TEXT NOT NULL DEFAULT 'token'
);
CREATE INDEX fcm_tokens_user ON fcm_tokens (user_id, created_at);
CREATE INDEX fcm_tokens_key ON fcm_tokens (key_id);
