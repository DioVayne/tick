import { describe, expect, it } from 'vitest';
import { call } from './helpers';
import { translate } from '../public/i18n.js';
import { privacyPage } from '../src/login';
import { mailProviders } from '../src/mail';

const page = (lang: string) => call('/privacy', { auth: null, headers: { 'accept-language': lang, accept: 'text/html' } });

describe('openbare privacypagina', () => {
  it('/privacy werkt zonder inloggen, in beide talen', async () => {
    const nl = await page('nl');
    expect(nl.status).toBe(200);
    expect(nl.headers.get('content-type')).toMatch(/text\/html/);
    const html = await nl.text();
    for (const key of ['priv.title', 'priv.location', 'priv.not', 'priv.rights_title']) expect(html).toContain(translate('nl', key));
    expect(html).toContain('href="/delete-account"');
    expect(await (await page('en')).text()).toContain(translate('en', 'priv.title'));
  });

  it('meldingen: versleuteld voor het apparaat, en wat de pushdienst (Firebase bij de Android-app) wel ziet', async () => {
    for (const lang of ['nl', 'en']) {
      const html = await (await page(lang)).text();
      for (const key of ['priv.what_push', 'priv.others_push']) expect(html).toContain(translate(lang, key).split("'")[0]);
      expect(translate(lang, 'priv.what_push')).toContain('Firebase');
    }
    expect(translate('en', 'priv.others_push')).toMatch(/encrypts the content.*cannot read it.*when.*how large.*device address/s);
    expect(translate('nl', 'priv.others_push')).toMatch(/versleutelt de inhoud.*niet lezen.*wanneer.*hoe groot.*apparaatadres/s);
  });

  it('zonder beheerder en adres (het voorbeeldadres telt niet): de algemene zin, geen mailto', async () => {
    const html = await (await page('nl')).text();
    expect(html).toContain(translate('nl', 'priv.who_unnamed'));
    expect(html).not.toContain('mailto:');
  });

  it("gekoppelde agenda's: wat, hoe vaak en wissen, alleen als de functie aan staat", async () => {
    const html = await (await page('nl')).text();
    expect(html).toContain(translate('nl', 'priv.calendar_title'));
    expect(html).toContain(translate('nl', 'priv.calendar'));
    expect(translate('en', 'priv.calendar')).toMatch(/title and the start and end time.*6 weeks.*encrypted.*Unlinking/s);
    expect(privacyPage('nl', null)).not.toContain(translate('nl', 'priv.calendar_title'));
    // Home Assistant-triggers staan altijd aan: wat Tick daarvan bewaart, staat er altijd.
    expect(privacyPage('nl', null)).toContain(translate('nl', 'priv.ha'));
    expect(translate('en', 'priv.ha')).toMatch(/names of your triggers.*came home.*never connects/s);
    expect(privacyPage('nl', null, undefined, [], false, true)).toContain(translate('nl', 'priv.calendar'));
  });

  it('met mail aan noemt de pagina de maildienst, zonder niet', () => {
    expect(privacyPage('nl', null, undefined, ['resend'])).toContain(translate('nl', 'priv.others_mail', { service: 'Resend' }));
    expect(privacyPage('nl', null, undefined, ['resend'])).toContain(translate('nl', 'priv.others_mail_queue'));
    expect(privacyPage('nl', null)).not.toContain('Resend');
    expect(privacyPage('nl', null)).not.toContain(translate('nl', 'priv.others_mail_queue'));
  });

  it('de genoemde dienst volgt MAIL_PROVIDERS: Cloudflare met binding noemt Cloudflare Email Service, niet Resend', () => {
    const env: any = { MAIL_FROM: 'Tick <a@example.com>', MAIL_PROVIDERS: 'cloudflare', EMAIL: { send: async () => ({}) }, RESEND_API_KEY: 'x' };
    const cf = privacyPage('en', null, undefined, mailProviders(env));
    expect(cf).toContain('Cloudflare Email Service');
    expect(cf).not.toContain('Resend');
    const both = privacyPage('en', null, undefined, mailProviders({ ...env, MAIL_PROVIDERS: 'cloudflare,resend' }));
    expect(both).toContain('Cloudflare Email Service');
    expect(both).toContain('Resend');
  });

  it('open Tick met alleen Cloudflare: nergens Resend, ook niet bij de uitnodigingen', () => {
    for (const lang of ['en', 'nl']) {
      const page = privacyPage(lang, null, undefined, ['cloudflare'], true);
      expect(page).toContain('Cloudflare Email Service');
      expect(page).not.toContain('Resend');
    }
  });

  it('op een openbare Tick: uitnodigingen per mail en het opruimen van onbevestigde accounts', () => {
    const open = privacyPage('nl', null, undefined, ['resend'], true);
    expect(open).toContain(translate('nl', 'priv.open_invites', { service: 'Resend' }));
    expect(open).toContain(translate('nl', 'priv.open_unverified'));
    expect(open).toContain(translate('nl', 'priv.open_reports'));
    expect(privacyPage('nl', null, undefined, ['resend'])).not.toContain(translate('nl', 'priv.open_reports'));
    expect(privacyPage('nl', null, undefined, ['resend'])).not.toContain(translate('nl', 'priv.open_invites'));
  });

  it('met naam en adres: beide op de pagina, en de naam wordt ge-escaped', () => {
    const html = privacyPage('nl', 'dio@ticktodo.nl', 'Dio <Communicatieadvies>');
    expect(html).toContain('Dio &#60;Communicatieadvies&#62;');
    expect(html).not.toContain('<Communicatieadvies>');
    expect(html).toContain('href="mailto:dio@ticktodo.nl"');
    expect(html).not.toContain(translate('nl', 'priv.who_unnamed'));
  });

  it('de verwijderpagina linkt naar de privacypagina', async () => {
    const html = await (await call('/delete-account', { auth: null, headers: { accept: 'text/html' } })).text();
    expect(html).toContain('href="/privacy"');
  });
});
