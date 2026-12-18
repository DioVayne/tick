-- Q-79: hoe lang een taak duurt, en wat de AI-functies verbruiken.
--
-- duration_min: duur in minuten; NULL = de standaard (30 minuten, EVENT_MS in public/ics.js).
-- duration_source: 'ai' (geschat door testfeature aiduration, src/aiduration.ts) of 'user' (met de hand; wint altijd
-- en wordt nooit overschreven); NULL bij NULL. De kolommen zijn algemeen en onschuldig: zonder de testfeature blijven
-- ze leeg (zie de rij aiduration in "Test features" in ARCHITECTURE.md).
ALTER TABLE tasks ADD COLUMN duration_min INTEGER;
ALTER TABLE tasks ADD COLUMN duration_source TEXT;

-- Eén regel per geslaagde AI-aanroep (src/ai.ts, chargeAi), om later de kosten uit te rekenen. Klein gehouden en
-- opgeruimd: de cron wist regels ouder dan 60 dagen (pruneAiUsage). Het totaal van vandaag staat in user_settings
-- (`ai:tokens`), niet hier. Wordt een account verwijderd, dan gaan zijn regels mee (deleteUserStmts in src/users.ts).
CREATE TABLE ai_usage (
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  at TEXT NOT NULL,
  feature TEXT NOT NULL,
  model TEXT NOT NULL,
  input_tokens INTEGER NOT NULL,
  output_tokens INTEGER NOT NULL
);
CREATE INDEX ai_usage_at ON ai_usage (at);
CREATE INDEX ai_usage_user ON ai_usage (user_id, at);

-- De oude teller (30 AI-acties per dag) is vervangen door het dagbudget in tokens.
DELETE FROM user_settings WHERE key = 'ai:day';
