package nl.detussenpartij.tick;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.MediaRecorder;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import nl.detussenpartij.tick.core.account.SessionMark;

/**
 * Testfeature "voicetasks" (Q-83): taken inspreken vanuit de snelle-taak-popup (QuickAddActivity, de + van de widget).
 * De microfoonknop neemt hooguit een minuut op (AAC mono, 32 kbit/s), stuurt het naar POST /api/voice/tasks en toont
 * wat terugkomt als voorbeeldlijst: titels aanpassen, vinkje weg. Niets wordt aangemaakt tot je op Opslaan tikt; dan
 * gaan de taken via de gewone weg (de gegevenslaag en haar wachtrij), subtaken onder hun hoofdtaak. Alleen met
 * verbinding; geen opname in de wachtrij. Alles wat de server gaf komt als platte tekst in beeld (VoicePlan schoont
 * het op).
 *
 * Dezelfde klasse neemt ook op voor de app zelf: de microfoon in de balk "Nieuwe taak" en in de invoerkaart (VoiceInApp).
 * "De popup" hieronder is dan het venster van de app.
 *
 * Gekopieerd uit de oude app. Deze klasse staat in src/general: de Google Play-build compileert hem niet mee (daar
 * staat src/play/java, met een lege GeneralParts), heeft geen RECORD_AUDIO en toont de knop niet. Wat anders is dan in
 * de oude app:
 * - de popup praat met deze klasse via de haak QuickAddActivity.voice (Hook hieronder) in plaats van rechtstreeks;
 * - versturen en aanmaken gaan via de gegevenslaag (LegacyTasks.upload, add en addSub); die geeft elke taak zelf een
 *   id, dus een subtaak krijgt het id dat zijn hoofdtaak daar kreeg;
 * - of de knop er staat, bepalen de schakelaar van de functie (Features.VOICE) en de instelling van de server
 *   (voiceTasks: de testfunctie voicetasks staat aan en de server kan het);
 * - de teksten "nog n keer vandaag" en "al je n opnames gebruikt" zijn weg: de server telt sinds Q-79 een dagbudget
 *   voor alle AI-functies samen, geen opnames. De app toont nu de tekst van de web-app (err.voice_limit);
 * - wat je insprak raakt niet stil kwijt: de opname (Prefs.voiceDir) en daarna de voorbeeldlijst blijven bewaard
 *   (Prefs.voiceKept) tot de taken erin staan of jij ze weggooit. Alleen Annuleren en Weggooien gooien weg; draaien, een
 *   telefoontje, geen verbinding of een opgeruimd proces niet. De volgende keer dat de popup vooraan staat, biedt hij aan
 *   wat er ligt (showKept).
 */
final class VoiceAdd {
    /** Verzoekcode voor de microfoontoestemming (QuickAddActivity stuurt het antwoord door). */
    static final int REQ_MIC = 2;

    /**
     * De haak (QuickAddActivity.voice): één object voor alle vensters (popups, en de app zelf); per venster een VoiceAdd.
     * Wordt neergezet door GeneralParts.installVoice.
     */
    static final class Hook implements QuickAddActivity.Voice {
        private final Map<Activity, VoiceAdd> open = new WeakHashMap<>();
        // Wat hieronder staat is van het proces, niet van een popup: die kan dichtgaan of opnieuw gemaakt worden terwijl
        // er iets loopt. Alleen op de hoofdthread, behalve busy.
        /** De popup die de uitkomst toont: die het laatst vooraan stond, of null. */
        private VoiceAdd front;
        /** De opname die nu bij de server ligt, of null. */
        private Sending sending;

        /** De popup die de uitkomst van werk voor who mag tonen: niet die van iemand die intussen inlogde. */
        private VoiceAdd frontFor(SessionMark who) {
            return front != null && front.mark.continues(who) ? front : null;
        }

        /** De taken uit de voorbeeldlijst worden nu bewaard. */
        private boolean adding;
        /** Opnames die een thread nog leest: alleen die thread wist ze. */
        private final Set<File> busy = ConcurrentHashMap.newKeySet();

