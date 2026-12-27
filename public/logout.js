// Uitloggen, los van het scherm (settingsview.js): eerst versturen wat nog wacht, dan vragen als dat niet lukt, dan pas de
// sessie beëindigen. Alles wat hier iets wist of afmeldt komt na een geslaagde /logout: mislukt die, dan blijf je ingelogd
// en verandert er niets.

/**
 * @param {{
 *   send: () => Promise<number>, confirm: (left: number) => Promise<boolean>, end: () => Promise<void>,
 *   cleanup: () => Promise<void>, failed: (e: Error) => void,
 * }} io `send` verstuurt wat wacht en geeft hoeveel er overblijft; `end` doet POST /logout en gooit als dat niet lukt
 * @returns {Promise<boolean>} of je nu uitgelogd bent
 */
export async function logoutFlow({ send, confirm, end, cleanup, failed }) {
  const left = await send();
  if (left > 0 && !(await confirm(left))) return false;
  try {
    await end();
  } catch (e) {
    failed(/** @type {Error} */ (e));
    return false;
  }
  await cleanup();
  return true;
}

/**
 * Q-111, alleen in de Android-app: na het uitloggen ook de widget en de meldingen van deze telefoon. Chrome opent de app
 * alleen kort na een tik. Duurde het versturen of uitloggen langer, dan vraagt `again` om nog een tik: Tick meldt het
 * uitloggen niet als klaar zolang de widget de taken nog toont.
 * @param {{ fresh: () => boolean, again: () => Promise<boolean>, open: () => void }} io
 */
export async function phoneLogout({ fresh, again, open }) {
  if (!fresh()) while (!(await again()));
  open();
}
