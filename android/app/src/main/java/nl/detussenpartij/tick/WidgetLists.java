package nl.detussenpartij.tick;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Set;
import java.util.TreeSet;

/**
 * Houdt een widget op zijn eigen lijst als die anders gaat heten. De widget onthoudt de naam (Prefs.widgetView), maar de
 * id van een lijst blijft; die staat ernaast (Prefs.widgetList). Een widget die nog geen id heeft, krijgt die van de
 * lijst met zijn naam. De lijsten (GET /api/lists) haalt de app alleen op als dat nodig is: zie needed en due.
 */
final class WidgetLists {
    /** Voor dezelfde vraag (needed) niet vaker dan dit: een widget op een lege lijst zou het elke verversing doen. */
    static final long AGAIN_MS = 60 * 60_000;

    /** Na een geslaagde verversing: zo nodig de lijsten ophalen en de widgets laten volgen. Blokkeert; slikt fouten. */
    static void sync(Context c, JSONArray tasks) {
        try {
            Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            names.addAll(WidgetFilter.listNames(tasks));
            StringBuilder question = new StringBuilder(names.toString());
            boolean needed = false;
            for (int widget : widgets(c)) {
                String view = Prefs.widgetView(c, widget);
                String id = Prefs.widgetList(c, widget);
                if (!needed(view, id, names)) continue;
                needed = true;
                question.append('|').append(widget).append(':').append(id).append(':').append(view);
            }
            long now = System.currentTimeMillis();
            if (!needed || !due(question.toString(), Prefs.widgetListsFor(c), Prefs.widgetListsAt(c), now)) return;
            try {
                follow(c, new JSONArray(Api.call(c, "GET", "/api/lists", null)));
            } catch (Api.HttpException e) {
                Log.w("Tick", "Lijsten voor de widget ophalen mislukt", e); // straks opnieuw, niet elke verversing
            }
            Prefs.setWidgetLists(c, question.toString(), now);
        } catch (Exception e) {
            Log.w("Tick", "Widget kan de lijst niet volgen", e);
        }
    }

    /** lists: het antwoord van GET /api/lists. True als een widget een andere naam kreeg. */
    static boolean follow(Context c, JSONArray lists) {
        boolean renamed = false;
        for (int widget : widgets(c)) {
            String view = Prefs.widgetView(c, widget);
            if (!onList(view)) continue;
            String id = Prefs.widgetList(c, widget);
            JSONObject list = match(id, view, lists);
            if (list == null) continue;
            String name = WidgetFilter.normName(list.optString("name"));
            if (list.optString("id").equals(id) && name.equals(view)) continue;
            if (Prefs.followWidgetList(c, widget, view, name, list.optString("id")) && !name.equals(view)) renamed = true;
        }
        return renamed;
    }

    /** Moeten de lijsten erbij: de id is nog niet bekend, of er is geen open taak meer in een lijst met deze naam. */
    static boolean needed(String view, String id, Set<String> taskLists) {
        return onList(view) && (id.isEmpty() || !taskLists.contains(view));
    }

    static boolean due(String question, String last, long lastAt, long now) {
        return !question.equals(last) || now < lastAt || now - lastAt >= AGAIN_MS;
    }

    /** De lijst van een widget: die met zijn id, anders (id onbekend of lijst weg) die met zijn naam, anders null. */
    static JSONObject match(String id, String name, JSONArray lists) {
        JSONObject byName = null;
        for (int i = 0; i < lists.length(); i++) {
            JSONObject l = lists.optJSONObject(i);
            // Een oudere Tick geeft geen id's: dan valt er niets te volgen.
            if (l == null || l.optString("id").isEmpty()) continue;
            if (l.optString("id").equals(id)) return l;
            String n = WidgetFilter.normName(l.optString("name"));
            if (n.equals(name) || (byName == null && n.equalsIgnoreCase(name))) byName = l;
        }
        return byName;
    }

    /** Toont deze widget een eigen lijst (niet Alles, Vandaag of Inbox)? */
    static boolean onList(String view) {
        return !view.isEmpty() && !WidgetFilter.TODAY.equals(view) && !WidgetFilter.INBOX.equals(WidgetFilter.normName(view));
    }

    private static int[] widgets(Context c) {
        return AppWidgetManager.getInstance(c).getAppWidgetIds(new ComponentName(c, TaskWidgetProvider.class));
    }

    private WidgetLists() {}
}