        @Override
        public void attach(Activity window, View button, QuickAddActivity.VoiceHost host) {
            VoiceAdd voice = new VoiceAdd(this, window, host, button);
            synchronized (open) {
                open.put(window, voice);
            }
            if (button == null) return; // het venster heeft zijn eigen knoppen, en weet zelf of inspreken er is
            button.setOnClickListener(v -> voice.start());
            // De knop staat verborgen tot zeker is dat inspreken hier kan (de instelling van de server staat in de
            // database: niet op de hoofdthread lezen).
            Context app = window.getApplicationContext();
            new Thread(LegacyTasks.pin(app, () -> {
                boolean can = available(app);
                window.runOnUiThread(() -> {
                    if (!window.isDestroyed()) button.setVisibility(can ? View.VISIBLE : View.GONE);
                });
            })).start();
        }

        @Override
        public void start(Activity window) {
            VoiceAdd voice = of(window);
            if (voice != null) voice.start();
        }

        @Override
        public void onMicrophone(Activity window, boolean granted) {
            VoiceAdd voice = of(window);
            if (voice != null) voice.onMicrophone(granted);
        }

        @Override
        public void resume(Activity window) {
            VoiceAdd voice = of(window);
            if (voice != null) voice.resume();
        }

        @Override
        public void pause(Activity window) {
            VoiceAdd voice = of(window);
            if (voice != null) voice.pause();
        }

        @Override
        public boolean onPermission(Activity window, int code, int[] results) {
            if (code != REQ_MIC) return false;
            VoiceAdd voice = of(window);
            if (voice != null) voice.onMicrophone(results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED);
            return true;
        }

        @Override
        public void release(Activity window) {
            VoiceAdd voice;
            synchronized (open) {
                voice = open.remove(window);
            }
            if (voice != null) voice.release();
        }

        private VoiceAdd of(Activity window) {
            synchronized (open) {
                return open.get(window);
            }
        }
    }

    /** Eén opname op weg naar de server. Annuleren kan terwijl de thread nog wacht; daarom gaat alles onder zijn slot. */
    private static final class Sending {
        final File file;
        /** De login waarvoor ingesproken is (Prefs.setVoiceKept). */
        final SessionMark mark;
        final String fallback;
        boolean cancelled;

        Sending(File file, SessionMark mark, String fallback) {
            this.file = file;
            this.mark = mark;
            this.fallback = fallback;
        }
    }

    private final Hook hook;
    private final Activity a;
    /** Het venster met de kleuren van de dialogen (VoiceHost.look), van de laatste keer dat er een openging. */
    private Context w;
    private final QuickAddActivity.VoiceHost host;
    /** De microfoonknop van de popup: weg als de server zegt dat inspreken uit staat. Null in de app zelf. */
    private final View button;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaRecorder rec;
    private File file;
    private AlertDialog dialog;
    private long began;
    /** De login waarvoor de popup nu openstaat: wat er ingesproken wordt, gaat nooit naar wie daarna inlogt (SessionMark). */
    private SessionMark mark = SessionMark.NOBODY;
    private boolean resumed;
    /** Waar de dialoog over gaat: de tekst uit Prefs.voiceKept, of SENDING. */
    private String shown = "";
    private static final String SENDING = "sending";
    /** "Later" gekozen: niet opnieuw vragen, tot een tik op de microfoon of de volgende popup. */
    private boolean later;
    /** De voorbeeldlijst in beeld met zijn rijen, en de login waarbij hij hoort; null zonder. */
    private VoicePlan.Preview preview;
    private SessionMark owner = SessionMark.NOBODY;
    private final List<Row> rows = new ArrayList<>();

    private VoiceAdd(Hook hook, Activity a, QuickAddActivity.VoiceHost host, View button) {
        this.hook = hook;
        this.a = a;
        this.w = a;
        this.host = host;
        this.button = button;
    }

