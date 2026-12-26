package nl.detussenpartij.tick;

import android.os.Parcel;
import android.os.Parcelable;

/**
 * Hoe groot een widget mag zijn. De rijen gaan mee in de update; die gaat in één stuk naar het systeem en vandaar naar
 * het startscherm, en daar is per app ongeveer 500 kB tegelijk voor. Is een update te groot, dan gooit het systeem de
 * verbinding met het startscherm weg en verandert er tot een herstart niets meer aan de widgets: dus ruim eronder
 * blijven, ook als alle widgets na elkaar getekend worden.
 */
final class WidgetSize {
    /** Voor alle widgets samen (bytes). */
    static final int TOTAL = 400_000;
    /** Meer krijgt één widget nooit. */
    static final int MOST = 250_000;

    private WidgetSize() {}

    /** Ruimte voor de rijen van elk van de widgets, als er zoveel op het startscherm staan. */
    static int budget(int widgets) {
        return Math.min(MOST, TOTAL / Math.max(1, widgets));
    }

    /** De maat zoals hij verstuurd wordt (bytes). */
    static int of(Parcelable what) {
        Parcel p = Parcel.obtain();
        try {
            what.writeToParcel(p, 0);
            return p.dataSize();
        } finally {
            p.recycle();
        }
    }
}
