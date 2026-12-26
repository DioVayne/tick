package nl.detussenpartij.tick;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import nl.detussenpartij.tick.logic.TextCut;

import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Bouwt de rijen van de widget (taak en kopje) als RemoteViews. Dezelfde code vult de lijst op het startscherm
 * (TaskListService) en het voorbeeld in de instellingen (SettingsActivity, via RemoteViews.apply), zodat het voorbeeld
 * precies de widget is. Elke stap (uiterlijk, titel, tijd, metaregel, lijstpil, klikken) is een eigen methode; iets
 * nieuws in de rij krijgt er een bij.
 *
 * Kleuren gaan als resource mee (RemoteViews.setColor), niet als vaste waarde: de launcher zoekt ze op als hij de rij
 * toont, dus na een wissel tussen licht en donker kloppen ze meteen, ook voordat de widget opnieuw opgebouwd is. Alleen de
 * lijstkleur in de metaregel is een vaste waarde (een middentint die op beide leesbaar blijft).
 */
final class WidgetRows {
    private final Context ctx;
    private final WidgetLook look;
    private final String view;
    private final Map<String, Integer> subtasks;
    private final Set<String> listNames;
    private final Instant now;
    /** Mijn user_id ("" als onbekend), om "Sanne doet dit" en "Gedeeld met" niet over mezelf te zeggen. */
    private final String me;

    WidgetRows(Context ctx, WidgetLook look, String view, Map<String, Integer> subtasks, Set<String> listNames, Instant now,
               String me) {
        this.ctx = ctx;
        this.look = look;
        this.view = view == null ? "" : view;
        this.subtasks = subtasks;
        this.listNames = listNames;
        this.now = now;
        this.me = me == null ? "" : me;
    }

