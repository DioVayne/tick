package nl.detussenpartij.tick;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.MediaRecorder;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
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
import java.util.UUID;
import java.util.WeakHashMap;
import nl.detussenpartij.tick.core.account.SessionMark;

/**
 * Testfeature "voicetasks" (Q-83): taken inspreken vanuit de snelle-taak-popup (QuickAddActivity, de + van de widget).
 * De microfoonknop neemt hooguit een minuut op (AAC mono, 32 kbit/s), stuurt het naar POST /api/voice/tasks en toont
 * wat terugkomt als voorbeeldlijst: titels aanpassen, vinkje weg. Niets wordt aangemaakt tot je op Toevoegen tikt; dan
 * gaan de taken via de gewone weg (de gegevenslaag en haar wachtrij), subtaken onder hun hoofdtaak. Alleen met
 * verbinding; geen opname in de wachtrij. Alles wat de server gaf komt als platte tekst in beeld (VoicePlan schoont
 * het op).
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
 *   voor alle AI-functies samen, geen opnames. De app toont nu de tekst van de web-app (err.voice_limit).
 */
final class VoiceAdd {
    /** Verzoekcode voor de microfoontoestemming (QuickAddActivity stuurt het antwoord door). */
    static final int REQ_MIC = 2;

    /**
     * De haak van de popup (QuickAddActivity.voice): één object voor alle popups; per popup een VoiceAdd. Wordt
     * neergezet door GeneralParts.installVoice.
     */
    static final class Hook implements QuickAddActivity.Voice {
        private final Map<QuickAddActivity, VoiceAdd> open = new WeakHashMap<>();

        @Override
        public void attach(QuickAddActivity popup, View button, QuickAddActivity.VoiceHost host) {
            VoiceAdd voice = new VoiceAdd(popup, host, button);
            synchronized (open) {
                open.put(popup, voice);
            }
            button.setOnClickListener(v -> voice.start());
            // De knop staat verborgen tot zeker is dat inspreken hier kan (de instelling van de server staat in de
            // database: niet op de hoofdthread lezen).
            Context app = popup.getApplicationContext();
            new Thread(LegacyTasks.pin(app, () -> {
                boolean can = available(app);
                popup.runOnUiThread(() -> {
                    if (!popup.isDestroyed()) button.setVisibility(can ? View.VISIBLE : View.GONE);
                });
            })).start();
        }

        @Override
        public void pause(QuickAddActivity popup) {
            VoiceAdd voice = of(popup);
            if (voice != null) voice.pause();
        }

        @Override
        public boolean onPermission(QuickAddActivity popup, int code, int[] results) {
            if (code != REQ_MIC) return false;
            VoiceAdd voice = of(popup);
            if (voice != null) voice.onPermission(results);
            return true;
        }

        @Override
        public void release(QuickAddActivity popup) {
            VoiceAdd voice;
            synchronized (open) {
                voice = open.remove(popup);
            }
            if (voice != null) voice.release();
        }

        private VoiceAdd of(QuickAddActivity popup) {
            synchronized (open) {
                return open.get(popup);
            }
        }
    }

    private final Activity a;
    private final QuickAddActivity.VoiceHost host;
    /** De microfoonknop van de popup: weg als de server zegt dat inspreken uit staat. */
    private final View button;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private MediaRecorder rec;
    private File file;
    private AlertDialog dialog;
    private long began;
    /** Het lopende verzoek: na annuleren of sluiten telt zijn antwoord niet meer. */
    private int attempt;
    /** De login van de opname: wat er ingesproken is gaat nooit naar wie daarna inlogt (SessionMark). */
    private SessionMark mark = SessionMark.NOBODY;

    VoiceAdd(Activity a, QuickAddActivity.VoiceHost host, View button) {
        this.a = a;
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

    /** Tik op de microfoon: verbinding, toestemming, dan opnemen. */
    void start() {
        mark = LegacyTasks.mark(a);
        if (!online()) {
            host.status(a.getString(R.string.voice_offline), true);
            return;
        }
        if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            a.requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        record();
    }

    /** Antwoord op de vraag om de microfoon. */
    void onPermission(int[] results) {
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) record();
        else host.status(a.getString(R.string.nat_voice_no_mic), true);
    }

    /** De popup gaat naar de achtergrond: een lopende opname weggooien (Android dempt de microfoon dan toch). */
    void pause() {
        if (rec != null) cancel();
    }

