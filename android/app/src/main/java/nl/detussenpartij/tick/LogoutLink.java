package nl.detussenpartij.tick;

/**
 * tick://logout?secret=…: "Alleen hier uitloggen" in de PWA, zodat ook de widget en de meldingen van deze telefoon
 * stoppen (LogoutActivity). Alleen met het uitloggeheim van deze app: dat gaat mee als de app Tick opent (unlink=…, zie
 * StartUrl.withUnlink), en de PWA bewaart het alleen in dat venster. Een andere site of app kent het niet, en Tick in
 * een gewone browser ook niet. Zonder Android-klassen, voor een gewone JUnit-test.
 */
final class LogoutLink {
    private LogoutLink() {}

    /** Draagt deze link het geheim van deze app? Zonder bewaard geheim nooit. */
    static boolean allowed(String uri, String stored) {
        return stored != null && !stored.isEmpty() && stored.equals(PairLink.param(uri, "logout", "secret"));
    }
}
