package nl.detussenpartij.tick;

import android.content.Context;
import android.view.View;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The grid of the calendars with made-up appointments, for the screenshots (the grid itself is package-private). */
public final class AgendaPickSample {
    private AgendaPickSample() {}

    /** From tomorrow afternoon three days long, on both sides of it titles with an emoji that have to be cut. */
    public static View grid(Context c, String several, String[] titles) {
        List<AgendaGrid.Busy> busy = new ArrayList<>();
        busy.add(new AgendaGrid.Busy("a", several, at(1, 14, 0), at(3, 14, 30), false, false));
        for (int i = 0; i < titles.length; i++) busy.add(new AgendaGrid.Busy("b", titles[i], at(1 + i, 12, 0), at(1 + i, 13, 0), false, false));
        AgendaPickView v = new AgendaPickView(c);
        v.setData(new AgendaGrid.Data(busy, Map.of("a", new AgendaGrid.Source("a", "", 0, 0), "b", new AgendaGrid.Source("b", "", 1, 1))),
                new ArrayList<>(), at(2, 11, 0), at -> { }, () -> { });
        return v;
    }

    private static long at(int days, int hour, int minute) {
        return LocalDate.now().plusDays(days).atTime(LocalTime.of(hour, minute)).atZone(ZoneId.of("Europe/Amsterdam")).toInstant().toEpochMilli();
    }
}
