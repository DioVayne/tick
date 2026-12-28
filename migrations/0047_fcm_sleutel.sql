-- Q-123: meldingen via Firebase zijn versleuteld voor de telefoon zelf (src/fcmseal.ts, RFC 8291), zodat Google de
-- tekst niet kan lezen. De app maakt per login een sleutelpaar en meldt bij zijn adres het publieke deel:
--
-- p256dh: de publieke sleutel van de telefoon (P-256, 65 bytes, base64url), zoals bij push_subscriptions.
-- auth: het geheim van 16 bytes (base64url) dat bij dat paar hoort.
--
-- Een rij zonder deze twee (van voor deze migratie) krijgt niets: leesbaar versturen bestaat niet meer. Hij blijft
-- staan tot de app zich opnieuw meldt, met sleutel.
ALTER TABLE fcm_tokens ADD COLUMN p256dh TEXT;
ALTER TABLE fcm_tokens ADD COLUMN auth TEXT;