    /** Kopje boven een groep (alleen in de weergave Ruim). Te laat in de kleur van te laat. */
    RemoteViews section(int section) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_section);
        int text;
        switch (section) {
            case WidgetSections.OVERDUE: text = R.string.today_late; break;
            case WidgetSections.TODAY: text = R.string.today_title; break;
            case WidgetSections.PINNED: text = R.string.nat_widget_section_pinned; break;
            default: text = R.string.nat_widget_section_other; break;
        }
        rv.setTextViewText(R.id.section_text, ctx.getString(text));
        rv.setTextViewTextSize(R.id.section_text, TypedValue.COMPLEX_UNIT_SP, look.sectionSp());
        rv.setColor(R.id.section_text, "setTextColor", section == WidgetSections.OVERDUE ? R.color.overdue : R.color.widget_muted);
        return rv;
    }

    /**
     * Een taak. doneAt: moment van de afvinktik (ms), of 0 als hij open is. groupEnd: extra ruimte erna. first: eerste
     * taak van een blok (geen lijntje erboven).
     */
    RemoteViews task(JSONObject t, long doneAt, boolean groupEnd, boolean first) {
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_item);
        boolean done = doneAt > 0;
        bindWords(rv);
        applyLook(rv, groupEnd, first);
        bindTitle(rv, t, done);
        Instant at = remindAt(t);
        Integer subs = subtasks.get(t.optString("id"));
        int openSubs = subs == null ? 0 : subs;
        RowMeta plan = RowMeta.plan(t, done, isMixed(), look.roomy, look.narrow, me, openSubs, at != null);
        // Net afgevinkt: de metaregel die de open taak had, blijft onzichtbaar op zijn plek, zodat de rij even hoog blijft
        // en de taken eronder niet verschuiven.
        RowMeta open = done ? RowMeta.plan(t, false, isMixed(), look.roomy, look.narrow, me, openSubs, at != null) : plan;
        bindMeta(rv, t, open, done);
        bindTime(rv, plan, at, CondAll.waits(t)); // waits: condall (Q-48)
        bindPill(rv, t, plan.pill, plan.time);
        bindClicks(rv, t, doneAt);
        return rv;
    }

    /**
     * De vaste woorden van een rij, in de taal van de app. Wat in de layout staat (@string) zoekt de launcher zelf op, in
     * de taal van de telefoon: met de app op Nederlands en de telefoon op Engels stond er "Undo" in een Nederlandse widget.
     */
    private void bindWords(RemoteViews rv) {
        rv.setTextViewText(R.id.undo, ctx.getString(R.string.render_undo));
        rv.setContentDescription(R.id.check, ctx.getString(R.string.render_check));
        rv.setContentDescription(R.id.repeat, ctx.getString(R.string.nat_repeats));
        rv.setContentDescription(R.id.place, ctx.getString(R.string.nat_meta_place));
        rv.setContentDescription(R.id.trigger, ctx.getString(R.string.render_ha_wait));
    }

    /**
     * Maten uit WidgetLook: tekstgrootte, bolletje dat meeschaalt, ruimte boven en onder het tekstblok, kaartje (Ruim) of
     * vlakke rij met een lijntje erboven (Compact). Alles steeds zetten: de lijst hergebruikt rijen.
     */
    private void applyLook(RemoteViews rv, boolean groupEnd, boolean first) {
        float density = ctx.getResources().getDisplayMetrics().density;
        rv.setTextViewTextSize(R.id.title, TypedValue.COMPLEX_UNIT_SP, look.titleSp());
        rv.setInt(R.id.title, "setMaxLines", look.titleLines());
        rv.setTextViewTextSize(R.id.meta_text, TypedValue.COMPLEX_UNIT_SP, look.smallSp());
        rv.setViewLayoutWidth(R.id.check, look.checkWidthDp(), TypedValue.COMPLEX_UNIT_DIP);
        rv.setViewLayoutHeight(R.id.check, look.checkHeightDp(), TypedValue.COMPLEX_UNIT_DIP);
        int checkPad = Math.round(WidgetLook.CHECK_VPAD_DP * density);
        rv.setViewPadding(R.id.check, Math.round(WidgetLook.CHECK_START_DP * density), checkPad,
                Math.round(WidgetLook.CHECK_END_DP * density), checkPad);
        rv.setTextViewTextSize(R.id.undo, TypedValue.COMPLEX_UNIT_SP, look.undoSp());
        // Op het tekstblok, niet op de rij: dan is een rij van één regel precies zo hoog als het tikvlak van het bolletje.
        int textPad = Math.round(look.textPadDp() * density);
        rv.setViewPadding(R.id.row, 0, 0, 0, 0);
        rv.setViewPadding(R.id.text_block, 0, textPad, 0, textPad);
        rv.setInt(R.id.row, "setBackgroundResource", look.tiles() ? R.drawable.tile_bg : 0);
        rv.setViewLayoutMargin(R.id.row, RemoteViews.MARGIN_BOTTOM, groupEnd ? look.groupGapDp() : look.gapDp(),
                TypedValue.COMPLEX_UNIT_DIP);
        // Het lijntje begint waar de tekst begint: rand van de rij (4 dp) plus het tikvlak van het bolletje.
        show(rv, R.id.rule, look.rules() && !first);
        rv.setViewLayoutMargin(R.id.rule, RemoteViews.MARGIN_START, 4 + look.checkWidthDp(), TypedValue.COMPLEX_UNIT_DIP);
    }

    /** Meer dan er in een rij past: een titel van een halve bladzijde neemt anders de plek van tien andere taken in. */
    private static final int TITLE_MAX = 200;

    private static String title(JSONObject t) {
        String title = t.optString("title");
        return title.length() <= TITLE_MAX ? title : TextCut.to(title, TITLE_MAX) + "…";
    }

    /** Titel; net afgevinkt doorgestreept en grijs, met een vinkje. */
    private void bindTitle(RemoteViews rv, JSONObject t, boolean done) {
        String title = title(t);
        if (done) {
            SpannableString s = new SpannableString(title);
            s.setSpan(new StrikethroughSpan(), 0, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            rv.setTextViewText(R.id.title, s);
            rv.setColor(R.id.title, "setTextColor", R.color.widget_muted);
            rv.setImageViewResource(R.id.check, R.drawable.ic_widget_done);
        } else {
            rv.setTextViewText(R.id.title, title);
            rv.setColor(R.id.title, "setTextColor", R.color.widget_text);
            rv.setImageViewResource(R.id.check, R.drawable.ic_circle);
        }
    }

    private static Instant remindAt(JSONObject t) {
        String remind = WidgetFilter.remindText(t);
        if (remind.isEmpty()) return null;
        try {
            return Instant.parse(remind);
        } catch (Exception e) {
            return null; // geen leesbare tijd: geen herinnering tonen
        }
    }

    /**
     * De tijd van de herinnering, kort (ShortTime) rechts op de titelregel; voorbij in rood en vet. Taal en tijdzone van
     * nu, niet die van het starten van de app. Een schermlezer hoort de volledige datum.
     */
    private void bindTime(RemoteViews rv, RowMeta plan, Instant at, boolean waits) {
        show(rv, R.id.when, plan.time);
        if (!plan.time) return;
        rv.setTextViewTextSize(R.id.when, TypedValue.COMPLEX_UNIT_SP, look.smallSp());
        Locale locale = Locale.getDefault();
        ZonedDateTime zoned = now.atZone(ZoneId.systemDefault());
        String text = ShortTime.format(at, zoned, locale, ctx.getString(R.string.nat_widget_time_yesterday),
                ctx.getString(R.string.nat_widget_time_tomorrow));
        boolean late = at.isBefore(now) && !waits; // waits: wacht nog op plek of trigger (condall)
        SpannableString s = new SpannableString(text);
        if (late) s.setSpan(new StyleSpan(Typeface.BOLD), 0, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        rv.setTextViewText(R.id.when, s);
        rv.setColor(R.id.when, "setTextColor", late ? R.color.overdue : R.color.widget_muted);
        rv.setContentDescription(R.id.when, ctx.getString(R.string.nat_widget_time_desc, ShortTime.full(at, zoned, locale)));
    }

    /**
     * Metaregel (links onder de titel), alleen als er iets in staat; wat erin komt, kiest RowMeta. Eén tekst met
     * " · " ertussen: lijst (in de lijstkleur, smalle widget), wie het doet, open subtaken, met wie gedeeld. Daarna
     * herhaling en plaats als icoontje. hide: net afgevinkt, dan onzichtbaar maar op zijn plek.
     */
    private void bindMeta(RemoteViews rv, JSONObject t, RowMeta plan, boolean hide) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        if (plan.listInMeta) {
            String list = listName(t);
            append(sb, list, listColor(list, look.tiles() ? R.color.widget_card : R.color.widget_bg));
        }
        if (plan.doer != null) append(sb, ctx.getString(R.string.nat_meta_doer, plan.doer), 0);
        if (plan.subtasks > 0) {
            // Twee teksten in plaats van Android-meervouden: de teksten komen uit public/i18n.js (_one, _many).
            append(sb, ctx.getString(plan.subtasks == 1 ? R.string.nat_meta_subtasks_open_one
                    : R.string.nat_meta_subtasks_open_many, plan.subtasks), 0);
        }
        if (plan.sharedWith != null) {
            append(sb, plan.sharedOthers > 0
                    ? ctx.getString(plan.sharedOthers == 1 ? R.string.nat_meta_shared_with_more_one
                            : R.string.nat_meta_shared_with_more_many, plan.sharedWith, plan.sharedOthers)
                    : ctx.getString(R.string.share_with, plan.sharedWith), 0);
        } else if (plan.sharedPlain) {
            append(sb, ctx.getString(R.string.nat_meta_shared), 0);
        }
        rv.setTextViewText(R.id.meta_text, sb);
        show(rv, R.id.meta_text, sb.length() > 0);
        icon(rv, R.id.repeat, plan.repeat);
        icon(rv, R.id.place, plan.place);
        icon(rv, R.id.trigger, plan.trigger);
        rv.setViewVisibility(R.id.meta, !plan.any() ? View.GONE : hide ? View.INVISIBLE : View.VISIBLE);
    }

    /** Een icoontje van de metaregel; zijn maat gaat alleen mee als het er staat (elke rij telt mee, zie WidgetSize). */
    private void icon(RemoteViews rv, int id, boolean visible) {
        if (!show(rv, id, visible)) return;
        rv.setViewLayoutWidth(id, look.iconDp(), TypedValue.COMPLEX_UNIT_DIP);
        rv.setViewLayoutHeight(id, look.iconDp(), TypedValue.COMPLEX_UNIT_DIP);
    }

    /** Een stukje van de metaregel, met " · " ervoor als er al iets staat; color 0 is de gewone grijze kleur. */
    private static void append(SpannableStringBuilder sb, String part, int color) {
        if (sb.length() > 0) sb.append(" · ");
        int from = sb.length();
        sb.append(part);
        if (color != 0) sb.setSpan(new ForegroundColorSpan(color), from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static String listName(JSONObject t) {
        return WidgetFilter.normName(t.isNull("list") ? null : t.optString("list"));
    }

    /**
     * De lijstnaam in de lijstkleur (zo nodig iets lichter of donkerder, zodat hij op bg leesbaar is); Inbox grijs, net
     * als de pil in Alles in de webapp.
     */
    private int listColor(String list, int bg) {
        String hex = WidgetFilter.listColor(list, listNames, Locale.getDefault());
        return hex == null ? ctx.getColor(R.color.widget_muted)
                : WidgetFilter.readable(Color.parseColor(hex), ctx.getColor(bg) & 0xFFFFFF, isDark());
    }

    /**
     * De lijstnaam als pil, alleen als de widget meer dan één lijst toont en breed genoeg is (RowMeta). Altijd rechts op
     * de eerste titelregel, vóór de tijd, zodat hij steeds op dezelfde plek staat en de rij er niet hoger van wordt.
     */
    private void bindPill(RemoteViews rv, JSONObject t, boolean pill, boolean time) {
        show(rv, R.id.title_pill, pill);
        if (!pill) return;
        String list = listName(t);
        rv.setTextViewText(R.id.title_pill, list);
        rv.setTextViewTextSize(R.id.title_pill, TypedValue.COMPLEX_UNIT_SP, look.pillSp());
        rv.setTextColor(R.id.title_pill, listColor(list, R.color.widget_tag));
        float density = ctx.getResources().getDisplayMetrics().density;
        rv.setInt(R.id.title_pill, "setMaxWidth", Math.round(look.pillMaxDp() * density));
        rv.setViewLayoutMargin(R.id.title_pill, RemoteViews.MARGIN_END, time ? 6 : 8, TypedValue.COMPLEX_UNIT_DIP);
    }

    /**
     * Bolletje = afvinken, titel = openen, Ongedaan maken = terugzetten (woord, of pijltje op een smalle widget). Elke
     * rij zet alles, want de lijst hergebruikt rijen (en daarmee hun oude klikdoel). Op een net afgevinkte rij doen
     * bolletje en titel niets: de ontvanger negeert een tweede afvinktik, en terugzetten gaat alleen met de knop.
     */
    private void bindClicks(RemoteViews rv, JSONObject t, long doneAt) {
        boolean done = doneAt > 0;
        String id = t.optString("id");
        JSONObject repeat = t.optJSONObject("repeat");
        rv.setOnClickFillInIntent(R.id.check, new Intent()
                .putExtra(ActionReceiver.EXTRA_ID, id)
                // De keer die deze rij toont: loopt de widget achter, dan vinkt de tik niet de volgende keer af.
                .putExtra(ActionReceiver.EXTRA_OCCURRENCE, repeat == null ? null : repeat.optString("at", null)));
        rv.setOnClickFillInIntent(R.id.text_block, new Intent()
                .putExtra(ActionReceiver.EXTRA_ID, id)
                // Het scherm van deze widget gaat mee: de app opent de taak op die lijst (Launch.task).
                .putExtra(QuickAddActivity.EXTRA_VIEW, view)
                .putExtra(WidgetClickActivity.EXTRA_ACTION, done ? WidgetClickActivity.ACTION_NONE : WidgetClickActivity.ACTION_OPEN));
        boolean icon = look.undoIcon();
        show(rv, R.id.undo, done && !icon);
        show(rv, R.id.undo_icon, done && icon);
        if (!done) return; // niet in beeld, dus ook geen klikdoel nodig
        int undoId = icon ? R.id.undo_icon : R.id.undo;
        rv.setOnClickFillInIntent(undoId, new Intent()
                .putExtra(ActionReceiver.EXTRA_ID, id)
                .putExtra(ActionReceiver.EXTRA_TICKED_AT, doneAt)
                .putExtra(WidgetClickActivity.EXTRA_ACTION, WidgetClickActivity.ACTION_UNDO));
        rv.setContentDescription(undoId, ctx.getString(R.string.nat_undo_task, title(t)));
    }

    /** Alles en Vandaag tonen taken uit verschillende lijsten; dan helpt de lijstnaam. */
    private boolean isMixed() {
        return view.isEmpty() || WidgetFilter.TODAY.equals(view);
    }

    private boolean isDark() {
        return (ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }

    private static boolean show(RemoteViews rv, int id, boolean visible) {
        rv.setViewVisibility(id, visible ? View.VISIBLE : View.GONE);
        return visible;
    }

    // --- Weergave van een widget op het startscherm ---

    /** De maat van een widget staand (dp): breedte en hoogte; 0 als de launcher die niet doorgaf. */
    static int[] sizeDp(Context c, int widgetId) {
        android.os.Bundle o = android.appwidget.AppWidgetManager.getInstance(c).getAppWidgetOptions(widgetId);
        if (o == null) return new int[] {0, 0};
        return new int[] {o.getInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0),
                o.getInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)};
    }

    /**
     * Het uiterlijk van een widget: zijn eigen instellingen, Compact of Ruim naar keuze of naar zijn maat, en of hij
     * smal of laag is (titelregels, lijstnaam naast de titel of eronder, Ongedaan maken als woord of pijltje).
     */
    static WidgetLook lookOf(Context c, int widgetId) {
        int[] size = sizeDp(c, widgetId);
        boolean roomy = WidgetLook.isRoomy(Prefs.widgetMode(c, widgetId), size[0], size[1]);
        return new WidgetLook(Prefs.widgetFont(c, widgetId), Prefs.widgetSpacing(c, widgetId), roomy, size[0], size[1]);
    }

    /** Achtergrond van de hele widget: getint onder de kaartjes (Ruim), vlak met lijntjes (Compact). */
    static int background(WidgetLook look) {
        return look.tiles() ? R.drawable.widget_tint_bg : R.drawable.widget_bg;
    }

    /** Achtergrond van de melding bovenaan: een kaartje (Ruim) of een getint vlak (Compact, dat vlak is). */
    static int statusBackground(WidgetLook look) {
        return look.tiles() ? R.drawable.tile_bg : R.drawable.status_flat_bg;
    }
}
