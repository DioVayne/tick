// Q-119: Instellingen zegt zelf wanneer het opengeklapte blok klaar is: data-ready="1" op #settings. Tick Next toont een
// blok als webpagina en wacht daarop. Geen imports: de tests gebruiken dit bestand direct.

/**
 * Houdt bij welke delen van de pagina nog laden. Het teken staat er als er een blok open is en niets in een open blok
 * nog laadt, ook als dat laden mislukte (dan staat de uitleg er). Bij elke verandering gaat het eerst weg; het komt
 * hooguit een tel later terug, zodat het nieuwe blok dan ook echt getekend is.
 * @param {{ dataset: Record<string, string | undefined> }} root
 * @param {(part: string) => boolean} isOpen staat dit deel in een open blok?
 * @param {() => boolean} anyOpen staat er een blok open?
 * @param {(fn: () => void) => unknown} [later]
 */
export function readySign(root, isOpen, anyOpen, later = (fn) => setTimeout(fn, 0)) {
  /** @type {Map<string, number>} */
  const busy = new Map();
  let turn = 0;
  const check = () => {
    delete root.dataset.ready;
    const mine = ++turn;
    later(() => {
      if (mine !== turn || !anyOpen() || [...busy.keys()].some(isOpen)) return;
      root.dataset.ready = '1';
    });
  };
  return {
    /** Na het open- of dichtklappen van een blok. */
    check,
    /** Dit deel laadt tot `work` klaar is, goed of fout. @template T @param {string} part @param {Promise<T>} work */
    track(part, work) {
      busy.set(part, (busy.get(part) ?? 0) + 1);
      if (isOpen(part)) check();
      const done = () => {
        const left = (busy.get(part) ?? 1) - 1;
        if (left) busy.set(part, left); else busy.delete(part);
        if (isOpen(part)) check();
      };
      work.then(done, done);
      return work;
    },
  };
}
