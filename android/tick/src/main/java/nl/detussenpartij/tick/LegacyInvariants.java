package nl.detussenpartij.tick;

/**
 * Wat bij de overstap van de oude app (android/app) naar deze app precies gelijk moet blijven, omdat Android of de
 * telefoon het onthoudt. De klassen in deze map zijn uit de oude app gekopieerd met dezelfde pakket- en klassenaam;
 * bij de overstap krijgt deze app het pakket van de oude en vindt hij alles hieronder terug. Verander hier dus niets
 * aan zonder een overgang te schrijven. LegacyInvariantsTest houdt de belangrijkste vast.
 *
 * <p><b>Klassen die het systeem bij naam kent</b> (AndroidManifest.xml; een PendingIntent wijst naar de klasse):
 * <ul>
 * <li>{@code .GeofenceReceiver}: alle geofences, PendingIntent met request-code 4 (FLAG_UPDATE_CURRENT | FLAG_MUTABLE).
 * <li>{@code .ActivityReceiver}: rijden en fietsen (Activity Transition API), request-code 5 (mutable).
 * <li>{@code .CondAllAlarm}: de wekker van "Pas als alles klopt", request-code 7 (immutable).
 * <li>{@code .ActionReceiver}: de knoppen van een melding; acties {@code <applicationId>.DONE}, {@code .UNDO} en
 *     {@code .DISMISSED}; extra's {@code id}, {@code key}, {@code fromNotification}, {@code tickedAt}.
 * <li>{@code .PlaceCheck$Receiver}: de proefmelding, request-code en meldings-id 0x71C4.
 * <li>{@code .BootReceiver} (exported): BOOT_COMPLETED en MY_PACKAGE_REPLACED. Na de update naar deze app zet hij de
 *     geofences opnieuw en bouwt hij de widgets opnieuw op, zonder dat de app geopend hoeft te worden.
 * <li>{@code .TaskWidgetProvider}: de widget (niet exported; in de oude app wel, maar het systeem bereikt hem ook zo). Een widget op het startscherm hoort bij deze klassenaam; met
 *     een andere naam is hij na de overstap weg. Zijn verversalarm: actie {@code <applicationId>.REFRESH},
 *     request-code 3 (immutable); de knop Verversen: dezelfde actie met extra {@code manual}, request-code 4.
 * <li>{@code .TaskListService}: de lijst van de widget (BIND_REMOTEVIEWS); de intent draagt het widget-id en zichzelf
 *     als data-URI, zodat elke widget zijn eigen adapter heeft.
 * <li>{@code .SettingsActivity} (exported): APPWIDGET_CONFIGURE; res/xml/widget_info.xml noemt hem met zijn volle naam.
 * <li>{@code .WidgetClickActivity}: het doel van elke tik in de lijst (het sjabloon, request-code 0, mutable; de rij
 *     vult {@code id}, {@code action} en {@code tickedAt} in) en stuurt afvinken en ongedaan maken door naar
 *     {@code .ActionReceiver} (DONE en UNDO, hierboven). De titel van een widget heeft request-code
 *     {@code 2000 + widget-id}, de plus {@code 1000 + widget-id}.
 * <li>{@code .QuickAddActivity} (exported): delen naar Tick ({@code SEND}, {@code text/plain}) en de snelkoppeling
 *     "Nieuwe taak" onder het app-icoon (id {@code quick_add}; een vastgezette snelkoppeling wijst naar deze klasse).
 *     De andere snelkoppeling heeft id {@code phone_settings} en opent de app zelf.
 * <li>{@code .PairActivity}: de koppellink {@code tick://pair?code=…&base=…&nonce=…}. In de oude app exported met
 *     een intent-filter (VIEW, DEFAULT, BROWSABLE, schema {@code tick}, host {@code pair}); hier zolang de apps naast
 *     elkaar staan ZONDER filter en niet exported. De overstap zet het filter terug (src/switch). De oude app had ook
 *     {@code .MainActivity} ({@code tick://settings}, met {@code ?show=phonecal} naar het agendablok) en
 *     {@code .SyncActivity} ({@code tick://sync}); die links doet LinkActivity, en de naam {@code .MainActivity}
 *     (een vastgezette snelkoppeling) wijst na de overstap daarheen.
 * <li>{@code .TickLauncherActivity}: het icoon op het startscherm, en waar oude widgets en meldingen naartoe wijzen.
 *     Na de overstap een andere naam voor NextActivity (src/switch).
 * <li>{@code .TickDelegationService}: de meldingen die de browser aan de app geeft; alleen na de overstap.
 * </ul>
 *
 * <p><b>Meldingen</b>: kanaal {@code updates} (Updates.CHANNEL), meldings-id en request-code {@code 0x7ac0}: de
 * updatemelding van de algemene app. Kanaal {@code locatie} (Notify.CHANNEL; de gebruiker kan het kanaal zelf ingesteld hebben);
 * meldings-id {@code taakId.hashCode()}; request-code van "weggeveegd" {@code code ^ 0x5EED}; de data-URI
 * {@code tick://taak/<id>} houdt alleen de PendingIntents per taak uit elkaar (er hoort geen intent-filter bij);
 * extra {@code tick_key} in de melding (GeoPlan.key van de plek).
 *
 * <p><b>Geofences</b>: request-id {@code <taak>#<key>} of, voor een extra plek, {@code <taak>#<key>/<n>}, met de
 * onderweg-straal erachter als {@code @car:750.0} of {@code @bike:300.0} (GeoPlan.requestId, taskId, fenceKey, placeIndex,
 * roadMode, roadRadius). GeoPlan.key is {@code lat|lng|radius|trigger}, of bij meer plekken {@code m} plus een hash.
 * Een geofence van de oude app die na de overstap nog afgaat, moet hiermee te lezen zijn.
 *
 * <p><b>Wat de telefoon bewaart</b>, SharedPreferences-bestand {@code tick} (Prefs):
 * <ul>
 * <li>{@code locFired}, {@code locSynced}, {@code locRearm}, {@code condInitial}: welke meldingen getoond, doorgegeven
 *     en weggeveegd zijn (taak-id naar key of tijdstip).
 * <li>{@code geoSig}, {@code geoIds}, {@code geoFullAt}: wat er bij Android aangemeld staat en wanneer voor het laatst alles.
 * <li>{@code geoLog}: het logboek; {@code netOutside}: de stand van het vangnet.
 * <li>{@code roadMode}, {@code roadModeAt}, {@code roadRadii}: de stand onderweg.
 * <li>{@code deviceStatus}, {@code deviceStatusAt}: wat het laatst aan de server gemeld is.
 * <li>{@code arrivals} (metingen) en {@code roadOn} (de schakelaar van onderweg): horen bij het toestel en blijven
 *     staan als het account vergeten wordt; al het andere hierboven gaat dan weg (Prefs.wipeAccountData).
 * <li>{@code base}, {@code token}, {@code userId}: de login, van :core (PrefsAccountStore); Prefs leest alleen token.
 * <li>De widget, per widget-id: {@code widget_<id>_view} (wat hij toont: leeg voor alles, {@code @today} of een
 *     lijstnaam), {@code widget_<id>_list} (nieuw in deze app: de vaste id van die lijst, zodat de widget meegaat als de
 *     lijst anders gaat heten; een widget van de oude app krijgt hem bij de eerste keer tekenen),
 *     {@code widget_<id>_font}, {@code widget_<id>_spacing}, {@code widget_<id>_mode}; daarvoor, één keer
 *     over te zetten (Prefs.migrateLook): {@code fontSp} en {@code spacingDp}. En {@code quickKeepOpen} ("Hierna nog een
 *     toevoegen"). Ze horen bij het toestel en blijven staan als het account vergeten wordt.
 * <li>{@code pending} (net afgevinkt in de widget: taak-id naar het tijdstip van de tik), {@code quickDraft} (het
 *     concept van snel toevoegen), {@code voiceKept} (nieuw in deze app: een opname of ingesproken taken die nog niet
 *     zijn toegevoegd; de opnames zelf staan in {@code files/voice}),
 *     {@code agenda} (de afspraken van "Kies in je agenda"), {@code lastSync}: horen bij
 *     het account en gaan dan weg.
 * <li>Agenda's van deze telefoon (PhoneCal): {@code phoneCals} (de aangevinkte agenda's, de nummers op de telefoon
 *     met komma's), {@code phoneCalsDirty}, {@code phoneCalsSent}, {@code phoneCalsError}; horen bij het account en gaan
 *     dan weg. Nieuw in deze app: {@code phoneCalsOffSent} (de functie staat uit en de server weet dat),
 *     {@code phoneCalsOwn} (welke agenda's in Tick deze login stuurt), {@code phoneCalsLinks} (welke er al via iets anders
 *     in staan) en {@code phoneCalsLogin} (wanneer hier is ingelogd).
 * <li>De updatecheck: {@code updateCheckedAt}, {@code updateNotified}; horen bij het toestel en blijven.
 * <li>Het koppelgeheim van de oude app: {@code pairNonce}, {@code pairNonceAt}; blijven tot er gekoppeld is.
 * </ul>
 * Bestand {@code tick_placecheck}: {@code requested}, {@code fired}, {@code shown}, {@code locked} (de proefmelding).
 *
 * <p><b>Wat anders is dan in de oude app</b> (de overstap zelf: core/takeover en docs/switch-over.md):
 * <ul>
 * <li>De taken stonden als tekst in {@code tick}/{@code cache}, de wachtrij in {@code outbox} en {@code pending}; hier
 *     staan ze in de database van :core. De overstap zet ze daarin over; de oude teksten blijven staan, en deze app
 *     houdt ze bij voor de weg terug.
 * <li>Het bestand {@code tick_features} (testfeatures van de server) wordt niet meer gelezen: dat doet het register
 *     van functies. De schakelaar van de gebruiker staat in {@code tick_features_user} (sleutel {@code places}).
 * <li>De jobs van de oude app hadden id 1 tot en met 7; :core gebruikt 101 en 102, de verversknop van de widget 103 (WidgetRefreshJob)
 *     en wat er na een tik nog loopt 104, met 105 om terug te komen als de app intussen gestopt is (Aftermath). De
 *     overstap zegt de oude op.
 * <li>De widget las {@code cache}, {@code syncError}, {@code syncOffline} en {@code outboxNote*}; hier komt dat uit de
 *     gegevenslaag (LegacyTasks.widget). {@code pendingRemind} (herinneringen van net afgevinkte taken) wordt niet meer
 *     geschreven, wel opgeruimd; nieuw is {@code pendingShown}: de lijst zoals de widget hem toonde bij de laatste
 *     tik, zodat een afgevinkte rij op zijn plek blijft staan terwijl de gegevenslaag de taak al weg heeft, en
 *     {@code pendingLine}: de melding die er toen boven stond, zodat ook die niet verandert.
 * <li>Een tik in de widget opende de web-app op {@code /?app=android&task=<id>} of {@code &list=<naam>} (StartUrl, niet meegekomen; na de overstap leest OpenRequests het nog); hier
 *     opent hij de app zelf met de extra's {@code tick.open.task} en {@code tick.open.list} (Launch, Notices).
 * </ul>
 */