    /**
     * Mag de knop er staan: niet in de Play-build, de functie staat aan (Instellingen, Functies) en de Tick heeft
     * inspreken aan. Leest de database: niet op de hoofdthread.
     */
    static boolean available(Context c) {
        return !BuildConfig.PLAY_STORE && Features.on(c, Features.VOICE) && LegacyTasks.of(c).serverFlag(Features.VOICE_TASKS);
    }

    /** Tik op de microfoon: eerst wat er nog ligt, dan verbinding, toestemming en opnemen. */
    void start() {
        if (hook.adding) return; // de vorige taken worden nog bewaard; zo klaar
        mark = LegacyTasks.mark(a); // intussen ingelogd: de tik is van nu
        later = false;
        showKept(null);
        if (dialog != null) return;
        if (!online()) { // voor het opnemen: anders spreek je voor niets
            host.status(a.getString(R.string.voice_offline), true);
            return;
        }
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            if (!host.askMicrophone()) a.requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        record();
    }

    /** Antwoord op de vraag om de microfoon. */
    void onMicrophone(boolean granted) {
        if (rec != null || dialog != null) return;
        mark = LegacyTasks.mark(a); // na de vraag kan het venster opnieuw gemaakt zijn
        if (granted) record();
        else showNoMicrophone();
    }

