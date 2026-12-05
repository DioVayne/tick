-- Q-40: afspraken die niet als bezet tellen. `free` = de agenda zelf zegt "vrij" (TRANSP:TRANSPARENT of Outlooks
-- X-MICROSOFT-CDO-BUSYSTATUS:FREE); die werden eerst weggegooid en staan nu als strookje in de kalender.
ALTER TABLE calendar_events ADD COLUMN free INTEGER NOT NULL DEFAULT 0;

-- In Tick zelf gekozen: afspraken met deze titel tellen voor deze persoon niet als bezet (ook alle herhalingen).
CREATE TABLE calendar_free_titles (
  user_id TEXT NOT NULL,
  title TEXT NOT NULL,
  created_at TEXT NOT NULL,
  PRIMARY KEY (user_id, title)
);
