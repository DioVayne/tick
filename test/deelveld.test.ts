import { describe, expect, it } from 'vitest';

// Regressie (Q-120): "Samen doen met" in de invoerkaart vroeg altijd om een naam of e-mailadres, ook op een openbare
// Tick, waar de server een getypte naam weigert. Elk veld dat om een persoon vraagt, komt uit recipientField.
const src = import.meta.glob<string>('../public/*.js', { query: '?raw', import: 'default', eager: true });

describe('velden die om een persoon vragen', () => {
  it('alleen verifybar.js kiest de placeholder', () => {
    const users = Object.keys(src).filter((f) => src[f].includes('share.to_placeholder') && !f.endsWith('/i18n.js'));
    expect(users).toEqual(['../public/verifybar.js']);
  });

  it('de invoerkaart gebruikt hetzelfde veld en keurt een ongeldig adres meteen af', () => {
    const composer = src['../public/composer.js'];
    expect(composer).toMatch(/recipientField\('add-share-to', others\.length > 0\)/);
    expect(composer).toMatch(/typed && other\.reportValidity\(\)/);
  });
});
