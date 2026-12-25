-- Q-95: het soort push-adres van de native app (src/fcm.ts).
--
-- Firebase gaat van registratietokens naar installatie-ID's (FID): de app meldt zich aan met `register()` en krijgt
-- zijn FID terug; de server stuurt dan met het veld `fid` in plaats van `token`. Het veld `fid` neemt alleen FID's aan
-- en `token` is verouderd, dus de server moet per adres weten wat het is. De native app meldt 'fid'; een adres zonder
-- soort is een registratietoken ('token').
--
-- kind: 'fid' (installatie-ID van Firebase) of 'token' (registratietoken).
ALTER TABLE fcm_tokens ADD COLUMN kind TEXT NOT NULL DEFAULT 'token';