final class LegacyInvariants {
    /** De naam van het SharedPreferences-bestand van Prefs (en van de login in :core). */
    static final String PREFS = "tick";
    /** Sleutels in dat bestand die bij het toestel horen en blijven als het account vergeten wordt. */
    static final String[] KEPT = {"arrivals", "roadOn"};
    /** Sleutels in dat bestand die bij het account horen en dan weggaan. */
    static final String[] WIPED = {
        "locFired", "locSynced", "locRearm", "geoSig", "geoIds", "condInitial", "roadMode", "roadModeAt", "roadRadii",
        "geoLog", "netOutside", "geoFullAt", "deviceStatus", "deviceStatusAt",
    };
    /** Request-codes van de PendingIntents: geofences, rijden en fietsen, de wekker van condall, de proefmelding. */
    static final int GEOFENCES = 4, ACTIVITY = 5, CONDALL = 7, PLACECHECK = 0x71C4;

    /**
     * De widget. Request-codes: zijn verversalarm, de knop Verversen, en per widget (plus het widget-id) de plus en
     * de titel. Het alarm en de knop zijn broadcasts naar TaskWidgetProvider en delen de nummers 3 en 4 dus niet met
     * GEOFENCES hierboven (een PendingIntent is per doel).
     */
    static final int WIDGET_REFRESH = 3, WIDGET_MANUAL = 4, WIDGET_ADD = 1000, WIDGET_HEADER = 2000;
    /** Sleutels van de widget en snel toevoegen die bij het toestel horen; {@code %d} is het widget-id. */
    static final String[] WIDGET_KEPT = {"widget_%d_view", "widget_%d_list", "widget_%d_font", "widget_%d_spacing", "widget_%d_mode", "quickKeepOpen"};
    /** Sleutels van de widget en snel toevoegen die bij het account horen en weggaan als dat vergeten wordt. */
    static final String[] WIDGET_WIPED = {"pending", "pendingShown", "pendingLine", "quickDraft", "voiceKept", "agenda", "lastSync"};
    /**
     * Wat alleen de app van voor de overstap van het account bewaarde, en nextLeft en nextLogin: wat deze app
     * daarover weet (core/takeover; nextLogin: met welke sleutel van de oude app hier nog wordt ingelogd). Gaat weg als het account vergeten wordt, zodat een volgende login niets van een ander overneemt.
     * Niet erbij: farewell (een afscheid dat de server nog moet horen) en nextSince (van het toestel).
     */
    static final String[] OLD_WIPED = {
        "cache", "outbox", "ticked", "outboxNote", "outboxNoteAt", "widgetLists", "widgetListsAt", "syncError", "syncOffline",
        "logoutSecret", "nextLeft", "nextLogin",
    };
    /** Van alles wat bij het account hoort in dat bestand: wat alleen deze app kent (Prefs.wipeOwnData). */
    static final String[] OWN_WIPED = {
        "pendingShown", "voiceKept", "phoneCalsOffSent", "phoneCalsOwn", "phoneCalsLinks", "phoneCalsLogin", "nextLogin",
    };
    /** De ids van de snelkoppelingen onder het app-icoon. */
    static final String[] SHORTCUTS = {"quick_add", "phone_settings"};