    /** Geweigerd: Android vraagt het na twee keer niet meer, dus met de weg naar de instellingen van de telefoon. */
    private void showNoMicrophone() {
        dress();
        dialog = new AlertDialog.Builder(w)
                .setTitle(R.string.voice_button)
                .setMessage(R.string.nat_voice_no_mic)
                .setPositiveButton(R.string.nat_battery_open_settings, (d, b) -> {
                    dismiss();
                    try {
                        a.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.getPackageName(), null)));
                    } catch (ActivityNotFoundException e) {
                        host.status(a.getString(R.string.nat_voice_no_mic), true);
                    }
                })
                .setNegativeButton(R.string.dialog_cancel, (d, b) -> dismiss())
                .setOnCancelListener(d -> dismiss())
                .create();
        dialog.show();
    }

    /** De popup staat vooraan: de uitkomst komt hier, en wat er nog ligt wordt aangeboden. */
    void resume() {
        resumed = true;
        mark = LegacyTasks.mark(a);
        if (mark.continues(owner)) owner = mark; // dezelfde persoon logde opnieuw in, met de voorbeeldlijst nog in beeld
        hook.front = this;
        showKept(null);
    }

    /**
     * De popup gaat naar de achtergrond (een andere app, een telefoontje, het scherm uit). Android dempt de microfoon dan:
     * de opname stopt en blijft liggen tot je terug bent. Verstuurd wordt er pas als je het zegt.
     */
    void pause() {
        resumed = false;
        if (rec != null) keepRecording();
        keepPreview();
    }

    /** De popup is weg: alleen de dialogen dicht. Wat ingesproken is, ligt er nog (pause ging hieraan vooraf). */
    void release() {
        if (rec != null) keepRecording();
        dismiss();
        if (hook.front == this) hook.front = null;
    }

    /** Voor een dialoog: in de kleuren die het venster nu heeft. */
    private void dress() {
        Context look = host.look();
        w = look == null ? a : look;
    }

    private boolean online() {
        try {
            ConnectivityManager cm = a.getSystemService(ConnectivityManager.class);
            NetworkCapabilities caps = cm.getNetworkCapabilities(cm.getActiveNetwork());
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void record() {
        // Elke opname haar eigen bestand: een verzoek dat nog loopt, wist het zijne.
        file = null;
        dress();
        rec = new MediaRecorder(a);
        try {
            File dir = Prefs.voiceDir(a);
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("geen map voor opnames");
            sweep(dir);
            file = File.createTempFile("voice", ".m4a", dir);
            rec.setAudioSource(MediaRecorder.AudioSource.MIC);
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            rec.setAudioChannels(1);
            rec.setAudioSamplingRate(VoicePlan.SAMPLE_RATE);
            rec.setAudioEncodingBitRate(VoicePlan.BITRATE);
            rec.setMaxDuration(VoicePlan.MAX_MS);
            rec.setMaxFileSize(VoicePlan.MAX_BYTES);
            rec.setOutputFile(file);
            rec.setOnInfoListener((r, what, extra) -> {
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED
                        || what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) ui.post(this::finishRecording);
            });
            rec.prepare();
            rec.start();
        } catch (Exception e) {
            Log.w("Tick", "voicetasks: opnemen mislukt", e);
            stopRecorder();
            delete(file);
            host.status(a.getString(R.string.nat_voice_record_failed), true);
            return;
        }
        began = System.currentTimeMillis();
        TextView clock = text(VoicePlan.clock(0), 22, true);
        clock.setGravity(Gravity.CENTER);
        LinearLayout box = column();
        box.addView(clock);
        TextView hint = text(a.getString(R.string.nat_voice_hint), 15, false);
        hint.setPadding(0, dp(12), 0, 0);
        box.addView(hint);
        dialog = new AlertDialog.Builder(w)
                .setTitle(R.string.voice_recording)
                .setView(box)
                .setPositiveButton(R.string.voice_stop, null)
                .setNegativeButton(R.string.dialog_cancel, (d, w) -> cancelRecording())
                .setCancelable(false) // de terugveeg gooit geen minuut inspreken weg: daar is Annuleren voor
                .create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> finishRecording());
        // Klaar groen, Annuleren rood (Dio, 2026-12-18), net als in de PWA.
        Button done = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        done.setBackgroundTintList(android.content.res.ColorStateList.valueOf(w.getColor(R.color.voice_done)));
        done.setBackgroundResource(R.drawable.voice_done_bg);
        done.setTextColor(0xFFFFFFFF);
        done.setPadding(dp(20), 0, dp(20), 0);
        // Pilvorm, iets lager dan een gewone dialoogknop en niet tegen de rand (Dio, 2026-12-18).
        done.setMinHeight(0);
        done.setMinimumHeight(0);
        if (done.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) done.getLayoutParams();
            lp.height = dp(36);
            lp.gravity = Gravity.CENTER_VERTICAL;
            lp.setMarginStart(dp(8));
            lp.setMarginEnd(dp(8));
            done.setLayoutParams(lp);
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(w.getColor(R.color.overdue));
        Runnable tick = new Runnable() {
            @Override
            public void run() {
                if (rec == null) return;
                clock.setText(VoicePlan.clock(System.currentTimeMillis() - began));
                ui.postDelayed(this, 250);
            }
        };
        ui.post(tick);
    }

    /** Opnames waar niets meer naar wijst (het proces stopte tijdens het opnemen): die zijn ook niet af te spelen. */
    private void sweep(File dir) {
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) if (!hook.busy.contains(f)) delete(f);
    }

    /** Annuleren tijdens het opnemen: niets versturen, niets bewaren. */
    private void cancelRecording() {
        stopRecorder();
        delete(file);
        dismiss();
    }

    /** Annuleren tijdens het wachten: het antwoord telt niet meer en de opname gaat weg. */
    private void cancelSending(Sending s) {
        synchronized (s) {
            s.cancelled = true;
            Prefs.setVoiceKept(a, mark, ""); // mark, niet s.mark: dezelfde persoon kan intussen opnieuw ingelogd zijn
        }
        if (hook.sending == s) hook.sending = null;
        dismiss();
    }

    /** Stop (of de minuut is om): opname afsluiten en versturen. */
    private void finishRecording() {
        if (rec != null && keepRecording()) send(file, host.fallbackList());
    }

    /** Sluit de opname af en onthoudt dat hij er ligt; false (en gezegd) als er niets bruikbaars is opgenomen. */
    private boolean keepRecording() {
        boolean ok = stopRecorder();
        dismiss();
        if (ok && file.length() > 0) {
            try {
                String kept = new JSONObject().put("file", file.getName()).put("fallback", host.fallbackList()).toString();
                if (Prefs.setVoiceKept(a, mark, kept)) return true;
            } catch (JSONException e) {
                Log.w("Tick", "voicetasks: opname niet te bewaren", e);
            }
        }
        delete(file);
        host.status(a.getString(R.string.err_voice_empty), true);
        return false;
    }

    /**
     * Laat zien wat er ligt: het lopende verzoek, de voorbeeldlijst of een opname die nog geen taken is. why is de reden
     * waarom een poging net mislukte, of null.
     */
    private void showKept(String why) {
        if (rec != null || !resumed) return;
        final Sending sending = hook.sending != null && mark.continues(hook.sending.mark) ? hook.sending : null;
        String now = hook.adding ? "" : sending != null ? SENDING : Prefs.voiceKept(a);
        if (dialog != null && dialog.isShowing() && now.equals(shown)) return;
        dismiss();
        if (now.isEmpty()) return;
        dress();
        if (sending != null) {
            showSending(sending);
        } else {
            try {
                JSONObject o = new JSONObject(now);
                if (o.has("preview")) showPreview(VoicePlan.Preview.fromJson(o.getJSONObject("preview")));
                else if (!later) showRecording(new File(Prefs.voiceDir(a), o.getString("file")), o.getString("fallback"), why);
            } catch (JSONException e) {
                Log.w("Tick", "voicetasks: wat er lag is niet te lezen", e);
                Prefs.setVoiceKept(a, mark, "");
            }
        }
        shown = now;
    }

    /** Een opname die nog geen taken is: er alsnog taken van maken, weggooien, of later. */
    private void showRecording(File f, String fallback, String why) {
        if (f.length() == 0) {
            Prefs.setVoiceKept(a, mark, "");
            host.status(a.getString(R.string.err_voice_ai_failed), true);
            return;
        }
        String text = a.getString(R.string.nat_voice_kept_text);
        dialog = new AlertDialog.Builder(w)
                .setTitle(R.string.nat_voice_kept)
                .setMessage(why == null ? text : why + "\n\n" + text)
                .setPositiveButton(R.string.nat_voice_kept_go, (d, w) -> send(f, fallback))
                .setNegativeButton(R.string.nat_quick_draft_discard, (d, w) -> discard(f))
                .setNeutralButton(R.string.nat_voice_kept_later, (d, w) -> later())
                .setOnCancelListener(d -> later())
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
    }

    private void later() {
        later = true;
        dismiss();
    }

    private void discard(File f) {
        Prefs.setVoiceKept(a, mark, "");
        delete(f);
        dismiss();
    }

    /** Stopt de recorder; false als er niets bruikbaars is opgenomen (te kort, of al gestopt met een fout). */
    private boolean stopRecorder() {
        if (rec == null) return false;
        MediaRecorder r = rec;
        rec = null;
        boolean ok = true;
        try {
            r.stop();
        } catch (RuntimeException e) {
            // Te kort opgenomen (of al gestopt door de grens): dan is het bestand mogelijk leeg.
            ok = file != null && file.length() > 0;
        }
        r.release();
        return ok;
    }

    private static void delete(File f) {
        if (f != null && f.exists() && !f.delete()) Log.w("Tick", "voicetasks: opname niet gewist");
    }

    private void dismiss() {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        dialog = null;
        preview = null;
        shown = "";
    }

    private void showSending(Sending s) {
        dialog = new AlertDialog.Builder(w)
                .setTitle(R.string.voice_working)
                .setMessage(R.string.voice_working_text)
                .setNegativeButton(R.string.dialog_cancel, (d, w) -> cancelSending(s))
                .setCancelable(false)
                .create();
        dialog.show();
    }

    /**
     * Verstuurt de opname. De thread hoort bij de opname en niet bij deze popup: het antwoord wordt eerst bewaard, dan pas
     * getoond (door de popup die dan vooraan staat, of de volgende keer), en de opname gaat pas weg als het bewaard is.
     */
    private void send(File f, String fallback) {
        dismiss();
        later = false;
        Sending s = new Sending(f, mark, fallback);
        hook.sending = s;
        hook.busy.add(f);
        showKept(null);
        Hook hook = this.hook;
        Handler ui = this.ui;
        Context app = a.getApplicationContext();
        new Thread(LegacyTasks.pin(mark, () -> {
            LegacyTasks.Reply res = null;
            try {
                byte[] data = Files.readAllBytes(f.toPath());
                res = LegacyTasks.of(app).upload("/api/voice/tasks", VoicePlan.CONTENT_TYPE, data, 10_000, 90_000);
            } catch (IOException e) {
                Log.w("Tick", "voicetasks: opname niet te lezen", e);
            }
            synchronized (s) {
                try {
                    if (s.cancelled || (res != null && res.getOk() && Prefs.setVoiceKept(app, s.mark,
                            json(VoicePlan.Preview.of(VoicePlan.parse(res.body), fallback))))) delete(f);
                } catch (JSONException e) {
                    Log.w("Tick", "voicetasks: antwoord niet te bewaren", e);
                }
            }
            hook.busy.remove(f);
            final LegacyTasks.Reply answer = res;
            ui.post(() -> {
                if (hook.sending == s) hook.sending = null;
                VoiceAdd v = hook.frontFor(s.mark);
                if (!s.cancelled && v != null) v.answered(s, answer);
            });
        })).start();
    }

    private static String json(VoicePlan.Preview p) throws JSONException {
        return new JSONObject().put("preview", p.toJson()).toString();
    }

    private void answered(Sending s, LegacyTasks.Reply answer) {
        String why = null;
        if (answer == null) {
            why = a.getString(R.string.err_voice_ai_failed);
        } else if (answer.status == LegacyTasks.Answer.OFFLINE || answer.status == LegacyTasks.Answer.NO_ACCOUNT) {
            // Geen antwoord: geen login, of geen verbinding.
            why = a.getString(answer.status == LegacyTasks.Answer.NO_ACCOUNT ? R.string.nat_error_no_key : R.string.voice_offline);
        } else if (!answer.getOk()) {
            why = failed(answer);
            // Hier komt ook een volgende keer niets uit.
            if (HOPELESS.contains(answer.key) && Prefs.setVoiceKept(a, mark, "")) delete(s.file);
        }
        // Blijft de opname liggen, dan zegt de dialoog erover waarom; in de app is er geen regel om het nog eens te zeggen.
        if (why != null && button != null) host.status(why, true);
        showKept(why);
        if (why != null && button == null && dialog == null) host.status(why, true);
    }

    /** Antwoorden die over de opname zelf gaan: opnieuw proberen heeft geen zin. */
    private static final Set<String> HOPELESS = Set.of("err.voice_empty", "err.voice_too_big", "err.voice_format");

    /** Een foutantwoord van de server in woorden, in de taal van de app (op de sleutel, niet op de servertekst). */
    private String failed(LegacyTasks.Reply res) {
        String msg;
        switch (res.key) {
            case "err.voice_limit": msg = a.getString(R.string.err_voice_limit); break;
            case "err.voice_ai_quota": msg = a.getString(R.string.err_voice_ai_quota); break;
            case "err.voice_ai_failed": msg = a.getString(R.string.err_voice_ai_failed); break;
            case "err.voice_too_big": msg = a.getString(R.string.err_voice_too_big); break;
            case "err.voice_empty": msg = a.getString(R.string.err_voice_empty); break;
            case "err.voice_format": msg = a.getString(R.string.err_voice_format); break;
            default:
                if (res.status == 401) msg = a.getString(R.string.nat_error_no_key);
                else if (res.status == 404 || res.status == 403) {
                    // De server zegt dat inspreken uit staat: knop weg.
                    msg = a.getString(R.string.nat_voice_off);
                    if (button != null) button.setVisibility(View.GONE);
                    host.off();
                } else msg = a.getString(R.string.err_voice_ai_failed);
        }
        return msg;
    }

    /** Eén rij in de voorbeeldlijst: vinkje en titel, en de regel waar ze over gaan. */
    private static final class Row {
        final VoicePlan.Line line;
        final CheckBox on;
        final EditText title;

        Row(VoicePlan.Line line, CheckBox on, EditText title) {
            this.line = line;
            this.on = on;
            this.title = title;
        }

        boolean keep() {
            return on.isChecked() && !title.getText().toString().trim().isEmpty();
        }
    }

    /** De voorbeeldlijst. Niets wordt aangemaakt tot je op Opslaan tikt. */
    private void showPreview(VoicePlan.Preview answer) {
        rows.clear();
        LinearLayout box = column();
        if (!answer.transcript.isEmpty()) {
            TextView heard = text(a.getString(R.string.nat_voice_heard, answer.transcript), 14, false);
            heard.setTextColor(w.getColor(R.color.widget_muted));
            heard.setPadding(0, 0, 0, dp(8));
            box.addView(heard);
        }
        DateTimeFormatter when = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.getDefault());
        List<Row> tops = new ArrayList<>();
        for (VoicePlan.Item item : answer.items) {
            VoicePlan.Task t = item.task;
            Row row = row(item.line, false);
            tops.add(row);
            box.addView(rowView(row, 0));
            List<String> meta = new ArrayList<>();
            if (t.remindAt != null) meta.add(when.format(Instant.parse(t.remindAt).atZone(ZoneId.systemDefault())));
            if (t.list != null) meta.add(a.getString(R.string.voice_in_list, t.list));
            if (!meta.isEmpty()) {
                TextView m = text(String.join(" · ", meta), 13, false);
                m.setTextColor(w.getColor(R.color.widget_muted));
                m.setPadding(dp(40), 0, 0, dp(4));
                box.addView(m);
            }
            for (VoicePlan.Line s : item.subs) box.addView(rowView(row(s, true), dp(32)));
        }
        if (answer.leftPct >= 0) { // het AI-dagbudget, als er weinig van over is (aiLeftText in public/aifeatures.js)
            TextView left = text(a.getString(R.string.ai_left_pct, String.valueOf(answer.leftPct)), 14, false);
            left.setTextColor(w.getColor(R.color.widget_muted));
            left.setPadding(0, dp(8), 0, 0);
            box.addView(left);
        }
        ScrollView scroll = new ScrollView(w);
        scroll.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(w)
                .setTitle(answer.items.isEmpty() ? R.string.voice_none : R.string.voice_preview)
                .setView(scroll)
                .setNegativeButton(R.string.dialog_cancel, (d, w) -> discard(null))
                // Ernaast tikken of terugvegen gooit geen ingesproken taken weg: daar is Annuleren voor.
                .setCancelable(answer.items.isEmpty())
                .setOnCancelListener(d -> discard(null));
        if (!answer.items.isEmpty()) b.setPositiveButton(R.string.voice_add, (d, w) -> create());
        dialog = b.create();
        dialog.show();
        preview = answer;
        owner = mark;
        if (answer.items.isEmpty()) return;
        Button add = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable update = () -> {
            boolean any = false;
            for (Row r : tops) any |= r.keep();
            add.setEnabled(any);
        };
        for (Row r : tops) {
            r.on.setOnCheckedChangeListener((v, c) -> update.run());
            r.title.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
                @Override public void onTextChanged(CharSequence s, int x, int y, int z) {}
                @Override public void afterTextChanged(android.text.Editable s) { update.run(); }
            });
        }
        update.run();
        // De knop, niet het eerste tekstvak: anders springt meteen het toetsenbord open.
        add.requestFocus();
    }

    private Row row(VoicePlan.Line line, boolean sub) {
        CheckBox on = new CheckBox(w);
        on.setChecked(line.on);
        on.setButtonTintList(w.getColorStateList(R.color.accent));
        on.setContentDescription(a.getString(R.string.voice_keep));
        EditText t = new EditText(w);
        t.setText(line.title);
        t.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        t.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(VoicePlan.MAX_TITLE)});
        t.setTextSize(sub ? 15 : 16);
        t.setContentDescription(a.getString(sub ? R.string.voice_subtask : R.string.voice_title));
        t.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        Row row = new Row(line, on, t);
        rows.add(row);
        return row;
    }

    private LinearLayout rowView(Row r, int indent) {
        LinearLayout line = new LinearLayout(w);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(indent, 0, 0, 0);
        line.addView(r.on);
        line.addView(r.title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return line;
    }

    /** Wat er in de voorbeeldlijst veranderd is bewaren: hierna kan de popup of het proces verdwijnen. */
    private void keepPreview() {
        if (preview == null || dialog == null || !dialog.isShowing()) return;
        read();
        try {
            String json = json(preview);
            if (Prefs.setVoiceKept(a, owner, json)) shown = json;
        } catch (JSONException e) {
            Log.w("Tick", "voicetasks: voorbeeldlijst niet te bewaren", e);
        }
    }

    private void read() {
        for (Row r : rows) {
            r.line.title = r.title.getText().toString();
            r.line.on = r.on.isChecked();
        }
    }

    /**
     * Opslaan: de aangevinkte taken (met hun aangevinkte subtaken) naar de gegevenslaag, zoals een getypte taak. Op
     * een eigen thread (de database); daarna hoort de popup hoeveel hoofdtaken er bij zijn gekomen. Een taak gaat pas uit
     * wat bewaard is als hij in de gegevenslaag staat; wat niet lukte komt terug in de voorbeeldlijst.
     */
    private void create() {
        if (preview == null) return; // een tweede tik terwijl de lijst al dichtgaat
        read();
        final VoicePlan.Preview left = preview.chosen();
        final SessionMark who = owner;
        dismiss();
        final Context app = a.getApplicationContext();
        final Hook hook = this.hook;
        hook.adding = true;
        new Thread(LegacyTasks.pin(who, () -> {
            int n = 0;
            try {
                LegacyTasks tick = LegacyTasks.of(app);
                // false: er is uitgelogd of een ander ingelogd. Dan hoort er niets bij te komen.
                if (Prefs.setVoiceKept(app, who, json(left))) {
                    for (VoicePlan.Item item : new ArrayList<>(left.items)) {
                        if (store(tick, VoicePlan.creates(List.of(item.choice()), left.fallback, () -> UUID.randomUUID().toString())) == 0) continue;
                        n++;
                        left.items.remove(item);
                        Prefs.setVoiceKept(app, who, left.items.isEmpty() ? "" : json(left));
                    }
                }
                if (n > 0) TaskWidgetProvider.updateAll(app);
            } catch (Exception e) {
                Log.w("Tick", "voicetasks: toevoegen mislukt", e);
            }
            final int added = n;
            ui.post(() -> {
                hook.adding = false;
                VoiceAdd v = hook.frontFor(who);
                if (v == null) return;
                if (left.items.isEmpty()) {
                    v.host.added(v.a.getString(R.string.voice_added, String.valueOf(added)));
                } else {
                    v.host.status(v.a.getString(R.string.nat_quick_failed, v.a.getString(R.string.nat_error_no_key)), true);
                    v.showKept(null);
                }
            });
        })).start();
    }

    /**
     * Zet de verzoeken van VoicePlan.creates in de gegevenslaag, in volgorde: een hoofdtaak, dan zijn subtaken. De
     * gegevenslaag geeft elke taak zelf een id; een subtaak hangt aan het id dat zijn hoofdtaak daar kreeg. Geeft het
     * aantal hoofdtaken dat bewaard is. Blokkeert (de database).
     */
    static int store(LegacyTasks tick, List<VoicePlan.Create> creates) {
        Map<String, String> kept = new HashMap<>();
        int n = 0;
        for (VoicePlan.Create c : creates) {
            String parent = c.parentId();
            String id;
            if (parent == null) {
                id = tick.add(c.title, c.body.has("list") ? c.body.optString("list") : null,
                        c.body.has("remind_at") ? c.body.optString("remind_at") : null, "{}");
                if (id != null) n++;
            } else {
                String real = kept.get(parent);
                id = real == null ? null : tick.addSub(c.title, real);
            }
            if (id != null) kept.put(c.id, id);
        }
        return n;
    }

    private LinearLayout column() {
        LinearLayout box = new LinearLayout(w);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        return box;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(w);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(w.getColor(R.color.widget_text));
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
