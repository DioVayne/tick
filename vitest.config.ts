import { existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { cloudflareTest, readD1Migrations } from '@cloudflare/vitest-plugin';
import { configDefaults, defineConfig } from 'vitest/config';

// Dezelfde migraties als productie; test/setup.ts past ze toe op de lokale D1.
const migrations = await readD1Migrations(fileURLToPath(new URL('./migrations', import.meta.url)));

// Je eigen wrangler.jsonc als die er is, anders het voorbeeld (CI, een verse clone). De bindings hieronder
// overschrijven de vars, zodat beide dezelfde tests geven.
const configPath = existsSync('./wrangler.jsonc') ? './wrangler.jsonc' : './wrangler.example.jsonc';

export default defineConfig({
  plugins: [
    cloudflareTest({
      wrangler: { configPath },
      // Nooit de echte (externe) bindingen, zoals Workers AI uit je eigen wrangler.jsonc: tests gebruiken een nep-AI.
      // Een externe verbinding die openblijft liet de testrun na de laatste test hangen (Q-87).
      remoteBindings: false,
      miniflare: {
        // Tweede, lege D1 voor test/migratie.test.ts: die bouwt zelf een oude database op en migreert hem.
        d1Databases: ['MIGRATE_DB'],
        // Lokale R2 voor de bijlagen (een eigen wrangler.jsonc heeft hem misschien niet).
        r2Buckets: ['FILES'],
        // Vaste testwaarden; overschrijft ook een lokale .dev.vars (DEV_AUTH_BYPASS).
        bindings: {
          LOGIN_PASSWORD: 'test-wachtwoord',
          SESSION_SECRET: 'test-sessie-geheim',
          API_TOKEN: 'test-token',
          DEV_AUTH_BYPASS: '',
          FALLBACK_WEBHOOK: '',
          INBOX_TOKEN: 'test-inbox-token',
          TIMEZONE: 'Europe/Amsterdam',
          LOCALE: 'en',
          ANDROID_PACKAGE: '',
          ANDROID_CERT_SHA256: '',
          // Vaste testsleutel (alleen de vorm telt): het voorbeeld heeft een lege VAPID_PUBLIC_KEY.
          VAPID_PUBLIC_KEY: 'BODSvJ4nOeqW2EzlIrbRLEzxO227EYmlsX3hYfV5EC7-1QzMyXWS8RaBNnBArOM6FurdGPVpUOEu3IngsAsMSFY',
          ADMIN_CONTACT: 'mailto:test@example.com',
          OPERATOR_NAME: '',
          // Mail staat in de tests uit; test/mail.test.ts en test/forgot.test.ts zetten hem zelf aan.
          RESEND_API_KEY: '',
          MAIL_FROM: '',
          CALENDAR_FEEDS: 'true',
          // De testfeatures staan in de tests aan (src/features.ts): zet hier hun namen neer.
          TEST_FEATURES: 'placecheck,voicetasks,makesmaller,aiduration,aimanager',
          // FCM (push naar de native app) staat in de tests uit; test/fcm.test.ts zet het zelf aan.
          FCM_PROJECT_ID: '',
          TEST_MIGRATIONS: migrations,
        },
      },
    }),
  ],
  test: {
    setupFiles: ['./test/setup.ts'],
    // tools/ (the Manager's queue and landing scripts) runs in plain Node: npm run test:tools.
    exclude: [...configDefaults.exclude, 'tools/**'],
    // Alle testbestanden draaien tegelijk, elk met een eigen Miniflare; op een drukke machine duurt een zware test
    // (gedeelde lijsten, delen) dan ruim boven de 30 s zonder dat er iets mis is. Een ruime limiet kost niets zolang
    // tests slagen; minder workers wel (twee keer zo lang voor de hele suite).
    testTimeout: 120_000,
  },
});
