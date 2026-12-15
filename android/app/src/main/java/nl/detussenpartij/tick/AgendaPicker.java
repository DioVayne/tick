package nl.detussenpartij.tick;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Consumer;

/**
 * "Kies in je agenda" bij snel toevoegen (Q-55): een venster over bijna het hele scherm met het rooster (AgendaPickView).
 * Eén tik op een halfuur kiest en sluit; "Andere dag of tijd…" opent de gewone datum- en tijdkiezer.
 */
final class AgendaPicker {
    private AgendaPicker() {}

    static void show(Activity a, AgendaGrid.Data data, List<AgendaGrid.Task> tasks, LocalDateTime current,
                     Consumer<LocalDateTime> onPick, Runnable onOther) {
        ZoneId zone = ZoneId.systemDefault();
        Dialog dlg = new Dialog(a);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(R.layout.agenda_pick);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, (int) (a.getResources().getDisplayMetrics().heightPixels * 0.9));
            w.setGravity(Gravity.BOTTOM);
            // Het toetsenbord van de popup hoort hier niet.
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        TextView range = dlg.findViewById(R.id.agenda_range);
        AgendaPickView grid = new AgendaPickView(a);
        ((FrameLayout) dlg.findViewById(R.id.agenda_host)).addView(grid,
                new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        Long picked = current == null ? null : current.atZone(zone).toInstant().toEpochMilli();
        grid.setData(data, tasks, picked, at -> {
            dlg.dismiss();
            onPick.accept(AgendaGrid.wallClock(at, zone));
        }, () -> range.setText(grid.range()));
        dlg.findViewById(R.id.agenda_prev).setOnClickListener(v -> grid.page(-1));
        dlg.findViewById(R.id.agenda_next).setOnClickListener(v -> grid.page(1));
        dlg.findViewById(R.id.agenda_close).setOnClickListener(v -> dlg.dismiss());
        dlg.findViewById(R.id.agenda_other).setOnClickListener(v -> {
            dlg.dismiss();
            onOther.run();
        });
        ((TextView) dlg.findViewById(R.id.agenda_legend)).setText(legend(a, data, grid));
        dlg.show();
    }

    /** Vrij, Afspraak, Suggestie, de agenda's in hun kleur (met twee of meer) en "· taak in Tick". */
    private static CharSequence legend(Activity a, AgendaGrid.Data data, AgendaPickView grid) {
        SpannableStringBuilder s = new SpannableStringBuilder();
        item(s, a.getColor(R.color.accent), a.getString(R.string.agenda_free));
        if (!data.busy.isEmpty()) item(s, a.getColor(R.color.widget_muted), a.getString(R.string.agenda_busy));
        if (!AgendaGrid.tips(data.busy, System.currentTimeMillis(), ZoneId.systemDefault()).isEmpty())
            item(s, a.getColor(R.color.agenda_tip), a.getString(R.string.agenda_tip));
        for (AgendaGrid.Source src : data.sources.values()) {
            String name = src.name.isEmpty() ? a.getString(R.string.agenda_src_n, src.index + 1) : src.name;
            item(s, grid.colorOf(src), name);
        }
        s.append(a.getString(R.string.agenda_task));
        return s;
    }

    private static void item(SpannableStringBuilder s, int color, String label) {
        int start = s.length();
        s.append("■");
        s.setSpan(new ForegroundColorSpan(color), start, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        s.append(' ').append(label).append("    ");
    }
}