    /**
     * Agenda's van deze telefoon, inspreken, de updatecheck en de koppellink (mijlpaal 4C). Sleutels in het bestand
     * tick: van het account (gaan weg als het vergeten wordt) en van het toestel (blijven).
     */
    static final String[] PHONE_WIPED = {"phoneCals", "phoneCalsDirty", "phoneCalsSent", "phoneCalsError", "phoneCalsOffSent",
        "phoneCalsOwn", "phoneCalsLinks", "phoneCalsLogin"};
    static final String[] PHONE_KEPT = {"updateCheckedAt", "updateNotified", "pairNonce", "pairNonceAt"};
    /** Het kanaal van de updatemelding, en haar meldings-id (ook de request-code van haar PendingIntent). */
    static final String UPDATE_CHANNEL = "updates";
    static final int UPDATE_NOTIFICATION = 0x7ac0;
    /**
     * Vraagcodes voor toestemmingen in de oude app: de microfoon in snel toevoegen (VoiceAdd.REQ_MIC, naast
     * QuickAddActivity.REQ_LOCATION = 1) en de agenda in "Tick op deze telefoon" (PhoneCalView.REQ, naast 1, 2 en 3 van
     * MainActivity). Het systeem bewaart ze niet; ze staan hier omdat twee vragen in hetzelfde scherm nooit dezelfde
     * code mogen krijgen.
     */
    static final int REQ_MIC = 2, REQ_CALENDAR = 4;
    /** De koppellink: schema en host van het intent-filter dat de overstap aan .PairActivity teruggeeft. */
    static final String PAIR_SCHEME = "tick", PAIR_HOST = "pair";

    private LegacyInvariants() {}
}
