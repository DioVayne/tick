package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.database.Cursor;

import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Q-99: een mislukte of halve lezing van de agenda op de telefoon is nooit "agenda weg" of "geen afspraken". */
public class PhoneCalTest {
    /** Een cursor die zegt count rijen te hebben, er rows levert, en daarna stopt of (boom) een fout geeft. */
    private static Cursor cursor(int count, boolean boom, Object[]... rows) {
        int[] pos = {-1};
        return (Cursor) Proxy.newProxyInstance(PhoneCalTest.class.getClassLoader(), new Class<?>[] {Cursor.class}, (p, m, a) -> {
            switch (m.getName()) {
                case "getCount": return count;
                case "moveToNext":
                    if (++pos[0] < rows.length) return true;
                    if (boom) throw new IllegalStateException("provider weg");
                    return false;
                case "isNull": return rows[pos[0]][(int) a[0]] == null;
                case "getLong": return ((Number) rows[pos[0]][(int) a[0]]).longValue();
                case "getInt": return ((Number) rows[pos[0]][(int) a[0]]).intValue();
                case "getString": return (String) rows[pos[0]][(int) a[0]];
                default: throw new UnsupportedOperationException(m.getName());
            }
        });
    }

    private static final Object[] WERK = {3L, "Werk", "sam@example.com"};
    private static final Object[] AFSPRAAK = {3L, "Tandarts", 1000L, 2000L, 0, 0, null, null};

    private interface Read {
        void run() throws Exception;
    }

    private static void mislukt(Read r) {
        try {
            r.run();
        } catch (Exception e) {
            return;
        }
        fail("een mislukte lezing moet een fout geven");
    }

    @Test
    public void mislukteLijstIsGeenLegeLijst() {
        mislukt(() -> PhoneCal.infos(null));
        mislukt(() -> PhoneCal.infos(cursor(2, true)));
        mislukt(() -> PhoneCal.infos(cursor(2, true, WERK)));
        // Valt de provider weg tijdens het lezen, dan zegt moveToNext gewoon false: te weinig rijen.
        mislukt(() -> PhoneCal.infos(cursor(2, false, WERK)));
    }

    @Test
    public void gelukteLijstTeltOokAlsHijLeegIs() throws Exception {
        assertTrue(PhoneCal.infos(cursor(0, false)).isEmpty()); // echt weggehaald: verdwijnt gewoon
        List<PhoneCal.Info> one = PhoneCal.infos(cursor(1, false, WERK));
        assertEquals("3", one.get(0).id);
        assertEquals("Werk", one.get(0).name);
    }

    @Test
    public void mislukteAfsprakenZijnGeenLegeAgenda() throws Exception {
        Map<String, PhoneCalPlan.Cal> byId = Collections.singletonMap("3", new PhoneCalPlan.Cal("3", "Werk"));
        mislukt(() -> PhoneCal.events(null, byId));
        mislukt(() -> PhoneCal.events(cursor(2, true, AFSPRAAK), byId));
        mislukt(() -> PhoneCal.events(cursor(2, false, AFSPRAAK), byId));
        PhoneCalPlan.Cal cal = new PhoneCalPlan.Cal("3", "Werk");
        PhoneCal.events(cursor(1, false, AFSPRAAK), Collections.singletonMap("3", cal));
        assertEquals(1, cal.events.size());
        PhoneCal.events(cursor(0, false), byId);
    }
}
