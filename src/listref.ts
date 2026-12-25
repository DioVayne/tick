import { HttpError } from './errors';

/**
 * Welke lijst een client bedoelt. Een lijst is een naam, en een naam kan tussen het maken van een wijziging en de aankomst
 * ervan (offline) van een andere lijst zijn geworden: hernoemd, of verwijderd en opnieuw gemaakt. Daarom mag een client de
 * vaste id erbij sturen (`list_ids`, uit `GET /api/lists`). Een bekende id wint van de naam; zonder id telt de naam.
 */
export type ListName = {
  /** De naam zoals de lijst nu heet, of de meegestuurde naam als er geen id was of de id weg is. */
  name: string;
  /** Er was een id, maar die is niet (meer) van een lijst van deze gebruiker: verwijderd of samengevoegd. */
  gone: boolean;
};

/** Zoekt de lijst van `userId` bij `id`; `name` is wat de client als naam meestuurde. Inbox is altijd Inbox. */
export async function resolveList(db: D1Database, userId: string, name: string, id: unknown): Promise<ListName> {
  if (id === undefined || id === null || id === '') return { name, gone: false };
  if (typeof id !== 'string') throw new HttpError(400, 'err.invalid_list_id');
  if (name === 'Inbox') return { name, gone: false };
  const now = await db.prepare('SELECT name FROM list_ids WHERE user_id = ? AND id = ?').bind(userId, id).first<string>('name');
  return now === null ? { name, gone: true } : { name: now, gone: false };
}

/** De naam van de lijst die de client bedoelt; 404 `err.list_unknown` als hij een id stuurde die weg is. */
export async function listByIdOrName(db: D1Database, userId: string, name: string, id: unknown): Promise<string> {
  const ref = await resolveList(db, userId, name, id);
  if (ref.gone) throw new HttpError(404, 'err.list_unknown');
  return ref.name;
}

/** Een id die een client zelf voor een nieuwe lijst kiest (offline gemaakt): 12 hextekens, zoals de server ze maakt. */
export function proposedListId(v: unknown): string | null {
  if (v === undefined || v === null || v === '') return null;
  if (typeof v !== 'string' || !/^[0-9a-f]{12}$/.test(v)) throw new HttpError(400, 'err.invalid_list_id');
  return v;
}
