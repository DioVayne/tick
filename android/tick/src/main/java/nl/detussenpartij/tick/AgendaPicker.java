package nl.detussenpartij.tick;

import android.app.Activity;
import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.drawable.ColorDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.function.Consumer;

/**
 * "Herinner me…" bij snel toevoegen (Q-55, Q-59): op een telefoon over het hele scherm het rooster (AgendaPickView), ook
 * zonder gekoppelde agenda (dan zonder afspraken). Eén tik op een halfuur kiest en sluit. Bovenaan staat wat er nu staat;
 * onderaan Wissen (alleen als er iets staat) en "Andere datum…" (de gewone datum- en tijdkiezer, die niet terugleidt naar
 * hier). Zoals agendapick.js in de web-app sinds Q-54.
 */
final class AgendaPicker {
    private AgendaPicker() {}

    /**
     * @param current de huidige keuze of null
     * @param currentText die keuze in woorden ("morgen 10:00"), of null
     * @param onClear Wissen; alleen getoond met een keuze
     */
    static void show(Activity a, AgendaGrid.Data data, List<AgendaGrid.Task> tasks, LocalDateTime current, String currentText,
                     Consumer<LocalDateTime> onPick, Runnable onClear, Runnable onOther) {
        ZoneId zone = ZoneId.systemDefault();
        boolean phone = a.getResources().getConfiguration().smallestScreenWidthDp < 600;
        Dialog dlg = new Dialog(a, phone ? android.R.style.Theme_DeviceDefault_NoActionBar : 0);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setContentView(R.layout.agenda_pick);
        Window w = dlg.getWindow();
        View root = dlg.findViewById(R.id.agenda_root);
        if (w != null) {
            // Telefoon: het hele scherm (kiezen is hier de hoofdzaak). Tablet: een venster van 90 % hoog, onderaan.
            w.setBackgroundDrawable(new ColorDrawable(phone ? a.getColor(R.color.widget_bg) : Color.TRANSPARENT));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    phone ? WindowManager.LayoutParams.MATCH_PARENT : (int) (a.getResources().getDisplayMetrics().heightPixels * 0.9));
            w.setGravity(Gravity.BOTTOM);
            // Het toetsenbord van de popup hoort hier niet.
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            if (!phone) root.setBackgroundResource(R.drawable.sheet_bg);
            // Licht thema: donkere pictogrammen in de statusbalk, anders vallen ze weg op de lichte achtergrond.
            boolean night = (a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            int lightBars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            if (phone && w.getInsetsController() != null) w.getInsetsController().setSystemBarsAppearance(night ? 0 : lightBars, lightBars);
        }
        // Niet onder de statusbalk of de navigatiebalk (de app tekent edge-to-edge).
        int top = root.getPaddingTop(), bottom = root.getPaddingBottom();
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets in = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(in.left, top + in.top, in.right, bottom + in.bottom);
            return WindowInsets.CONSUMED;
        });
        TextView range = dlg.findViewById(R.id.agenda_range);
        AgendaPickView grid = new AgendaPickView(a);
        ((FrameLayout) dlg.findViewById(R.id.agenda_host)).addView(grid,
                new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        Long picked = current == null ? null : current.atZone(zone).toInstant().toEpochMilli();
        grid.setData(data, tasks, picked, at -> {
            dlg.dismiss();
            onPick.accept(AgendaGrid.wallClock(at, zone));
        }, () -> {
            // Alleen bij een andere tekst: setText op een wrap_content-TextView legt het hele venster opnieuw uit, en dit
            // loopt bij elk beeldje van het vegen (Q-66).
            String r = grid.range();
            if (!r.contentEquals(range.getText())) range.setText(r);
        });
        TextView now = dlg.findViewById(R.id.agenda_current);
        if (current != null && currentText != null) {
            now.setText(a.getString(R.string.apick_current, currentText));
            now.setVisibility(View.VISIBLE);
        }
        dlg.findViewById(R.id.agenda_prev).setOnClickListener(v -> grid.page(-1));
        dlg.findViewById(R.id.agenda_next).setOnClickListener(v -> grid.page(1));
        dlg.findViewById(R.id.agenda_close).setOnClickListener(v -> dlg.dismiss());
        View clear = dlg.findViewById(R.id.agenda_clear);
        clear.setVisibility(current != null && onClear != null ? View.VISIBLE : View.GONE);
        clear.setOnClickListener(v -> {
            dlg.dismiss();
            onClear.run();
        });
        dlg.findViewById(R.id.agenda_other).setOnClickListener(v -> {
            dlg.dismiss();
            onOther.run();
        });
        ((TextView) dlg.findViewById(R.id.agenda_legend)).setText(legend(a, data, grid));
        dlg.show();
    }

    /** Vrij, Afspraak, Suggestie, Ter info (als die er is), de agenda's in hun kleur (met twee of meer) en "· taak in Tick". */
    private static CharSequence legend(Activity a, AgendaGrid.Data data, AgendaPickView grid) {
        SpannableStringBuilder s = new SpannableStringBuilder();
        item(s, grid.freeText(false), a.getString(R.string.apick_free));
        if (data.busy != null && !data.busy.isEmpty()) item(s, a.getColor(R.color.widget_muted), a.getString(R.string.apick_busy));
        if (!AgendaGrid.tips(data.busy, System.currentTimeMillis(), ZoneId.systemDefault()).isEmpty())
            item(s, a.getColor(R.color.agenda_tip), a.getString(R.string.apick_tip));
        if (data.busy != null) for (AgendaGrid.Busy b : data.busy) if (b.info) {
            // Q-61: gestreept = uit een agenda die alleen ter info is (telt niet als bezet).
            item(s, a.getColor(R.color.widget_muted), a.getString(R.string.apick_info), "▨");
            break;
        }
        for (AgendaGrid.Source src : data.sources.values()) {
            String name = src.name.isEmpty() ? a.getString(R.string.nat_agenda_src_n, src.index + 1) : src.name;
            item(s, grid.colorOf(src), name);
        }
        s.append(a.getString(R.string.nat_agenda_task));
        return s;
    }

    private static void item(SpannableStringBuilder s, int color, String label) {
        item(s, color, label, "■");
    }

    private static void item(SpannableStringBuilder s, int color, String label, String mark) {
        int start = s.length();
        s.append(mark);
        s.setSpan(new ForegroundColorSpan(color), start, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        s.append(' ').append(label).append("    ");
    }
}
