package nl.detussenpartij.tick;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;

import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

import nl.detussenpartij.tick.core.account.SessionMark;
import nl.detussenpartij.tick.core.design.Tell;
import nl.detussenpartij.tick.core.tasklist.TaskTimes;
import nl.detussenpartij.tick.logic.TextCut;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.UUID;

public class QuickAddActivity extends ComponentActivity {
    /** Weergave van de widget waar de + op zat: een lijstnaam, WidgetFilter.TODAY of leeg. */
    static final String EXTRA_VIEW = "view";
    /** De langste lijstnaam die de server aanneemt (MAX_LIST in src/index.ts). */
    private static final int MAX_LIST = 100;

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault());
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern(TaskTimes.Companion.shortDay(Locale.getDefault()), Locale.getDefault());

    private EditText title;
    private EditText notes;
    private TextView send;
    private TextView status;
    private TextView placeEnter, placeExit, moreToggle, remindText;
    private View placeRow, more, remindRow, remindClear, draftRow;
    /** De tijdlijn onder "Meer opties" (quick_step), in de volgorde van de invoerkaart op het web. */
    private Step stepWhen, stepRepeat, stepPlace, stepList, stepNotes, stepFiles;

    /**
     * Eén stap van de tijdlijn: rondje met icoon (blauw als er iets gekozen is), een zin met de waarde vet en in kleur,
     * een kruisje om te wissen en eronder de keuzes van de stap (body).
     */
    private final class Step {
        final View root;
        final ImageView icon;
        final TextView text;
        final View clear, lineTop, lineBottom;
        final ViewGroup body;

        Step(int id, int iconRes) {
            root = findViewById(id);
            icon = root.findViewById(R.id.step_icon);
            text = root.findViewById(R.id.step_text);
            clear = root.findViewById(R.id.step_clear);
            body = root.findViewById(R.id.step_body);
            lineTop = root.findViewById(R.id.step_line_top);
            lineBottom = root.findViewById(R.id.step_line_bottom);
            icon.setImageResource(iconRes);
        }

        /** De zin: vaste woorden (lead) en de gekozen waarde, vet in de accentkleur of in valueColor. */
        void show(boolean on, String lead, String value, Integer valueColor) {
            icon.setSelected(on);
            SpannableStringBuilder s = new SpannableStringBuilder(lead);
            if (value != null && !value.isEmpty()) {
                if (s.length() > 0) s.append(' ');
                int start = s.length();
                s.append(value);
                s.setSpan(new StyleSpan(Typeface.BOLD), start, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                s.setSpan(new ForegroundColorSpan(valueColor != null ? valueColor : getColor(R.color.accent)),
                        start, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            text.setText(s);
            clear.setVisibility(on ? View.VISIBLE : View.GONE);
        }

        /** Een keuze-onderdeel uit step_bodies onder deze stap zetten. */
        void put(View child) {
            ((ViewGroup) child.getParent()).removeView(child);
            body.addView(child);
        }

        void open(boolean open) {
            body.setVisibility(open ? View.VISIBLE : View.GONE);
        }

        boolean isOpen() {
            return body.getVisibility() == View.VISIBLE;
        }
    }

    /** Waar de popup mee begint (en na "nog een" weer op terugvalt). */
    private boolean fromToday;
    /** De lijst van de widget waarop je tikte (of Inbox): een concept houdt alleen een zelf gekozen andere lijst. */
    private String openedList;
    private LocalDateTime remindAt;
    /** Je koos of wiste de herinnering zelf; anders is het de beginwaarde (van de widget Vandaag). */
    private boolean remindChanged;
    /** Na toevoegen dicht: niets als concept bewaren. */
    private boolean finished;
    /** Via "Delen": geen concept terugzetten of overschrijven (de tekst staat nog in de andere app). */
    private boolean draftsOn = true;
    private QuickAddPlan.Repeat repeat = QuickAddPlan.Repeat.NONE;
    /** De lijst voor de nieuwe taak; Inbox stuurt de app niet mee (dan kiest de server Inbox). */
    private String list = WidgetFilter.INBOX;
    /** Lijstnamen voor de kiezer: eerst uit de widgetcache, daarna aangevuld met /api/lists (ook lege en gedeelde). */
    private final TreeSet<String> lists = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    /** De plek voor de nieuwe taak (of null), en of hij bij vertrek meldt in plaats van bij aankomst. */
    private QuickAddPlan.Place place;
    private boolean placeOnExit;
    /** Favoriete plekken uit /api/places; leeg tot ze binnen zijn (of offline). */
    private List<JSONObject> favorites = Collections.emptyList();
    private static final int REQ_LOCATION = 1;
    /** Het weekrooster van "Herinner me…", zolang het open staat. */
    private QuickAgenda agenda;
    /** Het toetsenbord staat open; en of het terug moet komen zodra het rooster dicht is. */
    private boolean keyboard, keyboardBack;
    /** De toevoeging van deze popup die nu bewaard wordt, of null: tot die klaar is, doet een tweede tik op Opslaan niets. */
    private Adding adding;

    /**
     * Een toevoeging die op de achtergrond bewaard wordt. Hij overleeft de popup: die kan intussen dichtgaan of opnieuw
     * gemaakt worden (donker thema, andere taal), en dan mag een taak die al bewaard is niet nog eens als concept of als
     * niet-verstuurde tekst terugkomen. Alleen op de hoofdthread.
     */
    private static final class Adding {
        final String key = UUID.randomUUID().toString();
        final String text;
        /** Wat er in de popup stond bij de tik op Opslaan. */
        final QuickAddPlan.Draft sent;
        final boolean draftsOn;
        /** De popup die de uitkomst toont; null als hij weg is. */
        QuickAddActivity popup;
        /** De uitkomst, of null zolang hij bezig is. */
        Boolean kept;

        Adding(String text, QuickAddPlan.Draft sent, boolean draftsOn, QuickAddActivity popup) {
            this.text = text;
            this.sent = sent;
            this.draftsOn = draftsOn;
            this.popup = popup;
        }
    }

    /** De laatste toevoeging, voor een popup die opnieuw gemaakt wordt terwijl zij loopt (STATE_ADDING). */
    private static Adding lastAdding;

    /** Wat een popup die opnieuw gemaakt wordt meekrijgt: alles wat erin staat, dus ook keuzes zonder titel. */
    private static final String STATE_DRAFT = "quick.draft", STATE_DRAFTS_ON = "quick.draftsOn", STATE_MORE = "quick.more",
            STATE_ADDING = "quick.adding", STATE_OWNER = "quick.owner", STATE_AGENDA = "quick.agenda";
    /**
     * De login waarvoor deze popup openging (SessionMark). Alles wat hij ophaalt, bewaart of toevoegt is daarvoor: logt
     * intussen een ander in, dan komt wat hier getypt is niet bij dat account terecht.
     */
    private SessionMark mark = SessionMark.NOBODY;
    /**
     * De open taken van de gegevenslaag (een JSON-array als tekst), voor de lijstnamen en de recente plekken. De
     * oude app las daarvoor de cache uit Prefs; hier leest loadLists hem op de achtergrond (de database), dus tot die
     * klaar is, is hij leeg.
     */
    private volatile String cache = "[]";

    /**
     * De haak voor taken inspreken (de testfunctie voicetasks, VoiceAdd). Een venster is deze popup, of de app zelf
     * (VoiceInApp: de microfoon in de balk "Nieuwe taak" en in de invoerkaart). Zonder haak (de Play-app) is er nergens
     * een microfoonknop.
     */
    interface Voice {
        /**
         * Het venster opent. button is de microfoonknop van de popup (verborgen): toon hem als inspreken hier kan en regel
         * zelf wat een tik doet; null als het venster zijn knoppen zelf regelt (start). host is wat het venster biedt.
         */
        void attach(Activity window, View button, VoiceHost host);

        /** Tik op een microfoon van het venster zelf. */
        void start(Activity window);

        /** Het venster staat vooraan: laten zien wat er nog ligt (een opname of ingesproken taken van een eerdere keer). */
        default void resume(Activity window) {}

        /** Het venster gaat naar de achtergrond: een lopende opname stoppen en bewaren. */
        void pause(Activity window);

        /** Het antwoord op een toestemmingsvraag in het venster; true als die vraag van inspreken was. */
        boolean onPermission(Activity window, int code, int[] results);

        /** Het antwoord op VoiceHost.askMicrophone. */
        void onMicrophone(Activity window, boolean granted);

        /** Het venster is weg: zijn dialogen sluiten. Wat ingesproken is, blijft bewaard. */
        void release(Activity window);
    }

    /** Wat een venster inspreken biedt. */
    interface VoiceHost {
        /** Een regel onder het invoerveld, of een korte melding; error: in het rood. */
        void status(String text, boolean error);

        /** De lijst waar ingesproken taken zonder eigen lijst komen. */
        String fallbackList();

        /** Er zijn taken toegevoegd; text zegt het ("3 toegevoegd"). De popup sluit, of blijft open voor nog een. */
        void added(String text);

        /** Vraagt zelf om de microfoon (antwoord via Voice.onMicrophone); false: VoiceAdd vraagt het via het venster. */
        default boolean askMicrophone() {
            return false;
        }

        /** Hoe de dialogen eruitzien; null: zoals de app ingesteld staat (VoiceLook.of). */
        default VoiceLook look() {
            return null;
        }

        /** De server zegt dat inspreken uit staat. */
        default void off() {}
    }

    /** Zie Voice. null: geen inspreken (zo levert deze stap de popup op). */
    static volatile Voice voice;

    /**
     * De haak voor foto's en bestanden (de functie attachments zet hem neer): dezelfde lijst en kiezers als in de
     * invoerkaart van de app. Zonder haak, of op een Tick zonder bijlagen, is de stap er niet.
     */
    public interface Files {
        /** Tekent de lijst in slot, met before (null: niets) er al in; changed na elke verandering. */
        Picked open(QuickAddActivity popup, ViewGroup slot, String before, Runnable changed);

        /** De taak staat in de gegevenslaag, met wat er gekozen was: dat gaat er nu heen, voor de login van de popup. */
        void send(android.content.Context app, SessionMark who, String taskId);

        /** Het concept is weggegooid. */
        void drop(android.content.Context app, String picked);
    }

    /** Wat er in deze popup gekozen is. */
    public interface Picked {
        /** Als tekst voor het concept; null zonder. */
        String get();

        void set(String json);

        int count();

        /** "Foto of bestand toevoegen": vraagt waar het vandaan komt. */
        void choose();
    }

    /** Zie Files. */
    public static volatile Files files;
    /** De lijst van deze popup; null tot "Meer opties" open is geweest. */
    private Picked picked;
    /** Wat er teruggezet is voor de lijst er was. */
    private String pickedBefore;
    /** Deze Tick bewaart bijlagen en de functie staat aan (loadLists zoekt het uit). */
    private boolean filesOn;

    /** The language chosen in the app (Settings, Display); before Android 13 the app sets it itself. */
    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(nl.detussenpartij.tick.core.design.AppLocale.INSTANCE.wrapWaiting(base));
    }

    /** Een tekst uit de intent, of null; ook als een andere app er iets in stopte dat hier niet te lezen is. */
    private CharSequence extra(String name) {
        try {
            return getIntent().getCharSequenceExtra(name);
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        mark = LegacyTasks.mark(this);
        // Wat bewaard werd voor iemand die hier niet meer is, telt niet.
        final Bundle state = mine(saved) ? saved : null;
        setContentView(R.layout.quick_add);

        View scrim = findViewById(R.id.scrim);
        View sheet = findViewById(R.id.sheet);
        title = findViewById(R.id.title);
        notes = findViewById(R.id.notes);
        title.setFilters(new InputFilter[] {atMost(SharedText.SERVER_TITLE)});
        notes.setFilters(new InputFilter[] {atMost(SharedText.SERVER_DESCRIPTION)});
        send = findViewById(R.id.send);
        status = findViewById(R.id.status);
        placeEnter = findViewById(R.id.place_enter);
        placeExit = findViewById(R.id.place_exit);
        placeRow = findViewById(R.id.place_row);
        more = findViewById(R.id.more);
        moreToggle = findViewById(R.id.more_toggle);
        remindRow = findViewById(R.id.remind_row);
        remindText = findViewById(R.id.remind_text);
        remindClear = findViewById(R.id.remind_clear);
        draftRow = findViewById(R.id.draft_row);
        CheckBox keepOpen = findViewById(R.id.keep_open);

        // De tijdlijn: stappen met hun keuzes eronder; de lijn begint bij de eerste en stopt bij de laatste stap.
        stepWhen = new Step(R.id.step_when, R.drawable.ic_bell);
        stepRepeat = new Step(R.id.step_repeat, R.drawable.ic_repeat);
        stepPlace = new Step(R.id.step_place, R.drawable.ic_place);
        stepList = new Step(R.id.step_list, R.drawable.ic_folder);
        stepNotes = new Step(R.id.step_notes, R.drawable.ic_notes);
        stepWhen.lineTop.setVisibility(View.INVISIBLE);
        stepFiles = new Step(R.id.step_files, R.drawable.ic_clip);
        stepNotes.lineBottom.setVisibility(View.INVISIBLE);
        stepFiles.lineBottom.setVisibility(View.INVISIBLE);
        stepPlace.put(placeRow);
        stepNotes.put(notes);

        // De app tekent tot onder de systeembalken (edge-to-edge): het paneel schuift zelf boven het toetsenbord.
        // Op zijn kant staan de knoppen van de telefoon of de camera ernaast, en komt het paneel tot de klok.
        int padLeft = sheet.getPaddingLeft(), padTop = sheet.getPaddingTop(), padRight = sheet.getPaddingRight(), padBottom = sheet.getPaddingBottom();
        scrim.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets in = insets.getInsets(WindowInsets.Type.ime() | WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            keyboard = insets.isVisible(WindowInsets.Type.ime());
            scrim.setPadding(0, in.top, 0, 0);
            // Een lage telefoon met het toetsenbord open: minder rand, anders past het titelveld er niet heel in.
            int rim = keyboard && getResources().getConfiguration().screenHeightDp < 480 ? Math.round(4 * getResources().getDisplayMetrics().density) : 0;
            sheet.setPadding(padLeft + in.left, rim > 0 ? rim : padTop, padRight + in.right, (rim > 0 ? rim : padBottom) + in.bottom);
            return WindowInsets.CONSUMED;
        });
        scrim.setOnClickListener(v -> finishAndRemoveTask());

        // Het deelmenu staat open voor elke app: wat niet te lezen is, of geen lijstnaam kan zijn, telt niet.
        CharSequence givenView = extra(EXTRA_VIEW);
        String view = givenView == null || givenView.toString().trim().length() > MAX_LIST ? null : givenView.toString();
        // Vanuit Vandaag: anders zou de nieuwe taak niet in die widget staan.
        fromToday = WidgetFilter.TODAY.equals(view);
        if (!fromToday && view != null && !view.isEmpty()) list = WidgetFilter.normName(view);
        openedList = list;
        lists.add(WidgetFilter.INBOX);
        lists.add(list);
        // De namen uit de taken en van de server zet loadLists er zo bij (de gegevenslaag leest de database).
        loadLists();
        loadFavorites();
        loadAgenda();
        resetWhen();

        // Delen vanuit een andere app: paginatitel (onderwerp) als titel, de link in de omschrijving (SharedText).
        // Sommige apps sturen opgemaakte tekst (CharSequence): getStringExtra zou dan null geven.
        CharSequence sharedText = extra(Intent.EXTRA_TEXT);
        CharSequence sharedSubject = extra(Intent.EXTRA_SUBJECT);
        String shared = sharedText == null ? null : sharedText.toString();
        SharedText fromShare = SharedText.of(sharedSubject == null ? null : sharedSubject.toString(), shared);
        if (fromShare != null) {
            title.setText(fromShare.title);
            // De stap Omschrijving toont de eerste regel (de link); tik erop om alles te zien.
            if (!fromShare.description.isEmpty()) notes.setText(fromShare.description);
        }
        draftsOn = shared == null && fromShare == null;
        // Eén regel voor de toets Versturen op het toetsenbord, maar lange titels lopen door over meer regels.
        title.setHorizontallyScrolling(false);
        title.setMaxLines(4);
        title.setOnEditorActionListener((v, action, e) -> {
            if (action != EditorInfo.IME_ACTION_SEND) return false;
            submit();
            return true;
        });
        title.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { refreshSend(); }
        });
        send.setOnClickListener(v -> submit());
        setUpVoice(); // voicetasks

        placeEnter.setOnClickListener(v -> { placeOnExit = false; refreshPlace(); });
        placeExit.setOnClickListener(v -> { placeOnExit = true; refreshPlace(); });

        // Tik op de zin van een stap: de kiezer (Herinner me: meteen het rooster, Q-59) of de omschrijving open of dicht.
        stepWhen.text.setOnClickListener(v -> pickInAgenda());
        stepWhen.clear.setOnClickListener(v -> {
            remindAt = null;
            remindChanged = true;
            refreshWhen();
        });
        stepRepeat.text.setOnClickListener(v -> pickRepeat());
        stepRepeat.clear.setOnClickListener(v -> {
            repeat = QuickAddPlan.Repeat.NONE;
            refreshRepeat();
        });
        stepPlace.text.setOnClickListener(v -> pickPlace());
        stepPlace.clear.setOnClickListener(v -> setPlace(null, false));
        stepList.text.setOnClickListener(v -> pickList());
        stepList.clear.setOnClickListener(v -> {
            list = openedList;
            refreshList();
        });
        stepNotes.text.setOnClickListener(v -> {
            boolean show = !stepNotes.isOpen();
            stepNotes.open(show);
            (show ? notes : title).requestFocus();
        });
        stepNotes.clear.setOnClickListener(v -> {
            notes.setText("");
            stepNotes.open(false);
            title.requestFocus();
        });
        stepFiles.text.setOnClickListener(v -> {
            if (picked != null) picked.choose();
        });
        notes.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) { refreshNotes(); }
        });
        keepOpen.setChecked(Prefs.quickKeepOpen(this));
        keepOpen.setOnCheckedChangeListener((b, on) -> Prefs.setQuickKeepOpen(this, on));
        moreToggle.setOnClickListener(v -> setMore(more.getVisibility() != View.VISIBLE));
        // De herinneringsregel: tik om te wijzigen (het rooster); zonder herinnering (vanuit Vandaag) zet tikken de
        // beginwaarde terug.
        remindText.setOnClickListener(v -> {
            if (remindAt != null) pickInAgenda();
            else resetWhen();
        });
        remindClear.setOnClickListener(v -> {
            remindAt = null;
            remindChanged = true;
            refreshWhen();
        });
        draftRow.findViewById(R.id.draft_discard).setOnClickListener(v -> discardDraft());

        // Per ongeluk gesloten? Dan staat het concept er weer (niet bij "Delen": dan begint hij met de gedeelde tekst).
        // Opnieuw gemaakt (donker thema, andere taal, opgeruimd proces): dan staat er weer precies wat er stond.
        QuickAddPlan.Draft before = state == null ? null : QuickAddPlan.Draft.fromJson(state.getString(STATE_DRAFT));
        if (before != null) {
            draftsOn = state.getBoolean(STATE_DRAFTS_ON, draftsOn);
            restore(before, state.getBoolean(STATE_MORE));
        } else {
            QuickAddPlan.Draft draft = draftsOn ? QuickAddPlan.Draft.fromJson(Prefs.quickDraft(this)) : null;
            if (draft != null && (draft.expired(System.currentTimeMillis()) || !draft.worthKeeping())) {
                keepDraft(null);
                draft = null;
            }
            if (draft != null) applyDraft(draft, state == null);
        }
        // Het rooster stond open: dan staat het er weer, op dezelfde plek.
        Bundle grid = state == null ? null : state.getBundle(STATE_AGENDA);
        if (grid != null && Features.on(this, Features.AGENDAPICK)) showAgenda(grid);

        refreshList();
        refreshRepeat();
        refreshPlace();
        refreshNotes();
        refreshSend();
        title.requestFocus();
        title.setSelection(title.length());
        // Ook via "Delen" vanuit een andere app: Tick staat nu op de voorgrond, dus de widgets mogen meteen bijgewerkt
        // worden (de oude app deed dit ook in MainActivity.setUp).
        TaskWidgetProvider.updateAll(this);

        // De vorige popup was deze taak nog aan het bewaren: deze neemt het wachten over.
        Adding busy = lastAdding;
        if (state != null && busy != null && busy.key.equals(state.getString(STATE_ADDING))) {
            adding = busy;
            busy.popup = this;
            if (busy.kept != null) finishAdding();
        }
    }

    /** Herinnering zoals de popup begint: vanuit de widget Vandaag het eerstvolgende hele uur, anders geen. */
    private void resetWhen() {
        remindAt = QuickAddPlan.startReminder(fromToday, LocalDateTime.now());
        remindChanged = false;
        refreshWhen();
    }

    /**
     * De herinnering in woorden onder de titel, zodat een melding nooit verrast (vanuit Vandaag staat er al een). Zonder
     * herinnering alleen vanuit Vandaag: dan zegt de regel dat de taak niet in die widget komt.
     */
    private void refreshRemindLine() {
        // Met Meer opties open staat de herinnering al in de tijdlijn (stap Herinner me).
        boolean moreOpen = more.getVisibility() == View.VISIBLE;
        remindRow.setVisibility(!moreOpen && (remindAt != null || fromToday) ? View.VISIBLE : View.GONE);
        remindClear.setVisibility(remindAt != null ? View.VISIBLE : View.GONE);
        if (remindAt == null) {
            remindText.setText(R.string.nat_quick_remind_none_today);
            remindText.setTextColor(getColor(R.color.widget_muted));
            return;
        }
        String time = TIME.format(remindAt);
        switch (QuickAddPlan.day(LocalDateTime.now(), remindAt)) {
            case TODAY: remindText.setText(getString(R.string.nat_quick_remind_today, time)); break;
            case TOMORROW: remindText.setText(getString(R.string.nat_quick_remind_tomorrow, time)); break;
            default: remindText.setText(getString(R.string.nat_quick_remind_on, DAY.format(remindAt), time));
        }
        remindText.setTextColor(getColor(R.color.widget_text));
    }

    /** "Meer opties" open of dicht. Open: alle stappen onder elkaar (Herinner me opent met een tik meteen het rooster). */
    private void setMore(boolean open) {
        more.setVisibility(open ? View.VISIBLE : View.GONE);
        if (open) openFiles();
        refreshRemindLine();
        refreshMoreToggle();
    }

    /** Dichtgeklapt maar met een plek, ritme, andere lijst of omschrijving: dan is de knop blauw, zodat je ziet dat er iets staat. */
    private void refreshMoreToggle() {
        boolean open = more.getVisibility() == View.VISIBLE;
        boolean extras = repeat != QuickAddPlan.Repeat.NONE || place != null || !list.equalsIgnoreCase(openedList)
                || !notes.getText().toString().trim().isEmpty() || pickedNow() != null;
        moreToggle.setText(open ? R.string.nat_quick_less : R.string.nat_quick_more);
        moreToggle.setSelected(!open && extras);
    }

    /**
     * De lijst met foto's en bestanden maken zodra "Meer opties" open is: de popup zelf gaat zo even snel open als
     * zonder. Wat het concept had staat er dan in.
     */
    private void openFiles() {
        Files f = files;
        if (f == null || !filesOn || picked != null) return;
        stepFiles.root.setVisibility(View.VISIBLE);
        stepNotes.lineBottom.setVisibility(View.VISIBLE);
        stepFiles.open(true);
        // Meteen met wat er al was: het antwoord van een kiezer die nog openstond kan er direct bij komen.
        picked = f.open(this, stepFiles.body, pickedBefore, this::refreshFiles);
        pickedBefore = null;
        refreshFiles();
    }

    /** Wat er gekozen is, ook als de lijst er nog niet staat. */
    private String pickedNow() {
        return picked == null ? pickedBefore : picked.get();
    }

    private void setPicked(String json) {
        if (picked == null) pickedBefore = json;
        else picked.set(json);
    }

    /** De stap "Foto of bestand": met iets gekozen "Bijlagen" en hoeveel; weghalen kan per stuk in de lijst. */
    private void refreshFiles() {
        int n = picked == null ? 0 : picked.count();
        stepFiles.show(n > 0, n > 0 ? "" : getString(R.string.add_attach), n > 0 ? getString(R.string.att_title) + " · " + n : null, null);
        stepFiles.clear.setVisibility(View.GONE);
        refreshMoreToggle();
    }

    /** Een concept terugzetten. Lijst en herinnering alleen als je die zelf koos (zie QuickAddPlan.Draft). */
    private void applyDraft(QuickAddPlan.Draft d, boolean announce) {
        LocalDateTime now = LocalDateTime.now();
        fill(d, d.listFor(openedList), d.remindFor(QuickAddPlan.startReminder(fromToday, now), now), d.keepsReminder(now));
        setMore(d.usesExtras());
        draftRow.setVisibility(announce ? View.VISIBLE : View.GONE);
        refreshWhen();
    }

    /** De popup is opnieuw gemaakt: hij gaat verder zoals hij was, dus ook met de lijst en herinnering van daarnet. */
    private void restore(QuickAddPlan.Draft d, boolean moreOpen) {
        fill(d, d.list == null ? openedList : d.list, d.remindAt, d.remindChanged);
        setMore(moreOpen);
        refreshWhen();
    }

    private void fill(QuickAddPlan.Draft d, String inList, LocalDateTime at, boolean chosen) {
        title.setText(d.title);
        notes.setText(d.notes);
        stepNotes.open(!d.notes.trim().isEmpty());
        list = inList;
        lists.add(list);
        remindAt = at;
        remindChanged = chosen;
        repeat = d.repeat;
        place = d.place;
        placeOnExit = d.placeOnExit;
        setPicked(d.files);
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString(STATE_OWNER, mark.getOwner());
        if (agenda != null && agenda.isShowing()) state.putBundle(STATE_AGENDA, agenda.onSaveInstanceState());
        try {
            state.putString(STATE_DRAFT, currentDraft().toJson().toString());
        } catch (Exception ignored) {
            // Niet op te schrijven: dan geldt het concept.
        }
        state.putBoolean(STATE_DRAFTS_ON, draftsOn);
        state.putBoolean(STATE_MORE, more.getVisibility() == View.VISIBLE);
        if (adding != null) state.putString(STATE_ADDING, adding.key);
    }

    /** Weggooien: het concept wissen en opnieuw beginnen zoals de popup opende. */
    private void discardDraft() {
        keepDraft(null);
        String thrown = pickedNow();
        if (thrown != null && files != null) files.drop(getApplicationContext(), thrown);
        setPicked(null);
        title.setText("");
        notes.setText("");
        stepNotes.open(false);
        list = openedList;
        repeat = QuickAddPlan.Repeat.NONE;
        place = null;
        placeOnExit = false;
        draftRow.setVisibility(View.GONE);
        status.setVisibility(View.GONE);
        refreshList();
        refreshPlace();
        resetWhen();
        setMore(false);
        title.requestFocus();
    }

    /** Wat er nu in de popup staat, als concept voor de volgende keer. */
    private QuickAddPlan.Draft currentDraft() {
        QuickAddPlan.Draft d = new QuickAddPlan.Draft();
        d.title = title.getText().toString();
        d.notes = notes.getText().toString();
        d.list = list;
        d.listChanged = !list.equalsIgnoreCase(openedList);
        d.remindAt = remindAt;
        d.remindChanged = remindChanged;
        d.repeat = repeat;
        d.place = place;
        d.placeOnExit = placeOnExit;
        d.files = pickedNow();
        d.savedAt = System.currentTimeMillis();
        return d;
    }

    /** Bewaart het concept (null: weg ermee) voor de login van deze popup; is die voorbij, dan gebeurt er niets. */
    private void keepDraft(String json) {
        SessionMark.runOn(mark, () -> Prefs.setQuickDraft(this, json));
    }

    /**
     * Weer in beeld. Logde dezelfde persoon intussen opnieuw in, dan gaat de popup daarvoor verder; is er een ander
     * ingelogd (of is er uitgelogd), dan sluit hij: wat er staat is van het vorige account.
     */
    @Override
    protected void onStart() {
        super.onStart();
        if (mark == SessionMark.NOBODY) return;
        SessionMark now = LegacyTasks.again(this, mark);
        if (now.getLive() || (now.getKeeps() && LegacyTasks.mark(this) == SessionMark.NOBODY)) mark = now;
        else finishAndRemoveTask();
    }

    /** Na draaien of een opgeruimd proces zet Android de velden terug: alleen voor wie ze invulde. */
    @Override
    protected void onRestoreInstanceState(Bundle state) {
        if (mine(state)) super.onRestoreInstanceState(state);
    }

    private boolean mine(Bundle state) {
        return state != null && mark.getOwner().equals(state.getString(STATE_OWNER));
    }

    /** Het rooster is dicht: verder typen, als het toetsenbord er daarvoor ook was. Op Android 12 komt het pas na een tik in het veld. */
    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || !keyboardBack || (agenda != null && agenda.isShowing())) return;
        keyboardBack = false;
        View field = notes.isFocused() ? notes : title;
        field.requestFocus();
        // Een moment later: nu weet het toetsenbord nog niet dat dit venster weer vooraan staat, en dan komt het niet.
        field.post(() -> getSystemService(InputMethodManager.class).showSoftInput(field, InputMethodManager.SHOW_IMPLICIT));
    }

    @Override
    protected void onResume() {
        super.onResume();
        Voice v = voice;
        if (v != null) v.resume(this); // voicetasks
    }

    /** Dicht zonder toevoegen (terug, naast het paneel getikt, andere app): bewaren; met een lege titel weg ermee. */
    @Override
    protected void onPause() {
        super.onPause();
        Voice v = voice;
        if (v != null) v.pause(this); // voicetasks
        if (finished || !draftsOn) return;
        keepDraft(this, mark, currentDraft());
    }

    /** Als hierboven, ook als de popup al weg is: mark is de login waarvoor hij openging. */
    private static void keepDraft(android.content.Context c, SessionMark mark, QuickAddPlan.Draft d) {
        try {
            final String json = d.worthKeeping() ? d.toJson().toString() : null;
            SessionMark.runOn(mark, () -> Prefs.setQuickDraft(c, json));
        } catch (Exception ignored) {
            // Een concept is een gemak; lukt het niet, dan gewoon niet.
        }
    }

    private void refreshWhen() {
        LocalDateTime now = LocalDateTime.now();
        // De stap zegt de herinnering in woorden: "Herinner me morgen 09:00".
        stepWhen.show(remindAt != null, getString(remindAt != null ? R.string.add_when_set : R.string.add_when),
                remindAt != null ? whenValue(now) : null, null);
        refreshRepeat(); // wekelijks en maandelijks noemen de dag van de herinnering
        refreshRemindLine();
    }

    /** De herinnering kort: "vandaag 15:00", "morgen 09:00" of "do 3 dec 09:00". */
    private String whenValue(LocalDateTime now) {
        String time = TIME.format(remindAt);
        switch (QuickAddPlan.day(now, remindAt)) {
            case TODAY: return getString(R.string.nat_quick_value_today, time);
            case TOMORROW: return getString(R.string.nat_quick_value_tomorrow, time);
            default: return DAY.format(remindAt) + " " + time;
        }
    }

    private DayOfWeek firstDayOfWeek() {
        return WeekFields.of(Locale.getDefault()).getFirstDayOfWeek();
    }

    /** Eerst de datum, dan de tijd. Standaard: morgen 09:00 (of de eerder gekozen waarde). */
    private void pickDateTime() {
        LocalDateTime start = remindAt != null ? remindAt : QuickAddPlan.tomorrow(LocalDateTime.now());
        DatePickerDialog d = new DatePickerDialog(this, (dv, y, m, day) ->
                new TimePickerDialog(this, (tv, h, min) -> {
                    remindAt = LocalDateTime.of(y, m + 1, day, h, min);
                    remindChanged = true;
                    refreshWhen();
                }, start.getHour(), start.getMinute(), DateFormat.is24HourFormat(this)).show(),
                start.getYear(), start.getMonthValue() - 1, start.getDayOfMonth());
        d.getDatePicker().setFirstDayOfWeek(firstDayOfWeek().getValue() % 7 + 1); // Calendar: zondag = 1
        d.show();
    }

    /** De dag waar een ritme op begint: die van de herinnering, of vandaag. */
    private LocalDate repeatStart() {
        return remindAt != null ? remindAt.toLocalDate() : LocalDate.now();
    }

    private String repeatLabel(QuickAddPlan.Repeat r) {
        LocalDate d = repeatStart();
        String day = d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.getDefault());
        switch (r) {
            case DAILY: return getString(R.string.rep_daily_one);
            case WEEKLY: return getString(R.string.nat_quick_repeat_weekly, day);
            case BIWEEKLY: return getString(R.string.nat_quick_repeat_biweekly, day);
            case MONTHLY: return getString(R.string.nat_quick_repeat_monthly, d.getDayOfMonth());
            case YEARLY: return getString(R.string.nat_quick_repeat_yearly,
                    d.format(DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())));
            default: return getString(R.string.nat_quick_repeat_none);
        }
    }

    private void pickRepeat() {
        QuickAddPlan.Repeat[] all = QuickAddPlan.Repeat.values();
        String[] labels = new String[all.length];
        for (int i = 0; i < all.length; i++) labels[i] = repeatLabel(all[i]);
        new AlertDialog.Builder(this)
                .setTitle(R.string.add_repeat)
                .setSingleChoiceItems(labels, repeat.ordinal(), (dlg, i) -> {
                    repeat = all[i];
                    refreshRepeat();
                    dlg.dismiss();
                })
                .show();
    }

    private void refreshRepeat() {
        boolean on = repeat != QuickAddPlan.Repeat.NONE;
        stepRepeat.show(on, on ? "" : getString(R.string.add_repeat), on ? repeatLabel(repeat) : null, null);
        refreshMoreToggle();
    }

    /** De stap Omschrijving: de eerste regel als waarde. */
    private void refreshNotes() {
        String text = notes.getText().toString().trim();
        boolean on = !text.isEmpty();
        stepNotes.show(on, on ? "" : getString(R.string.add_description), on ? text.split("\n")[0] : null, null);
        refreshMoreToggle();
    }

    private void pickList() {
        List<String> names = new ArrayList<>(lists);
        // Inbox bovenaan, net als in de zijbalk van de webapp.
        names.remove(WidgetFilter.INBOX);
        names.add(0, WidgetFilter.INBOX);
        new AlertDialog.Builder(this)
                .setTitle(R.string.add_list)
                .setSingleChoiceItems(names.toArray(new String[0]), names.indexOf(list), (dlg, i) -> {
                    list = names.get(i);
                    refreshList();
                    dlg.dismiss();
                })
                .show();
    }

    /**
     * De stap "In (lijst)": de naam in de lijstkleur (Inbox grijs), net als de pil in de widget. Blauw rondje en kruisje
     * alleen als je een andere lijst koos dan die van de widget.
     */
    private void refreshList() {
        String hex = WidgetFilter.listColor(list, lists, Locale.getDefault());
        boolean dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int color = hex == null ? getColor(R.color.widget_muted)
                : WidgetFilter.readable(Color.parseColor(hex), getColor(R.color.widget_pill) & 0xFFFFFF, dark);
        stepList.show(!list.equalsIgnoreCase(openedList), getString(R.string.add_in), list, color);
        refreshMoreToggle();
    }

    /**
     * De open taken en alle lijsten uit de gegevenslaag, ook lege en gedeelde lijsten. (De oude app had de taken al in
     * Prefs en vroeg de lijsten aan de server; de gegevenslaag haalt ze met haar eigen sync.)
     */
    private void loadLists() {
        new Thread(LegacyTasks.pin(mark, () -> {
            try {
                LegacyTasks data = LegacyTasks.of(this);
                String tasks = data.cache();
                Collection<String> names = new ArrayList<>(WidgetFilter.listNames(new JSONArray(tasks)));
                for (String name : data.lists()) names.add(WidgetFilter.normName(name));
                boolean read = data.listsRead();
                runOnUiThread(() -> {
                    cache = tasks;
                    lists.addAll(names);
                    if (read) leaveGoneList(names);
                    refreshList(); // de kleur hangt af van alle namen
                });
                if (Features.on(this, Features.ATTACHMENTS) && data.serverFlag(Features.ATTACHMENTS)) runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    filesOn = true;
                    if (more.getVisibility() == View.VISIBLE) openFiles();
                });
            } catch (Exception ignored) {
                // Dan heeft de kiezer alleen Inbox en de lijst van de widget.
            }
        })).start();
    }

    /**
     * Niet in de oude app: de lijst van de widget of van het concept bestaat niet meer (elders verwijderd of hernoemd).
     * Dan gaat de taak naar Inbox; onder de oude naam zou hij die lijst opnieuw maken.
     */
    private void leaveGoneList(Collection<String> names) {
        TreeSet<String> there = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        there.addAll(names);
        there.add(WidgetFilter.INBOX);
        if (!there.contains(openedList)) {
            lists.remove(openedList);
            openedList = WidgetFilter.INBOX;
        }
        if (!there.contains(list)) {
            lists.remove(list);
            list = openedList;
        }
    }

    /**
     * De afspraken voor het weekrooster staan al op de telefoon (de gegevenslaag bewaart ze); hier worden ze vast ververst,
     * zodat ze er zijn als iemand "Herinner me…" kiest. Niets met het rooster uit, of op een Tick zonder agenda's.
     */
    private void loadAgenda() {
        if (!Features.on(this, Features.AGENDAPICK)) return;
        new Thread(LegacyTasks.pin(mark, () -> LegacyTasks.of(this).freshAppointments())).start();
    }

    /**
     * "Herinner me…": meteen het weekrooster van de app (QuickAgenda; hetzelfde als bij een taak), ook zonder gekoppelde
     * agenda. Met die functie uit: de gewone datum- en tijdkiezer.
     */
    private void pickInAgenda() {
        if (Features.on(this, Features.AGENDAPICK)) showAgenda(null); else pickDateTime();
    }

    /** kept: hoe het rooster stond toen Android de popup weghaalde, of null. */
    private void showAgenda(Bundle kept) {
        if (agenda != null && agenda.isShowing()) return;
        // Eerst het toetsenbord weg: zelf haalt Android het pas weg als het rooster vooraan staat, en dan is de app nog
        // even bezig met het tekenen ervan; zo lang stond het toetsenbord eroverheen.
        keyboardBack = keyboard;
        if (keyboard) getSystemService(InputMethodManager.class).hideSoftInputFromWindow(title.getWindowToken(), 0);
        agenda = QuickAgenda.show(this, mark, remindAt, kept, at -> {
            remindAt = at;
            remindChanged = true;
            refreshWhen();
        });
    }

    /** Favoriete plekken ophalen voor de plekkiezer. Mislukt het, dan biedt hij de rest nog aan. */
    private void loadFavorites() {
        new Thread(LegacyTasks.pin(mark, () -> {
            try {
                JSONArray arr = new JSONArray(LegacyTasks.of(this).call("GET", "/api/places", null).body);
                List<JSONObject> found = new ArrayList<>();
                for (int i = 0; i < arr.length(); i++) found.add(arr.getJSONObject(i));
                runOnUiThread(() -> favorites = found);
            } catch (Exception ignored) {
                // Offline: dan alleen recente plekken, je locatie en zoeken.
            }
        })).start();
    }

    /** Favorieten, recent gebruikte plekken, je huidige locatie of een adres zoeken; met een plek ook "weghalen". */
    private void pickPlace() {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        List<String> favNames = new ArrayList<>();
        for (JSONObject f : favorites) {
            String name = f.optString("name");
            favNames.add(name);
            labels.add("★  " + name);
            actions.add(() -> setPlace(new QuickAddPlan.Place(name, f.optDouble("lat"), f.optDouble("lng"),
                    f.has("radius") ? f.optInt("radius") : null), placeOnExit));
        }
        List<JSONObject> recent = Collections.emptyList();
        try {
            recent = QuickAddPlan.recentPlaces(new JSONArray(cache), favNames, 5);
        } catch (Exception ignored) {
            // Geen cache: dan geen recente plekken.
        }
        for (JSONObject loc : recent) {
            String name = loc.optString("name");
            labels.add("↺  " + name);
            // Met de straal en trigger van toen.
            actions.add(() -> setPlace(new QuickAddPlan.Place(name, loc.optDouble("lat"), loc.optDouble("lng"),
                    loc.has("radius") ? loc.optInt("radius") : null), "exit".equals(loc.optString("trigger"))));
        }
        labels.add("◎  " + getString(R.string.nat_quick_place_here));
        actions.add(this::useCurrentLocation);
        labels.add("⌕  " + getString(R.string.nat_quick_place_search));
        actions.add(this::searchAddress);
        if (place != null) {
            labels.add("✕  " + getString(R.string.nat_quick_place_clear));
            actions.add(() -> setPlace(null, false));
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.nat_quick_place)
                .setItems(labels.toArray(new String[0]), (dlg, i) -> actions.get(i).run())
                .show();
    }

    private void setPlace(QuickAddPlan.Place p, boolean onExit) {
        place = p;
        placeOnExit = onExit;
        refreshPlace();
        status.setVisibility(View.GONE);
        // Zonder "Altijd toestaan" komt er geen melding: zeg het meteen, niet pas als je bij de winkel staat.
        if (p != null && !Geo.permitted(this)) showStatus(getString(R.string.nat_quick_place_no_permission), R.color.overdue);
    }

    private void refreshPlace() {
        boolean on = place != null;
        stepPlace.show(on, getString(!on ? R.string.add_place
                : placeOnExit ? R.string.add_leave : R.string.add_arrive), on ? place.name : null, null);
        stepPlace.open(on); // aankomst of vertrek kiezen
        placeEnter.setSelected(on && !placeOnExit);
        placeExit.setSelected(on && placeOnExit);
        refreshMoreToggle();
    }

    /** Waar je nu bent. Vraagt zo nodig eerst toestemming voor je locatie. */
    private void useCurrentLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
            return;
        }
        showStatus(getString(R.string.nat_quick_place_locating), R.color.widget_muted);
        try {
            LocationServices.getFusedLocationProviderClient(this)
                    .getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, null)
                    .addOnSuccessListener(this, loc -> {
                        if (loc == null) {
                            showStatus(getString(R.string.nat_quick_place_no_location), R.color.overdue);
                            return;
                        }
                        String name = getString(R.string.nat_quick_place_here_name,
                                DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.getDefault()).format(LocalDateTime.now()));
                        setPlace(new QuickAddPlan.Place(name, loc.getLatitude(), loc.getLongitude(), null), placeOnExit);
                    })
                    .addOnFailureListener(this, e -> showStatus(getString(R.string.nat_quick_place_no_location), R.color.overdue));
        } catch (SecurityException e) {
            showStatus(getString(R.string.nat_quick_place_no_location), R.color.overdue);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        Voice v = voice;
        if (v != null && v.onPermission(this, code, results)) return; // voicetasks
        if (code != REQ_LOCATION) return;
        boolean granted = false;
        for (int r : results) granted |= r == PackageManager.PERMISSION_GRANTED;
        if (granted) useCurrentLocation();
        else showStatus(getString(R.string.nat_quick_place_no_location), R.color.overdue);
    }

    /** Een adres zoeken via je Tick (GET /api/geocode, Nominatim) en uit de resultaten kiezen. */
    private void searchAddress() {
        EditText query = new EditText(this);
        query.setSingleLine(true);
        query.setHint(R.string.nat_quick_place_search_hint);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        int pad = Math.round(20 * getResources().getDisplayMetrics().density);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(query);
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(R.string.nat_quick_place_search)
                .setView(box)
                .setPositiveButton(R.string.ui_search, (d, w) -> geocode(query.getText().toString().trim()))
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        query.setOnEditorActionListener((v, action, e) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            dlg.dismiss();
            geocode(query.getText().toString().trim());
            return true;
        });
        dlg.setOnShowListener(d -> {
            query.requestFocus();
            getSystemService(InputMethodManager.class).showSoftInput(query, InputMethodManager.SHOW_IMPLICIT);
        });
        dlg.show();
    }

    private void geocode(String q) {
        if (q.length() < 2) return;
        showStatus(getString(R.string.nat_quick_place_searching), R.color.widget_muted);
        new Thread(LegacyTasks.pin(mark, () -> {
            List<JSONObject> found = new ArrayList<>();
            String failed = null;
            LegacyTasks.Answer answer = LegacyTasks.of(this).call("GET", "/api/geocode?q=" + Uri.encode(q), null);
            try {
                if (!answer.getOk()) throw new java.io.IOException("HTTP " + answer.status);
                JSONArray arr = new JSONArray(answer.body);
                for (int i = 0; i < arr.length(); i++) found.add(arr.getJSONObject(i));
            } catch (Exception e) {
                failed = why(answer);
            }
            final String error = failed;
            runOnUiThread(() -> {
                // Dicht, of intussen opnieuw gemaakt: een dialoog op een popup die weg is, laat de app crashen.
                if (isFinishing() || isDestroyed()) return;
                if (error != null) {
                    showStatus(getString(R.string.nat_quick_place_search_failed, error), R.color.overdue);
                    return;
                }
                if (found.isEmpty()) {
                    showStatus(getString(R.string.nat_quick_place_nothing_found, q), R.color.overdue);
                    return;
                }
                status.setVisibility(View.GONE);
                String[] names = new String[found.size()];
                for (int i = 0; i < names.length; i++) names[i] = found.get(i).optString("name");
                new AlertDialog.Builder(this)
                        .setTitle(R.string.nat_quick_place_search)
                        .setItems(names, (d, i) -> setPlace(new QuickAddPlan.Place(QuickAddPlan.shortName(names[i]),
                                found.get(i).optDouble("lat"), found.get(i).optDouble("lng"), null), placeOnExit))
                        .show();
            });
        })).start();
    }

    /**
     * voicetasks (Q-83): de microfoonknop. Hij staat verborgen in de popup; de haak (voice) toont hem als inspreken
     * hier kan. Zonder haak gebeurt er niets.
     */
    private void setUpVoice() {
        Voice v = voice;
        if (v == null) return;
        v.attach(this, findViewById(R.id.voice), new VoiceHost() {
            @Override
            public void status(String text, boolean error) {
                showStatus(text, error ? R.color.overdue : R.color.widget_muted);
            }

            @Override
            public String fallbackList() {
                return list;
            }

            @Override
            public void added(String text) {
                if (Prefs.quickKeepOpen(QuickAddActivity.this)) {
                    showStatus(text, R.color.widget_muted);
                } else {
                    // Het concept (wat je eventueel typte) blijft bewaard: dat is iets anders dan wat je insprak.
                    Toast.makeText(QuickAddActivity.this, text, Toast.LENGTH_SHORT).show();
                    finishAndRemoveTask();
                }
            }
        });
    }

    @Override
    protected void onDestroy() {
        Voice v = voice;
        if (v != null) v.release(this); // voicetasks
        if (agenda != null) agenda.dismiss();
        if (adding != null) adding.popup = null;
        super.onDestroy();
    }

    private void refreshSend() {
        send.setEnabled(!title.getText().toString().trim().isEmpty());
    }

    /**
     * Toevoegen: in de gegevenslaag (LegacyTasks.add), zodat de taak meteen in de widget staat, ook zonder verbinding;
     * die laag verstuurt hem op de achtergrond, nu of zodra er weer verbinding is. (In de oude app: de eigen wachtrij,
     * Outbox.) Het bewaren leest en schrijft de database, dus op de achtergrond; de popup gaat verder als het bewaard is.
     */
    private void submit() {
        String text = title.getText().toString().trim();
        if (text.isEmpty() || adding != null || finished) return; // finished: een tweede tik terwijl de popup al dichtgaat
        if (mark == SessionMark.NOBODY) mark = LegacyTasks.mark(this); // intussen ingelogd: de tik op Toevoegen is van nu
        if (Prefs.token(this).isEmpty()) {
            // Zonder login kan het nooit aankomen: zeggen, en de tekst laten staan.
            showStatus(getString(R.string.nat_quick_failed, getString(R.string.nat_error_no_key)), R.color.overdue);
            return;
        }
        status.setVisibility(View.GONE);
        final String description = notes.getText().toString().trim();
        final LocalDateTime when = remindAt;
        final String rule = QuickAddPlan.rule(repeat, repeatStart());
        final String inList = WidgetFilter.INBOX.equals(list) ? null : list;
        final String remind = when == null ? null : when.atZone(ZoneId.systemDefault()).toInstant().toString();
        final JSONObject more = new JSONObject();
        try {
            if (!description.isEmpty()) more.put("description", description);
            if (rule != null) more.put("repeat", rule);
            if (place != null) more.put("location", place.toJson(placeOnExit));
        } catch (Exception e) {
            showStatus(getString(R.string.nat_quick_failed, String.valueOf(e.getMessage())), R.color.overdue);
            return;
        }
        final android.content.Context app = getApplicationContext();
        final SessionMark who = mark;
        final Adding job = new Adding(text, currentDraft(), draftsOn, this);
        adding = job;
        lastAdding = job;
        new Thread(LegacyTasks.pin(who, () -> {
            String id = null;
            try {
                Files f = files;
                // In één stap met de taak bewaard: wordt de app nu gestopt, dan zijn de bestanden er nog.
                id = LegacyTasks.of(app).add(text, inList, remind, more.toString(), f == null ? null : job.sent.files);
                if (id != null) TaskWidgetProvider.updateAll(app);
                if (id != null && job.sent.files != null && f != null) f.send(app, who, id);
            } catch (RuntimeException e) {
                android.util.Log.w("Tick", "Snel toevoegen mislukt", e);
            }
            final boolean kept = id != null;
            runOnUiThread(() -> {
                job.kept = kept;
                if (job.popup != null) {
                    job.popup.finishAdding();
                    return;
                }
                SessionMark now = LegacyTasks.mark(app);
                if (now != SessionMark.NOBODY && !now.continues(who)) return; // intussen een ander: die hoort hier niets van
                // De popup is weg. Bij het sluiten bewaarde hij de tekst nog als concept: dat is nu niet meer nodig.
                if (kept && job.draftsOn && job.sent.sameAs(QuickAddPlan.Draft.fromJson(Prefs.quickDraft(app)))) {
                    SessionMark.runOn(who, () -> Prefs.setQuickDraft(app, null));
                }
                if (!kept) {
                    // Na "Delen" bewaarde hij niets: dan nu, als er geen ander concept ligt.
                    if (Prefs.quickDraft(app).isEmpty()) keepDraft(app, who, job.sent);
                    Tell.show(app, notKept());
                }
            });
        })).start();
    }

    /** De toevoeging van deze popup is klaar. */
    private void finishAdding() {
        Adding job = adding;
        adding = null;
        if (lastAdding == job) lastAdding = null;
        if (job.kept) added(job.text);
        else showStatus(notKept(), R.color.overdue);
    }

    private String notKept() {
        return getString(R.string.nat_quick_failed, getString(R.string.nat_error_no_key));
    }

    /** De taak is bewaard: het concept is er niet meer, en de popup sluit of begint opnieuw. */
    private void added(String text) {
        // Toegevoegd: een concept is er dan niet meer. Via "Delen" gaat het concept over een andere taak: dat blijft.
        if (draftsOn) keepDraft(null);
        // Blijft de popup na delen open, dan is wat je nu typt van jezelf: bewaren, als er geen ander concept ligt.
        else draftsOn = Prefs.quickDraft(this).isEmpty();
        draftRow.setVisibility(View.GONE);
        if (Prefs.quickKeepOpen(this)) {
            // Nog een: de gekozen lijst blijft, de rest begint opnieuw en het toetsenbord blijft open.
            showStatus(getString(R.string.nat_quick_added_named, text), R.color.widget_muted);
            title.setText("");
            notes.setText("");
            repeat = QuickAddPlan.Repeat.NONE;
            place = null;
            placeOnExit = false;
            setPicked(null);
            refreshPlace();
            resetWhen();
            title.requestFocus();
            getSystemService(InputMethodManager.class).showSoftInput(title, InputMethodManager.SHOW_IMPLICIT);
        } else {
            finished = true;
            Toast.makeText(this, R.string.nat_quick_added, Toast.LENGTH_SHORT).show();
            finishAndRemoveTask();
        }
    }

    /** Waarom een verzoek mislukte; zonder login zegt dat meer dan "geen verbinding". */
    private String why(LegacyTasks.Answer answer) {
        if (Prefs.token(this).isEmpty() || answer.status == LegacyTasks.Answer.NO_ACCOUNT) return getString(R.string.nat_error_no_key);
        if (answer.status == LegacyTasks.Answer.OFFLINE) return getString(R.string.nat_error_offline);
        return getString(R.string.nat_error_server, String.valueOf(answer.status));
    }

    /** Meer dan de server aanneemt past niet in het veld (een heel document plakken); de regel eronder zegt het. */
    private InputFilter atMost(int max) {
        return (source, start, end, dest, from, to) -> {
            int room = Math.max(0, max - (dest.length() - (to - from)));
            if (end - start <= room) return null;
            showStatus(getString(R.string.nat_text_cut, String.valueOf(max)), R.color.overdue);
            return TextCut.to(source.subSequence(start, end).toString(), room);
        };
    }

    private void showStatus(String text, int color) {
        status.setText(text);
        status.setTextColor(getColor(color));
        status.setVisibility(View.VISIBLE);
    }
}
