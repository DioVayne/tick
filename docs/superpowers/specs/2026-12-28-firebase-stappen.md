# Firebase klaarzetten: stappen voor de eigenaar

Firebase is de meldingendienst van Google. De nieuwe Android-app heeft hem nodig voor meldingen die de telefoon niet zelf kan bedenken. Jij maakt het project en haalt twee bestanden op; de Manager doet de rest.

- **Duur:** ongeveer een kwartier, één keer.
- **Kosten:** niets. Meldingen zijn gratis in het gratis abonnement (Spark), en je hoeft geen betaalkaart op te geven ([prijzen](https://firebase.google.com/pricing), gelezen 2026-12-28). Kies nergens voor *Upgrade* of *Blaze*.
- **Wanneer:** vóór de overstap, liefst nu al. Dan kun je het in Tick Next proberen.

## Wat je nodig hebt
- Een computer met een browser.
- Het Google-account waarmee je ook in Play Console werkt. Dit account blijft eigenaar van het project.

## Deel 1: het project maken
1. Open <https://console.firebase.google.com/> en log in.
2. Klik op de knop om een nieuw project te maken (**Create a project**).
3. Typ als naam `Tick`.
4. Ga akkoord met de voorwaarden als Google daarom vraagt en klik op **Continue**.
5. Vraagt Google om **Gemini in Firebase**? Zet het uit.
6. Vraagt Google om **Google Analytics**? Zet het uit. Tick meet niets, en dat staat ook in de privacyverklaring.
7. Klik op **Create project** en wacht tot het klaar is.

## Deel 2: de vier apps toevoegen
Er zijn vier namen: de twee echte apps en de twee testversies (Tick Next). De testversies zijn nodig om meldingen vóór de overstap te proberen.

| Keer | Android package name | App nickname |
|---|---|---|
| 1 | `nl.detussenpartij.tick` | Tick GitHub |
| 2 | `nl.ticktodo.app` | Tick Play |
| 3 | `nl.detussenpartij.tick.next` | Tick Next GitHub |
| 4 | `nl.ticktodo.app.next` | Tick Next Play |

1. Klik op de projectpagina op het **Android**-icoon (of op **Add app** en dan Android).
2. Plak bij **Android package name** de eerste naam uit de tabel. Let op: een naam kun je later niet meer wijzigen.
3. Vul bij **App nickname** de naam uit de laatste kolom in.
4. Vraagt Google om een SHA-1? Laat dat leeg.
5. Klik op **Register app**.
6. Sla de volgende schermen over met **Next** en **Continue to console**. Je hoeft niets te downloaden of in te bouwen.
7. Doe stap 1 tot en met 6 ook voor de andere drie namen.

## Deel 3: twee bestanden ophalen
1. Klik op het tandwiel (**Settings**) en kies **General**.
2. Ga naar **Your apps** en kijk of alle vier de apps er staan.
3. Kies een van de apps en klik op **google-services.json**. Dit bestand bevat de gegevens van alle vier de apps.
4. Klik bovenaan op **Cloud Messaging**. Bij *Firebase Cloud Messaging API (V1)* moet **Enabled** staan. Staat er iets anders, meld dat dan aan de Manager.
5. Klik bovenaan op **Service accounts**.
6. Klik op **Generate new private key** en daarna op **Generate key**. Er wordt een tweede bestand gedownload, met een lange naam die eindigt op `.json`.

Is de knop bij stap 6 grijs of geeft hij een fout? Dan verbiedt de organisatie van je Google-account zulke sleutels. Stop en meld het aan de Manager.

**Het tweede bestand is geheim.** Wie het heeft, kan meldingen sturen namens Tick. Zet het nooit in de chat, in een mail, in git of in een gedeelde map. Open het niet; dat hoeft ook niet.

## Deel 4: de bestanden op de Think zetten
Ze horen in de map `/srv/dev/sleutels`, waar de andere sleutels van Tick ook staan. Die map staat niet in git.

1. Hernoem het geheime bestand op je computer naar `firebase-tick.json`.
2. Open PowerShell in de map met je downloads.
3. Plak deze regel en druk op Enter:
   ```
   scp firebase-tick.json google-services.json dio@think:/srv/dev/sleutels/
   ```
4. Ging het goed, verwijder dan beide bestanden uit je downloads en leeg de prullenbak.
5. Zeg tegen de Manager: **"de Firebase-bestanden staan klaar"**. Plak niets uit de bestanden in de chat.

Lukt stap 3 niet, laat de bestanden dan op je computer staan en meld alleen de foutmelding.

## Wat de Manager daarna doet
1. De bestanden alleen voor `dio` leesbaar maken.
2. Uit `google-services.json` de waarden halen: `FCM_PROJECT_ID`, `FCM_SENDER_ID`, `FCM_API_KEY` en per app het nummer voor `FCM_APPS`. Dit zijn geen geheimen, maar ze gaan toch niet in git.
3. Ze in de instellingen van beide Ticks zetten: op je eigen Tick de twee namen met `nl.detussenpartij.tick`, op app.ticktodo.nl de twee met `nl.ticktodo.app`.
4. De geheime sleutel als `FCM_PUSH_ACCOUNT` op beide servers opslaan, zonder hem te tonen.
5. Uitrollen, en met Tick Next een testmelding sturen.

De techniek staat in `ARCHITECTURE.md`, onder "Firebase setup (owner)".

## Zo zie je dat het werkt
1. Open Tick Next en ga naar **Instellingen › Meldingen**.
2. Onder *Stuur testmelding* staat niet meer dat deze Tick nog geen meldingen naar de app stuurt.
3. Open Tick in de browser op je computer en kies **Instellingen › Meldingen › Stuur testmelding**. De melding komt op je telefoon.

## Wat er gebeurt zonder Firebase
Dit blijft werken: herinneringen op een tijd, meldingen op een plek, de widget en alles offline. Dit komt dan **niet** meer op de telefoon:
- de dagelijkse melding over taken die te laat zijn;
- Home Assistant-triggers;
- een taak of lijst die iemand met je deelt, en "is afgevinkt";
- een nieuwe afspraak die op een taak valt.

De app van nu krijgt die meldingen wel, via Chrome. Zonder Firebase gaat de overstap dus ten koste van iedereen die ze gebruikt. **Advies: stap niet over voordat dit op beide Ticks werkt.**

## Goed om te weten
- **Privacy.** Google geeft elke installatie een nummer en bezorgt de melding. Tick versleutelt de tekst voor jouw telefoon, dus Google kan hem niet lezen. Google ziet wel dat er een melding gaat, wanneer, ongeveer hoe groot en naar welk toestel. De Manager zet Firebase pas aan als die versleuteling op de server en in de app klaar is. Het formulier *Data safety* moet wel aangepast worden; de stappen staan in `store/google-play/switch-over.md`.
- **Mensen met een eigen Tick** en de app van GitHub hebben voor deze meldingen een eigen Firebase-project nodig, met daarin `nl.detussenpartij.tick`. De app haalt de gegevens bij hun Tick op, dus een andere app is niet nodig. In `SETUP.md` staat dit nog niet.
- **Sleutel kwijt of uitgelekt?** Meld het meteen. Je trekt hem in op <https://console.cloud.google.com/iam-admin/serviceaccounts> (project Tick, het account met `firebase-adminsdk`, **Keys**) en maakt een nieuwe volgens deel 3, stap 5 en 6.

Gecontroleerd op 2026-12-28 met de uitleg van Google: [project en apps](https://firebase.google.com/docs/android/setup), [sleutel van de server](https://firebase.google.com/docs/cloud-messaging/send/v1-api), [API-sleutels](https://firebase.google.com/docs/projects/api-keys). Niet zelf doorgeklikt: knoppen kunnen net iets anders heten.
