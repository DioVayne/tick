-- Nieuwste wijziging wint (src/fieldtime.ts): per taak wanneer elk veld het laatst veranderde, als JSON
-- (`{"title": "...Z", "remind": "...Z", "done": "...Z", ...}`). Een offline wijziging die pas later aankomt, slaat een
-- veld over dat op de server intussen nieuwer is. NULL (bestaande taken): nog niets bekend, dan gaat alles door.
ALTER TABLE tasks ADD COLUMN field_at TEXT;