    /** De popup gaat dicht: opname stoppen en weggooien, een lopend verzoek telt niet meer. */
    void release() {
        attempt++;
        stopRecorder();
        deleteFile();
        dismiss();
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
        file = new File(a.getCacheDir(), "voice.m4a");
        deleteFile();
        rec = new MediaRecorder(a);
        try {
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
            deleteFile();
            host.status(a.getString(R.string.nat_voice_record_failed), true);
            return;
        }
        began = System.currentTimeMillis();
        TextView clock = text(VoicePlan.clock(0), 22, true);
        clock.setGravity(Gravity.CENTER);
        LinearLayout box = column();
        box.addView(clock);
        TextView hint = text(a.getString(R.string.voice_hint), 15, false);
        hint.setPadding(0, dp(12), 0, 0);
        box.addView(hint);
        dialog = new AlertDialog.Builder(a)
                .setTitle(R.string.voice_recording)
                .setView(box)
                .setPositiveButton(R.string.voice_stop, null)
                .setNegativeButton(R.string.dialog_cancel, (d, w) -> cancel())
                .setOnCancelListener(d -> cancel())
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> finishRecording());
        // Klaar groen, Annuleren rood (Dio, 2026-12-18), net als in de PWA.
        Button done = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        done.setBackgroundTintList(android.content.res.ColorStateList.valueOf(a.getColor(R.color.voice_done)));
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
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(a.getColor(R.color.overdue));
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

    /** Annuleren tijdens het opnemen of wachten: niets versturen, niets bewaren. */
    private void cancel() {
        attempt++;
        stopRecorder();
        deleteFile();
        dismiss();
    }

