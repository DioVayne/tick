-- Q-125: een eigen sleutel per gekozen bestand, zodat een upload die de app opnieuw stuurt niet dubbel komt.
--
-- upload_key: de UUID uit `?key=` (kleine letters), per uploader en taak uniek. Leeg bij uploads zonder sleutel (de PWA,
-- oude apps), bij een kopie van een taak en bij een verhuizing. `replaced:<id>`: een afgebroken upload waarvan een
-- nieuwe poging de sleutel overnam; de rij blijft tot de cron hem met zijn object opruimt.
ALTER TABLE attachments ADD COLUMN upload_key TEXT;
CREATE UNIQUE INDEX idx_attachments_upload ON attachments (user_id, task_id, upload_key) WHERE upload_key IS NOT NULL;
