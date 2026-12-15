-- Q-61: per gekoppelde agenda "informatief" (1) of "blokkerend" (0, standaard = het oude gedrag). De afspraken van een
-- informatieve agenda (bijv. die van je partner) worden getoond, maar tellen nergens als bezet. Hoort bij de agenda
-- zelf: ontkoppelen ruimt hem vanzelf op.
ALTER TABLE calendar_feeds ADD COLUMN info INTEGER NOT NULL DEFAULT 0;