    /** Stop (of de minuut is om): opname afsluiten en versturen. */
    private void finishRecording() {
        if (rec == null) return;
        boolean ok = stopRecorder();
        if (!ok || file == null || !file.exists() || file.length() == 0) {
            deleteFile();
            dismiss();
            host.status(a.getString(R.string.err_voice_empty), true);
            return;
        }
        send();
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

    private void deleteFile() {
        if (file != null && file.exists() && !file.delete()) Log.w("Tick", "voicetasks: opname niet gewist");
    }

    private void dismiss() {
        if (dialog != null && dialog.isShowing()) dialog.dismiss();
        dialog = null;
    }

    private void send() {
        dismiss();
        int mine = ++attempt;
        dialog = new AlertDialog.Builder(a)
                .setTitle(R.string.voice_working)
                .setMessage(R.string.voice_working_text)
                .setNegativeButton(R.string.dialog_cancel, (d, w) -> cancel())
                .setOnCancelListener(d -> cancel())
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
        File f = file;
        Context app = a.getApplicationContext();
        new Thread(LegacyTasks.pin(mark, () -> {
            LegacyTasks.Reply res = null;
            try {
                byte[] data = Files.readAllBytes(f.toPath());
                res = LegacyTasks.of(app).upload("/api/voice/tasks", VoicePlan.CONTENT_TYPE, data, 10_000, 90_000);
            } catch (IOException e) {
                Log.w("Tick", "voicetasks: opname niet te lezen", e);
            } finally {
                if (!f.delete()) Log.w("Tick", "voicetasks: opname niet gewist");
            }
            final LegacyTasks.Reply answer = res;
            ui.post(() -> {
                if (mine != attempt || a.isFinishing() || a.isDestroyed()) return;
                dismiss();
                if (answer == null || answer.status == LegacyTasks.Answer.OFFLINE || answer.status == LegacyTasks.Answer.NO_ACCOUNT) {
                    // Geen antwoord: geen login, of geen verbinding.
                    boolean noKey = answer != null && answer.status == LegacyTasks.Answer.NO_ACCOUNT;
                    host.status(a.getString(noKey ? R.string.nat_error_no_key : R.string.voice_offline), true);
                    return;
                }
                if (answer.getOk()) preview(VoicePlan.parse(answer.body));
                else failed(answer);
            });
        })).start();
    }

    /** Een foutantwoord van de server in woorden, in de taal van de app (op de sleutel, niet op de servertekst). */
    private void failed(LegacyTasks.Reply res) {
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
                    button.setVisibility(View.GONE);
                } else msg = a.getString(R.string.err_voice_ai_failed);
        }
        host.status(msg, true);
    }

    /** Eén rij in de voorbeeldlijst: vinkje en titel. */
    private static final class Row {
        final CheckBox on;
        final EditText title;

        Row(CheckBox on, EditText title) {
            this.on = on;
            this.title = title;
        }

        boolean keep() {
            return on.isChecked() && !title.getText().toString().trim().isEmpty();
        }
    }

    /** De voorbeeldlijst. Niets wordt aangemaakt tot je op Toevoegen tikt. */
    private void preview(VoicePlan.Answer answer) {
        LinearLayout box = column();
        if (!answer.transcript.isEmpty()) {
            TextView heard = text(a.getString(R.string.nat_voice_heard, answer.transcript), 14, false);
            heard.setTextColor(a.getColor(R.color.widget_muted));
            heard.setPadding(0, 0, 0, dp(8));
            box.addView(heard);
        }
        DateTimeFormatter when = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.getDefault());
        List<Row> tops = new ArrayList<>();
        List<List<Row>> subs = new ArrayList<>();
        for (VoicePlan.Task t : answer.tasks) {
            Row row = row(t.title, false);
            tops.add(row);
            box.addView(rowView(row, 0));
            List<String> meta = new ArrayList<>();
            if (t.remindAt != null) meta.add(when.format(Instant.parse(t.remindAt).atZone(ZoneId.systemDefault())));
            if (t.list != null) meta.add(a.getString(R.string.voice_in_list, t.list));
            if (!meta.isEmpty()) {
                TextView m = text(String.join(" · ", meta), 13, false);
                m.setTextColor(a.getColor(R.color.widget_muted));
                m.setPadding(dp(40), 0, 0, dp(4));
                box.addView(m);
            }
            List<Row> mine = new ArrayList<>();
            for (String s : t.subtasks) {
                Row sub = row(s, true);
                mine.add(sub);
                box.addView(rowView(sub, dp(32)));
            }
            subs.add(mine);
        }
        ScrollView scroll = new ScrollView(a);
        scroll.addView(box);
        AlertDialog.Builder b = new AlertDialog.Builder(a)
                .setTitle(answer.tasks.isEmpty() ? R.string.voice_none : R.string.voice_preview)
                .setView(scroll)
                .setNegativeButton(R.string.dialog_cancel, null);
        if (!answer.tasks.isEmpty()) b.setPositiveButton(R.string.nat_voice_add, (d, w) -> create(answer, tops, subs));
        dialog = b.create();
        dialog.show();
        if (answer.tasks.isEmpty()) return;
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

    private Row row(String title, boolean sub) {
        CheckBox on = new CheckBox(a);
        on.setChecked(true);
        on.setButtonTintList(a.getColorStateList(R.color.accent));
        on.setContentDescription(a.getString(R.string.voice_keep));
        EditText t = new EditText(a);
        t.setText(title);
        t.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        t.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(VoicePlan.MAX_TITLE)});
        t.setTextSize(sub ? 15 : 16);
        t.setContentDescription(a.getString(sub ? R.string.voice_subtask : R.string.voice_title));
        t.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        return new Row(on, t);
    }

    private LinearLayout rowView(Row r, int indent) {
        LinearLayout line = new LinearLayout(a);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(indent, 0, 0, 0);
        line.addView(r.on);
        line.addView(r.title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return line;
    }

    /**
     * Toevoegen: de aangevinkte taken (met hun aangevinkte subtaken) naar de gegevenslaag, zoals een getypte taak. Op
     * een eigen thread (de database); daarna hoort de popup hoeveel hoofdtaken er bij zijn gekomen.
     */
    private void create(VoicePlan.Answer answer, List<Row> tops, List<List<Row>> subs) {
        List<VoicePlan.Choice> choices = new ArrayList<>();
        for (int i = 0; i < tops.size(); i++) {
            Row r = tops.get(i);
            if (!r.keep()) continue;
            List<String> kept = new ArrayList<>();
            for (Row s : subs.get(i)) if (s.keep()) kept.add(s.title.getText().toString());
            choices.add(new VoicePlan.Choice(answer.tasks.get(i), r.title.getText().toString(), kept));
        }
        final String fallback = host.fallbackList();
        final Context app = a.getApplicationContext();
        new Thread(LegacyTasks.pin(mark, () -> {
            int n = -1;
            try {
                n = store(LegacyTasks.of(app), VoicePlan.creates(choices, fallback, () -> UUID.randomUUID().toString()));
                if (n > 0) TaskWidgetProvider.updateAll(app);
            } catch (Exception e) {
                Log.w("Tick", "voicetasks: toevoegen mislukt", e);
            }
            final int added = n;
            ui.post(() -> {
                if (a.isDestroyed()) return;
                if (added > 0) host.added(a.getString(R.string.voice_added, String.valueOf(added)));
                else host.status(a.getString(R.string.nat_quick_failed, a.getString(R.string.nat_error_no_key)), true);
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
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        return box;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(a.getColor(R.color.widget_text));
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }
}
