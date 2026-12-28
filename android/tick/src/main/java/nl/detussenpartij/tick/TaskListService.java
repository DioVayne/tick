package nl.detussenpartij.tick;

import android.appwidget.AppWidgetManager;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;
import android.widget.RemoteViewsService;

import nl.detussenpartij.tick.core.account.SessionMark;
import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * De rijen van een widget (Factory). Sinds 2.0.0-m6d gaan ze mee met de widget zelf (Factory.items, in
 * TaskWidgetProvider.build) en haalt het startscherm ze niet meer op bij deze dienst: brak die verbinding, dan bleven de
 * oude rijen staan, ook na uitloggen en bij wie daarna inlogde. De dienst zelf blijft alleen voor een widget die een
 * vorige versie tekende, tot de eerste keer opnieuw tekenen (meteen na de update).
 *
 * Uit de oude app, met een andere bron: de open taken en de stand van de sync komen uit de
 * gegevenslaag (LegacyTasks.widget) in plaats van uit Prefs (cache, outbox, syncError). Die laag haalt een afgevinkte
 * taak meteen uit de open taken; wat net is afgevinkt zet shown() zolang het venster van Ongedaan maken loopt terug
 * op zijn plek.
 */
public class TaskListService extends RemoteViewsService {
    @Override
    public RemoteViewsFactory onGetViewFactory(Intent intent) {
        // De launcher bindt de lijst ook in een proces dat verder niets deed: vanaf nu volgt het de gegevenslaag.
        LegacyWidget.watch(getApplicationContext());
        return new Factory(getApplicationContext(),
                intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID));
    }

    /**
     * De open taken zoals de widgets ze tonen: die van de gegevenslaag (cache, een JSON-array als tekst), met de taken
     * die net zijn afgevinkt (Prefs.pending, binnen het venster) zoals ze stonden toen en op hun oude plek
     * (Prefs.pendingShown). Zo schuift de lijst niet onder je vinger en houdt een herhalende taak zijn oude tijd tot
     * het venster om is.
     */
    static JSONArray shown(Context c, String cache, long now) throws org.json.JSONException {
        return shown(Prefs.held(c), cache, now);
    }

    private static JSONArray shown(Prefs.Held kept, String cache, long now) throws org.json.JSONException {
        JSONArray open = new JSONArray(cache);
        Set<String> held = UndoPlan.held(new JSONObject(kept.pending), now);
        if (held.isEmpty()) return open;
        JSONArray then;
        try {
            then = new JSONArray(kept.shown);
        } catch (org.json.JSONException e) {
            return open;
        }
        return UndoPlan.merge(then, open, held);
    }

    static class Factory implements RemoteViewsFactory {
        private final Context ctx;
        private final int widgetId;
        private final List<JSONObject> items = new ArrayList<>();
        /** Per rij het moment van de afvinktik (ms), of 0 als de taak open is. */
        private final List<Long> tickedAt = new ArrayList<>();
        private String view = "";
        private Map<String, Integer> subtasks = new java.util.HashMap<>();
        private Set<String> listNames = new java.util.HashSet<>();
        /** De rijen na de melding: taken en (Ruim) kopjes; zie WidgetSections. */
        private List<WidgetSections.Entry> entries = new ArrayList<>();
        private WidgetRows rows;
        /** Uiterlijk van deze widget bij de laatste opbouw (voor de achtergrond van de melding). */
        private WidgetLook look;
        /** De stand van de gegevenslaag bij de laatste opbouw (login, wachtrij, laatste sync); null: nog niet gelezen. */
        private LegacyTasks.Widget data;
        /** De login waarvoor data gelezen is. */
        private SessionMark login;
        /** De functie widget staat uit: geen taken, alleen een regel die dat zegt. */
        private boolean off;
        /** Zo vaak leest load() hooguit opnieuw omdat er intussen getikt is; elke tik laat daarna toch weer tekenen. */
        private static final int AGAIN = 3;

        Factory(Context ctx, int widgetId) {
            this.ctx = ctx;
            this.widgetId = widgetId;
        }

        @Override
        public void onCreate() {}

        /** Leest alleen wat de telefoon heeft (de database), dus direct. Het ophalen van de server doet de sync van :core. */
        @Override
        public void onDataSetChanged() {
            try {
                load();
            } catch (RuntimeException e) {
                // Een fout hier liet de lijst in de launcher voorgoed op "laden" staan (de widget reageerde dan niet
                // meer, ook niet na een verversing). Dan liever een lege lijst met een melding; de volgende keer opnieuw.
                android.util.Log.w("Tick", "Widgetlijst laden mislukt", e);
                items.clear();
                tickedAt.clear();
                entries = new ArrayList<>();
                rows = null;
                data = null;
                try {
                    decideStatus();
                } catch (RuntimeException ignored) {
                    status = WidgetStatus.decide(true, false, 0, false, false, true, 0, 0).with(emptyText());
                }
            }
        }

        private void load() {
            items.clear();
            tickedAt.clear();
            view = Prefs.widgetView(ctx, widgetId);
            long now = System.currentTimeMillis();
            off = !Features.on(ctx, Features.WIDGET);
            if (off) {
                // Uit: niets lezen en niets tonen behalve de regel "staat uit" (statusRow).
                data = null;
                entries = new ArrayList<>();
                rows = null;
                look = WidgetRows.lookOf(ctx, widgetId);
                return;
            }
            // De login van voor het lezen: is die straks voorbij, dan onthoudt decideStatus er niets van.
            login = LegacyTasks.mark(ctx);
            // De open taken en de vastgehouden rijen staan apart. Een tik of Ongedaan maken precies tussen het lezen van
            // die twee gaf een lijst zonder die rij: niet meer vastgehouden, en nog niet (of niet meer) open. Dus wat er
            // vastgehouden werd voor en na het lezen van de taken moet hetzelfde zijn, en anders nog eens.
            Prefs.Held held = Prefs.held(ctx);
            for (int i = 0; ; i++) {
                data = LegacyTasks.of(ctx).widget(now);
                Prefs.Held after = Prefs.held(ctx);
                if (after.same(held) || i == AGAIN) break;
                held = after;
            }
            if (!data.paired) {
                // Niemand ingelogd: alleen de regel "Log in", wat er ook nog op de telefoon staat.
                entries = new ArrayList<>();
                rows = null;
                look = WidgetRows.lookOf(ctx, widgetId);
                decideStatus();
                return;
            }
            try {
                JSONObject pending = new JSONObject(held.pending);
                JSONArray arr = shown(held, data.cache, now);
                subtasks = WidgetFilter.openSubtasks(arr);
                listNames = WidgetFilter.listNames(arr);
                for (JSONObject o : WidgetFilter.select(arr, view, ZonedDateTime.now())) {
                    String id = o.optString("id");
                    // Net afgevinkt: nog even op zijn plek (doorgestreept, met Ongedaan maken); shown() hield hem
                    // daarvoor vast. Na het venster toont de lijst wat de gegevenslaag heeft: een gewone taak is weg,
                    // een herhalende staat op zijn volgende keer.
                    boolean tapped = pending.has(id) && now - pending.optLong(id) <= UndoPlan.UNDO_WINDOW_MS;
                    items.add(o);
                    tickedAt.add(tapped ? pending.optLong(id) : 0L);
                }
            } catch (Exception ignored) {
                // lege lijst
            }
            // Uiterlijk van deze widget: zijn eigen instellingen, Compact of Ruim naar keuze of naar zijn maat.
            look = WidgetRows.lookOf(ctx, widgetId);
            Instant at = Instant.ofEpochMilli(now);
            entries = WidgetSections.plan(items, view, at, look.sections());
            rows = new WidgetRows(ctx, look, view, subtasks, listNames, at, data.userId);
            decideStatus();
        }

        /**
         * De melding bovenaan (WidgetStatus), of null als er niets te melden is; dan begint de lijst meteen met de
         * taken. Hij staat in de lijst (en niet in de kop) omdat sommige launchers de rest van de widget niet meer
         * bijwerken (Android 16+, "update deferred"), de lijst wel. Daarom gaat ook de tik erop via het sjabloon van
         * de lijst (WidgetClickActivity).
         */
        private WidgetStatus status = WidgetStatus.decide(true, false, 0, false, false, false, 0, 0);

        private void decideStatus() {
            long now = System.currentTimeMillis();
            LegacyTasks.Widget d = data;
            if (d == null) { // de gegevenslaag was niet te lezen: alleen "leeg"
                status = WidgetStatus.decide(true, false, 0, false, false, items.isEmpty(), 0, now).with(emptyText());
                return;
            }
            // Een wijziging die de server afwees: de widget zegt het even (NOTE_MS); hij staat bij Instellingen in de app.
            boolean noteActive = d.noteTitle != null && now - d.noteAt <= WidgetStatus.NOTE_MS;
            WidgetStatus current = WidgetStatus.decide(d.paired, noteActive, d.waiting, d.error, d.offline, items.isEmpty(), d.lastSync, now);
            status = current.with(text(current.kind, d));
            if (!d.paired) return;
            // Net iets afgevinkt: dan blijft staan wat er stond, zodat Ongedaan maken niet onder je vinger wegzakt.
            WidgetStatus decided = status;
            LegacyTasks.pin(login, () -> status = Prefs.holdLine(ctx, widgetId, decided, !items.isEmpty(), now)).run();
        }

        /** De tekst van een melding. */
        private String text(WidgetStatus.Kind kind, LegacyTasks.Widget d) {
            switch (kind) {
                case PAIR: return ctx.getString(R.string.nat_status_pair);
                case NOTE: return note(d);
                // Twee teksten in plaats van Android-meervouden: de teksten komen uit public/i18n.js (_one, _many).
                case WAITING: return ctx.getString(d.waiting == 1 ? R.string.nat_outbox_waiting_one : R.string.nat_outbox_waiting_many, d.waiting);
                case OFFLINE: return ctx.getString(R.string.nat_status_offline);
                case SERVER: return syncError(ctx, d);
                case STALE: return ctx.getString(R.string.nat_widget_synced_at, TaskWidgetProvider.syncTime(ctx, d.lastSync));
                case EMPTY: return emptyText();
                default: return "";
            }
        }

        private String emptyText() {
            return ctx.getString(WidgetFilter.TODAY.equals(view) ? R.string.nat_widget_empty_today
                    : view.isEmpty() ? R.string.nat_widget_empty : R.string.nat_widget_empty_list);
        }

        /** Is er iemand ingelogd, voor zover te lezen? Met de functie uit wordt dat niet gelezen: nee. */
        boolean paired() {
            return data != null && data.paired;
        }

        private int head() {
            return off || status.visible() ? 1 : 0;
        }

        /** De tekst van de laatste mislukte verversing ("Niet bijgewerkt: …"), of leeg als die gelukt is. */
        static String syncError(Context c, LegacyTasks.Widget d) {
            if (d == null || !d.error) return "";
            String why = d.offline ? c.getString(R.string.nat_error_offline)
                    : !d.errorText.trim().isEmpty() ? d.errorText.trim() : c.getString(R.string.nat_error_server, "").trim();
            return c.getString(R.string.nat_sync_failed, why);
        }

        /** "Niet opgeslagen: ‘titel’ (reden)" voor de wijziging die de server afwees; outbox_dropped in de oude app. */
        private String note(LegacyTasks.Widget d) {
            // Weg of niet meer gedeeld: dat zeggen, in plaats van een statuscode.
            String reason = d.noteStatus == 403 || d.noteStatus == 404 ? ctx.getString(R.string.nat_outbox_gone)
                    : ctx.getString(R.string.nat_error_server, String.valueOf(d.noteStatus));
            return ctx.getString(R.string.nat_outbox_dropped, d.noteTitle, reason);
        }

        /** De functie widget staat uit: één rustige regel; een tik opent de app (waar de schakelaar staat). */
        private RemoteViews offRow() {
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_status);
            WidgetLook l = look != null ? look : WidgetRows.lookOf(ctx, widgetId);
            rv.setInt(R.id.status_row, "setBackgroundResource", WidgetRows.statusBackground(l));
            rv.setTextViewText(R.id.status_text, ctx.getString(R.string.nat_widget_off));
            rv.setColor(R.id.status_text, "setTextColor", R.color.widget_muted);
            rv.setViewVisibility(R.id.status_action, android.view.View.GONE);
            rv.setTextViewText(R.id.status_action, "");
            rv.setContentDescription(R.id.status_row,
                    ctx.getString(R.string.nat_widget_off) + " · " + ctx.getString(R.string.nat_widget_off_hint));
            rv.setOnClickFillInIntent(R.id.status_row, new Intent()
                    .putExtra(WidgetClickActivity.EXTRA_ACTION, WidgetClickActivity.ACTION_PAIR));
            return rv;
        }

        private RemoteViews statusRow() {
            if (off) return offRow();
            if (status.kind == WidgetStatus.Kind.STALE) {
                RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_status_hint);
                rv.setTextViewText(R.id.status_hint, status.text);
                return rv;
            }
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_status);
            WidgetLook l = look != null ? look : WidgetRows.lookOf(ctx, widgetId);
            rv.setInt(R.id.status_row, "setBackgroundResource", WidgetRows.statusBackground(l));
            String text = status.text;
            String action = status.action == WidgetStatus.Action.RETRY ? ctx.getString(R.string.nat_status_retry)
                    : status.action == WidgetStatus.Action.ADD ? ctx.getString(R.string.nat_status_add) : null;
            // Kleuren als resource (setColor), zodat ze meewisselen met licht en donker; de actie staat er rechts naast.
            rv.setTextViewText(R.id.status_text, text);
            rv.setColor(R.id.status_text, "setTextColor", status.alert() ? R.color.overdue
                    : status.kind == WidgetStatus.Kind.PAIR ? R.color.widget_accent : R.color.widget_muted);
            rv.setViewVisibility(R.id.status_action, action != null ? android.view.View.VISIBLE : android.view.View.GONE);
            rv.setTextViewText(R.id.status_action, action != null ? action : "");
            rv.setContentDescription(R.id.status_row, action != null ? text + " · " + action : text);
            String click;
            switch (status.action) {
                case RETRY: click = WidgetClickActivity.ACTION_RETRY; break;
                case PAIR: click = WidgetClickActivity.ACTION_PAIR; break;
                case ADD: click = WidgetClickActivity.ACTION_ADD; break;
                default: click = WidgetClickActivity.ACTION_NONE;
            }
            // Altijd een fill-in intent (de lijst hergebruikt rijen); zonder actie doet de tik niets.
            rv.setOnClickFillInIntent(R.id.status_row, new Intent()
                    .putExtra(WidgetClickActivity.EXTRA_ACTION, click)
                    .putExtra(QuickAddActivity.EXTRA_VIEW, view));
            return rv;
        }

        @Override
        public RemoteViews getViewAt(int position) {
            try {
                if (position < head()) return statusRow();
                position -= head();
                if (rows == null || position < 0 || position >= entries.size()) return blank();
                WidgetSections.Entry e = entries.get(position);
                if (e.header) return rows.section(e.section);
                return rows.task(items.get(e.task), tickedAt.get(e.task), e.groupEnd, e.first);
            } catch (RuntimeException e) {
                // Een fout in één rij mag de lijst (en het proces) niet laten vastlopen.
                android.util.Log.w("Tick", "Widgetrij " + position + " mislukt", e);
                return blank();
            }
        }

        /** Meer taken dan er meegaan: hoeveel nog, met een tik naar deze lijst in de app. */
        private RemoteViews moreRow(int tasks) {
            RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget_status);
            WidgetLook l = look != null ? look : WidgetRows.lookOf(ctx, widgetId);
            String text = ctx.getString(R.string.nat_widget_more, tasks);
            rv.setInt(R.id.status_row, "setBackgroundResource", WidgetRows.statusBackground(l));
            rv.setTextViewText(R.id.status_text, text);
            rv.setColor(R.id.status_text, "setTextColor", R.color.widget_accent);
            rv.setViewVisibility(R.id.status_action, android.view.View.GONE);
            rv.setTextViewText(R.id.status_action, "");
            rv.setContentDescription(R.id.status_row, text);
            rv.setOnClickFillInIntent(R.id.status_row, new Intent()
                    .putExtra(WidgetClickActivity.EXTRA_ACTION, WidgetClickActivity.ACTION_MORE)
                    .putExtra(QuickAddActivity.EXTRA_VIEW, view));
            return rv;
        }

        /** Zoveel rijen gaan er hooguit mee, ook als ze klein zijn. */
        static final int MAX_ROWS = 100;

        /**
         * De rijen als onderdeel van de widget, samen niet groter dan budget (bytes): een te grote update neemt het
         * systeem niet aan, of het startscherm krijgt hem nooit. Past niet alles, dan is de laatste rij "Nog 12 in Tick".
         * Met budget 0 alleen die rij.
         */
        RemoteViews.RemoteCollectionItems items(int budget) {
            int count = getCount();
            int n = budget <= 0 ? 0 : Math.min(count, MAX_ROWS);
            while (true) {
                RemoteViews.RemoteCollectionItems made = items(n, count);
                if (n == 0) return made;
                int size = WidgetSize.of(made);
                if (size <= budget) return made;
                n = Math.min(n - 1, (int) (n * 0.95 * budget / size));
            }
        }

        private RemoteViews.RemoteCollectionItems items(int n, int count) {
            // Een kopje zonder taak eronder zegt niets.
            while (n < count && n > head() && entries.get(n - 1 - head()).header) n--;
            // Altijd hetzelfde aantal soorten: dan houdt het startscherm zijn lijst, en de plek waar je was.
            RemoteViews.RemoteCollectionItems.Builder made = new RemoteViews.RemoteCollectionItems.Builder()
                    .setHasStableIds(hasStableIds()).setViewTypeCount(getViewTypeCount());
            for (int i = 0; i < n; i++) made.addItem(getItemId(i), getViewAt(i));
            if (n < count) {
                int left = 0;
                for (int i = Math.max(0, n - head()); i < entries.size(); i++) if (!entries.get(i).header) left++;
                if (left > 0) made.addItem(Long.MIN_VALUE + 100, moreRow(left));
                else if (n == 0) made.addItem(getItemId(0), getViewAt(0)); // alleen een melding: die past altijd
            }
            return made.build();
        }

        private RemoteViews blank() {
            return new RemoteViews(ctx.getPackageName(), R.layout.widget_item);
        }

        @Override
        public int getCount() {
            return entries.size() + head();
        }

        @Override
        public RemoteViews getLoadingView() {
            return null;
        }

        @Override
        public int getViewTypeCount() {
            return 4; // melding, kleine tijd, taak en kopje
        }

        @Override
        public long getItemId(int position) {
            if (position < head()) return Long.MIN_VALUE; // melding
            position -= head();
            if (position < 0 || position >= entries.size()) return position;
            WidgetSections.Entry e = entries.get(position);
            if (e.header) return Long.MIN_VALUE + 1 + e.section; // kopje: vast per groep
            return items.get(e.task).optString("id").hashCode();
        }

        @Override
        public boolean hasStableIds() {
            return true;
        }

        @Override
        public void onDestroy() {
            items.clear();
            tickedAt.clear();
            entries.clear();
        }
    }
}
