package nl.detussenpartij.tick;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * Onzichtbare tussenstap voor klikken in de widgetlijst: afvinken (bolletje, geen actie), ongedaan maken (knop in een
 * net afgevinkte rij), de taak in de app openen (titel), of niets (titel van een net afgevinkte rij). En de
 * melding bovenaan (WidgetStatus): opnieuw proberen, inloggen of een taak toevoegen. Die staat in de lijst, dus gaat
 * zijn tik ook via het sjabloon van de lijst en deze tussenstap.
 *
 * Afvinken, ongedaan maken en opnieuw proberen gebeuren hier meteen, niet met een broadcast: Android bezorgt een app er
 * een tegelijk, en de tik wachtte dan op elke ontvanger die nog bezig was (ActionReceiver).
 */
public class WidgetClickActivity extends Activity {
    static final String EXTRA_ACTION = "action";
    static final String ACTION_OPEN = "open";
    static final String ACTION_UNDO = "undo";
    static final String ACTION_NONE = "none";
    static final String ACTION_RETRY = "retry";
    static final String ACTION_PAIR = "pair";
    static final String ACTION_ADD = "add";
    /** "Nog 12 in Tick" onderaan: de app op de lijst van deze widget. */
    static final String ACTION_MORE = "more";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent in = getIntent();
        String action = in.getStringExtra(EXTRA_ACTION);
        String id = in.getStringExtra(ActionReceiver.EXTRA_ID);
        if (ACTION_RETRY.equals(action)) {
            // Zelfde als de knop Verversen: eerst de wachtrij (ook wat nog even zou wachten), dan de lijst.
            TaskWidgetProvider.refreshByUser(this, () -> {});
        } else if (ACTION_PAIR.equals(action)) {
            // De app zelf: zonder login toont die het inlogscherm. (Ook de regel "de widget staat uit" komt hier.)
            startActivity(Launch.app(this));
        } else if (ACTION_MORE.equals(action)) {
            String view = in.getStringExtra(QuickAddActivity.EXTRA_VIEW);
            startActivity(view == null || view.isEmpty() ? Launch.app(this) : Launch.list(this, view));
        } else if (ACTION_ADD.equals(action)) {
            String view = in.getStringExtra(QuickAddActivity.EXTRA_VIEW);
            // Staat snel toevoegen uit (de functie quickadd), dan is de popup er niet: de app zelf, op dit scherm.
            if (Features.on(this, Features.QUICKADD)) {
                startActivity(new Intent(this, QuickAddActivity.class)
                        .putExtra(QuickAddActivity.EXTRA_VIEW, view == null ? "" : view)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } else {
                startActivity(Launch.list(this, view));
            }
        } else if (id != null && !id.isEmpty()) {
            if (ACTION_OPEN.equals(action)) {
                // In de app, in een eigen taak: deze tussenstap wordt hieronder met zijn taak verwijderd.
                Launch.task(this, id, in.getStringExtra(QuickAddActivity.EXTRA_VIEW));
            } else if (ACTION_UNDO.equals(action)) {
                ActionReceiver.tapped(this, new Intent(ActionReceiver.ACTION_UNDO)
                        .putExtra(ActionReceiver.EXTRA_ID, id)
                        .putExtra(ActionReceiver.EXTRA_TICKED_AT, in.getLongExtra(ActionReceiver.EXTRA_TICKED_AT, 0)));
            } else if (!ACTION_NONE.equals(action)) {
                // Het bolletje: afvinken. Een tweede tik op een net afgevinkte taak negeert de ontvanger.
                ActionReceiver.tapped(this, new Intent(ActionReceiver.ACTION_DONE)
                        .putExtra(ActionReceiver.EXTRA_ID, id)
                        .putExtra(ActionReceiver.EXTRA_OCCURRENCE, in.getStringExtra(ActionReceiver.EXTRA_OCCURRENCE)));
            }
        }
        finishAndRemoveTask();
    }
}
