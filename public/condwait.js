// Testfeature "condall" (Q-48; src/condall.ts, public/condall.js): een taak in de stand "Pas als alles klopt" waarvan de
// tijd voorbij is, maar die nog wacht op een plek of een Home Assistant-trigger. Zijn tijd betekent "vanaf": hij is niet
// te laat. De server zet `cond_wait: true` zolang de melding van "alles" er deze keer nog niet was (alleen met de
// testfeature aan). Zo'n taak is niet rood, staat in Vandaag bij Vandaag (niet bij Te laat) en maakt het getal niet rood.
// Is het laatste gebeurd (de melding kwam), dan valt de vlag weg en is het een gewone taak waarvan de tijd voorbij is.
// Puur, zodat de tests het kunnen gebruiken.

/**
 * Wacht deze taak na zijn tijd nog op de rest?
 * @param {any} task
 * @param {number} nowMs
 */
export const waits = (task, nowMs) => task?.cond_wait === true && !!task.remind_at && Date.parse(task.remind_at) <= nowMs;
