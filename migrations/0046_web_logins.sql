-- Q-95: "een webpagina in de app". De native Android-app toont weinig gebruikte schermen (account, importeren,
-- reservekopie, …) als pagina van de PWA in een eigen venster, al ingelogd. Daarvoor wisselt de app zijn sleutel in
-- voor een eenmalige link (POST /api/app/weblogin, src/weblogin.ts), en de link voor een gewone sessiecookie.
--
-- api_keys.app: 1 = de sleutel van de native app zelf ("soort app"). Alleen zo'n sleutel mag een weblink vragen.
--   De kolom `kind` blijft 'full': zo blijft alles wat op 'full' let (Apparaten, agenda's van de telefoon, opnieuw
--   koppelen, de sleutellijst in oudere versies van de PWA) werken zoals het was. Bestaande sleutels krijgen 0.
--   Een sleutel wordt alleen `app` bij het inwisselen van een koppelcode die daarvoor gemaakt is; er is geen route
--   die deze kolom later wijzigt.
-- pair_codes.app: 1 = deze koppelcode mag een app-sleutel opleveren. Dat zet alleen de sessie die de code maakt
--   (POST /api/pair {app: true}); een code die de PWA aan de oude app doorgeeft, heeft 0 en geeft dus altijd een
--   gewone sleutel, wat de inwisselaar ook vraagt.
ALTER TABLE api_keys ADD COLUMN app INTEGER NOT NULL DEFAULT 0;
ALTER TABLE pair_codes ADD COLUMN app INTEGER NOT NULL DEFAULT 0;

-- Eenmalige weblinks. Alleen de SHA-256 van het token staat hier; inwisselen wist de rij (één keer bruikbaar).
--
-- hash: SHA-256 (hex) van het token (32 willekeurige bytes).
-- user_id, key_id: voor wie de link is en met welke sleutel hij gevraagd is; de sessie die eruit komt hangt aan die
--   sleutel (ze vervalt als de sleutel weg is). Geen verwijzing naar api_keys: de rij leeft hooguit een minuut en
--   wordt bij het inwisselen tegen de sleutel gecontroleerd.
-- path: waar de link heen gaat, een pad op deze Tick zelf (bij aanmaken én bij inwisselen gecontroleerd).
-- expires_at: een minuut na aanmaken. Verlopen rijen ruimt de volgende aanvraag op, in dezelfde batch als haar
--   eigen rij (zoals pair_codes): geen extra schrijfactie op een ander pad en geen cron.
--
-- Wordt een account verwijderd, dan gaan zijn rijen mee (deleteUserStmts in src/users.ts).
CREATE TABLE web_logins (
  hash       TEXT PRIMARY KEY,
  user_id    TEXT NOT NULL,
  key_id     TEXT NOT NULL,
  path       TEXT NOT NULL,
  expires_at TEXT NOT NULL
);
CREATE INDEX idx_web_logins_expires ON web_logins (expires_at);
