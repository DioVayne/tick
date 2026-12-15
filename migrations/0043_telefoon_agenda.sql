-- Q-64: agenda's van de telefoon. De Android-app leest de agenda's op het toestel (alleen lezen) en stuurt de afspraken
-- zelf naar Tick; er is geen adres om op te halen. Zo'n agenda heeft key_id = de volledige sleutel van die app (wordt
-- de sleutel ingetrokken, dan gaat de agenda mee), device = de naam van het toestel en phone_cal = het nummer van de
-- agenda op het toestel. url_enc is dan leeg en url_hash 'phone:<id>'. key_id IS NULL = een gewone iCal-agenda.
ALTER TABLE calendar_feeds ADD COLUMN key_id TEXT;
ALTER TABLE calendar_feeds ADD COLUMN device TEXT;
ALTER TABLE calendar_feeds ADD COLUMN phone_cal TEXT;
CREATE INDEX calendar_feeds_key ON calendar_feeds (key_id);
