-- Q-56: zelf gekozen kleur per gekoppelde agenda (0..7, de kleuren src-0 … src-7 in de app). NULL = automatisch, op
-- volgorde van koppelen. Hoort bij de agenda zelf: ontkoppelen ruimt hem vanzelf op.
ALTER TABLE calendar_feeds ADD COLUMN color INTEGER;
