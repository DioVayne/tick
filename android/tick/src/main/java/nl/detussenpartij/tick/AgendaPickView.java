package nl.detussenpartij.tick;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.OverScroller;
import android.widget.PopupWindow;
import android.widget.TextView;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Het rooster van "Herinner me…" (Q-55, Q-59), zoals public/agendapick.js: dagkolommen naast elkaar (3 in beeld op een
 * telefoon, 7 op een tablet), per kolom de hele dag in halve uren. Afspraken staan er gedempt in met hun titel (met twee
 * of meer agenda's in de kleur van hun agenda), de voorstellen van de planner zijn gele halve uren met een ster, een taak
 * met een herinnering staat als grijze tekst in zijn halfuur. Elk halfuur dat nog komt is te kiezen, ook tijdens een
 * afspraak. De bovenste rij (dagen) en de linker kolom (tijden) blijven staan; de rest schuift in twee richtingen.
 * Lang drukken op een afspraak (of tikken op een dagstrookje) toont de hele titel, de tijd en de agenda (Q-68).
 * Het rekenwerk staat in AgendaGrid en (tekst en plaats) AgendaLayout.
 */
final class AgendaPickView extends View {
    interface OnPick {
        void pick(long at);
    }

    private final ZoneId zone = ZoneId.systemDefault();
    private final float dp;
    private final float timeW, rowH, headBase, allDayH;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final OverScroller scroller;
    private final GestureDetector gestures;
    private final int accent, ink, muted, bg, tile, pill, tip, danger;

    private final AgendaLayout.Words words = new AgendaLayout.Words() {
        @Override public String from(String time) {
            return getContext().getString(R.string.condall_wait_from, time);
        }

        @Override public String until(String time) {
            return getContext().getString(R.string.nat_cal_until, time);
        }

        @Override public String allDay() {
            return getContext().getString(R.string.apick_allday);
        }
    };

    private long now;
    private AgendaGrid.Data data;
    private List<AgendaGrid.Task> tasks = new ArrayList<>();
    private Set<Long> tips;
    private Long picked;
    private int count;
    private List<AgendaGrid.Day> days = new ArrayList<>();
    private final List<List<AgendaGrid.Slot>> slots = new ArrayList<>();
    private final List<List<AgendaGrid.Event>> events = new ArrayList<>();
    private final List<List<AgendaGrid.Busy>> allDay = new ArrayList<>();
    private PopupWindow popup;
    private int allDayRows;
    private float sx, sy;
    private boolean placed;
    private OnPick onPick;
    private Runnable onRange;

    AgendaPickView(Context c) {
        super(c);
        dp = c.getResources().getDisplayMetrics().density;
        timeW = 46 * dp;
        rowH = 30 * dp;
        headBase = 50 * dp;
        allDayH = 16 * dp;
        accent = c.getColor(R.color.accent);
        ink = c.getColor(R.color.widget_text);
        muted = c.getColor(R.color.widget_muted);
        bg = c.getColor(R.color.widget_bg);
        tile = c.getColor(R.color.widget_tile);
        pill = c.getColor(R.color.widget_pill);
        tip = c.getColor(R.color.agenda_tip);
        danger = c.getColor(R.color.overdue);
        scroller = new OverScroller(c);
        gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) {
                scroller.forceFinished(true);
                return true;
            }

            @Override public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                moveTo(sx + dx, sy + dy);
                return true;
            }

            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                scroller.fling((int) sx, (int) sy, (int) -vx, (int) -vy, 0, (int) maxX(), 0, (int) maxY());
                postInvalidateOnAnimation();
                return true;
            }

            @Override public boolean onSingleTapUp(MotionEvent e) {
                tap(e.getX(), e.getY());
                return true;
            }

            @Override public void onLongPress(MotionEvent e) {
                longPress(e.getX(), e.getY());
            }
        });
        setContentDescription(c.getString(R.string.add_when_set));
    }

    /** Vullen: afspraken, taken, de huidige keuze (of null) en wat er gebeurt bij een tik. */
    void setData(AgendaGrid.Data d, List<AgendaGrid.Task> t, Long current, OnPick pick, Runnable range) {
        now = System.currentTimeMillis();
        data = d;
        tasks = t;
        picked = current == null ? null : current;
        onPick = pick;
        onRange = range;
        tips = AgendaGrid.tips(d.busy, now, zone);
        count = AgendaGrid.countFor(picked, now, zone);
        build();
        placed = false;
        requestLayout();
        invalidate();
    }

    private void build() {
        days = AgendaGrid.days(now, count, zone);
        slots.clear();
        events.clear();
        allDay.clear();
        allDayRows = 0;
        for (AgendaGrid.Day d : days) {
            slots.add(AgendaGrid.slots(d, data.busy, tasks, now, tips, zone));
            events.add(AgendaGrid.events(d, data.busy));
            List<AgendaGrid.Busy> titles = AgendaGrid.allDay(d, data.busy);
            allDay.add(titles);
            allDayRows = Math.max(allDayRows, Math.min(titles.size(), 2));
        }
    }

    private boolean wide() {
        return getWidth() / dp >= 600;
    }

    private float colW() {
        return Math.max((getWidth() - timeW) / (wide() ? 7 : 3), 40 * dp);
    }

    private float headH() {
        return headBase + allDayRows * allDayH;
    }

    private boolean hasMore() {
        return count < AgendaGrid.MAX_DAYS;
    }

    private float contentW() {
        return (days.size() + (hasMore() ? 1 : 0)) * colW();
    }

    private float maxX() {
        return Math.max(contentW() - (getWidth() - timeW), 0);
    }

    private float maxY() {
        return Math.max(AgendaGrid.SLOTS_PER_DAY * rowH - (getHeight() - headH()), 0);
    }

    /**
     * Het rooster verschuiven (eigen sx/sy; de View zelf schuift nooit). Bewust geen "scrollTo": met int-argumenten
     * (OverScroller) koos Java dan View.scrollTo(int, int), die het hele beeld wegschoof (Q-66).
     */
    private void moveTo(float x, float y) {
        sx = Math.max(0, Math.min(x, maxX()));
        sy = Math.max(0, Math.min(y, maxY()));
        invalidate();
        if (onRange != null) onRange.run();
    }

    /** De eerste en laatste dag die nu in beeld zijn (voor de kop "3 dec – 9 dec" op een tablet). */
    String range() {
        if (days.isEmpty() || getWidth() == 0) return "";
        int first = Math.max(0, Math.min(Math.round(sx / colW()), days.size() - 1));
        int last = Math.min(first + (wide() ? 6 : 2), days.size() - 1);
        DateTimeFormatter f = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault());
        return f.format(days.get(first).date) + " – " + f.format(days.get(last).date);
    }

    /** Een week (tablet) of drie dagen (telefoon) verder of terug. */
    void page(int dir) {
        scroller.forceFinished(true);
        scroller.startScroll((int) sx, (int) sy, (int) (dir * colW() * (wide() ? 7 : 3)), 0, 300);
        postInvalidateOnAnimation();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        if (data == null || w == 0) return;
        if (!placed) {
            // Open op de keuze (of op nu, als die voorbij is of er geen is), een uur ervoor; op een telefoon met de dag
            // ervoor nog net in beeld.
            placed = true;
            Long ahead = AgendaGrid.ahead(picked, now, days);
            int col = 0;
            if (ahead != null) for (int i = 0; i < days.size(); i++) if (ahead >= days.get(i).start && ahead < days.get(i).end) col = i;
            moveTo(Math.max(col - (wide() ? 0 : 1), 0) * colW(), AgendaGrid.openHour(ahead, now, zone) * 2 * rowH);
        } else {
            moveTo(sx, sy);
        }
    }

    @Override
    public void computeScroll() {
        if (scroller.computeScrollOffset()) {
            moveTo(scroller.getCurrX(), scroller.getCurrY());
            postInvalidateOnAnimation();
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        // Het dialoogvenster mag het vegen niet overnemen.
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        return gestures.onTouchEvent(e) || super.onTouchEvent(e);
    }

    private void tap(float x, float y) {
        if (x < timeW) return;
        int col = (int) Math.floor((x - timeW + sx) / colW());
        if (col == days.size() && hasMore()) {
            // "Meer dagen": twee weken erbij, en een kolom opschuiven zodat je ziet dat er iets bij kwam.
            count = Math.min(count + AgendaGrid.PAGE_DAYS, AgendaGrid.MAX_DAYS);
            build();
            moveTo(sx + colW(), sy);
            return;
        }
        if (col < 0 || col >= days.size()) return;
        if (y < headH()) {
            // Een dagstrookje: de hele tekst laten zien (een tik in de kop kiest nooit een tijd).
            AgendaGrid.Busy b = stripAt(col, y);
            if (b != null) showInfo(b, x, y);
            return;
        }
        int i = (int) Math.floor((y - headH() + sy) / rowH);
        if (i < 0 || i >= AgendaGrid.SLOTS_PER_DAY) return;
        AgendaGrid.Slot s = slots.get(col).get(i);
        if (s.past || onPick == null) return;
        playSoundEffect(android.view.SoundEffectConstants.CLICK);
        onPick.pick(s.at);
    }

    /** Lang drukken: op een afspraak of dagstrookje de hele titel, tijd en agenda; elders niets (kiezen is een tik). */
    private void longPress(float x, float y) {
        if (x < timeW) return;
        int col = (int) Math.floor((x - timeW + sx) / colW());
        if (col < 0 || col >= days.size()) return;
        AgendaGrid.Busy b;
        if (y < headH()) {
            b = stripAt(col, y);
        } else {
            float inCol = x - timeW + sx - col * colW();
            AgendaGrid.Event ev = AgendaLayout.eventAt(events.get(col), inCol, (y - headH() + sy) / rowH, colW(), 3 * dp);
            b = ev == null ? null : ev.busy;
        }
        if (b == null) return;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        showInfo(b, x, y);
    }

    private AgendaGrid.Busy stripAt(int col, float y) {
        List<AgendaGrid.Busy> list = allDay.get(col);
        int k = AgendaLayout.stripAt(y, headBase, allDayH, list.size());
        return k < 0 ? null : list.get(k);
    }

    /** Een klein venstertje bij de vinger met de hele titel, wanneer en de agenda; weg met een tik ergens. */
    private void showInfo(AgendaGrid.Busy b, float x, float y) {
        Context c = getContext();
        if (popup != null) popup.dismiss();
        SpannableStringBuilder s = new SpannableStringBuilder();
        String title = b.title.isEmpty() ? c.getString(R.string.cal_busy) : b.title;
        s.append(title);
        s.setSpan(new StyleSpan(Typeface.BOLD), 0, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int start = s.length();
        s.append('\n').append(AgendaLayout.when(b, zone, Locale.getDefault(), c.getString(R.string.apick_allday)));
        s.setSpan(new ForegroundColorSpan(muted), start, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        AgendaGrid.Source src = data.sources.get(b.feed);
        if (src != null) {
            String name = src.name.isEmpty() ? c.getString(R.string.nat_agenda_src_n, src.index + 1) : src.name;
            s.append('\n');
            int ns = s.length();
            s.append("■ ");
            s.setSpan(new ForegroundColorSpan(colorOf(src)), ns, ns + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            s.append(name);
        }
        if (b.info) {
            // Q-61: uit een informatieve agenda, telt niet als bezet.
            int is = s.length();
            s.append(src != null ? " · " : "\n").append(c.getString(R.string.cal_info_label));
            s.setSpan(new ForegroundColorSpan(muted), is, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        TextView tv = new TextView(c);
        tv.setText(s);
        tv.setTextColor(ink);
        tv.setTextSize(14);
        tv.setLineSpacing(2 * dp, 1f);
        int pad = (int) (12 * dp);
        tv.setPadding(pad, (int) (10 * dp), pad, (int) (10 * dp));
        tv.setMaxWidth((int) Math.min(getWidth() - 32 * dp, 320 * dp));
        GradientDrawable back = new GradientDrawable();
        back.setColor(tile);
        back.setStroke(Math.max(1, (int) dp), pill);
        back.setCornerRadius(10 * dp);
        tv.setBackground(back);
        tv.measure(MeasureSpec.makeMeasureSpec((int) Math.min(getWidth() - 32 * dp, 320 * dp), MeasureSpec.AT_MOST),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int pw = tv.getMeasuredWidth(), ph = tv.getMeasuredHeight();
        PopupWindow p = new PopupWindow(tv, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        p.setOutsideTouchable(true);
        p.setElevation(8 * dp);
        tv.setOnClickListener(v -> p.dismiss());
        int[] at = new int[2];
        getLocationInWindow(at);
        int px = (int) Math.max(16 * dp, Math.min(x - pw / 2f, getWidth() - pw - 16 * dp));
        int py = (int) (y - ph - 16 * dp);
        if (py < 0) py = (int) (y + 24 * dp);
        popup = p;
        p.showAtLocation(this, Gravity.NO_GRAVITY, at[0] + px, at[1] + py);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (popup != null) popup.dismiss();
        super.onDetachedFromWindow();
    }

    /** Afspraakblok: marge boven en onder, hoogte van een titelregel en van de tijdregel (in dp). */
    static final float EV_PAD = 3, EV_TITLE_LINE = 13, EV_TIME_LINE = 12;

    /** Hoeveel accent er in een vrij halfuur zit (de rest is de achtergrond). */
    private static final float FREE_FILL = 0.02f;

    /** De tekstkleur van een vrij halfuur: tussen blauw en grijs (overdag 40 % blauw, 's nachts 25 %). Ook voor de legenda. */
    int freeText(boolean night) {
        return mix(accent, muted, night ? 0.25f : 0.4f);
    }

    static int mix(int a, int b, float t) {
        return Color.argb(255,
                Math.round(Color.red(a) * t + Color.red(b) * (1 - t)),
                Math.round(Color.green(a) * t + Color.green(b) * (1 - t)),
                Math.round(Color.blue(a) * t + Color.blue(b) * (1 - t)));
    }

    private int sourceColor(AgendaGrid.Busy b) {
        Map<String, AgendaGrid.Source> src = data.sources;
        AgendaGrid.Source s = b == null ? null : src.get(b.feed);
        return s == null ? -1 : colorOf(s);
    }

    /** De kleur van een agenda (voor de afspraken en de legenda): zelf gekozen (Q-56/Q-70) of op volgorde. */
    int colorOf(AgendaGrid.Source s) {
        return AgendaGrid.color(s, accent);
    }

    @Override
    protected void onDraw(Canvas c) {
        if (data == null) return;
        c.drawColor(bg);
        float cw = colW(), hh = headH();
        float w = getWidth(), h = getHeight();
        long nowMs = System.currentTimeMillis();

        // Het rooster (schuift in twee richtingen), onder de kop en rechts van de tijden.
        c.save();
        c.clipRect(timeW, hh, w, h);
        c.translate(timeW - sx, hh - sy);
        int firstCol = Math.max((int) Math.floor(sx / cw), 0);
        int lastCol = Math.min((int) Math.ceil((sx + w) / cw), days.size() - 1);
        int firstRow = Math.max((int) Math.floor(sy / rowH), 0);
        int lastRow = Math.min((int) Math.ceil((sy + h) / rowH), AgendaGrid.SLOTS_PER_DAY - 1);
        line.setStrokeWidth(dp);
        for (int d = firstCol; d <= lastCol; d++) {
            float x0 = d * cw;
            AgendaGrid.Day day = days.get(d);
            if (day.wd >= 5) {
                fill.setColor(mix(tile, bg, 0.5f));
                c.drawRect(x0, 0, x0 + cw, AgendaGrid.SLOTS_PER_DAY * rowH, fill);
            }
            line.setColor(pill);
            c.drawLine(x0, 0, x0, AgendaGrid.SLOTS_PER_DAY * rowH, line);
            for (int i = firstRow; i <= lastRow; i++) {
                AgendaGrid.Slot s = slots.get(d).get(i);
                float y0 = i * rowH;
                if (i % 2 == 0) {
                    line.setColor(pill);
                    c.drawLine(x0, y0, x0 + cw, y0, line);
                }
                if (s.past) {
                    fill.setColor(mix(tile, bg, 0.8f));
                    c.drawRect(x0 + dp / 2, y0, x0 + cw, y0 + rowH, fill);
                    continue;
                }
                if (s.busy != null && !(picked != null && s.at == picked)) continue; // de afspraak tekent eroverheen
                boolean isPicked = picked != null && s.at == picked;
                boolean night = s.h < 6 || s.h >= 23;
                r.set(x0 + 3 * dp, y0 + dp, x0 + cw - 3 * dp, y0 + rowH - dp);
                int textColor;
                if (isPicked) {
                    fill.setColor(accent);
                    c.drawRoundRect(r, 6 * dp, 6 * dp, fill);
                    textColor = Color.WHITE;
                } else if (s.tip) {
                    fill.setColor(mix(tip, bg, 0.16f));
                    c.drawRoundRect(r, 6 * dp, 6 * dp, fill);
                    line.setColor(mix(tip, bg, 0.6f));
                    line.setStyle(Paint.Style.STROKE);
                    c.drawRoundRect(r, 6 * dp, 6 * dp, line);
                    line.setStyle(Paint.Style.FILL_AND_STROKE);
                    textColor = mix(tip, ink, 0.75f);
                } else {
                    // Vrij is het gewone geval: rustig, tussen grijs en blauw in (Q-59, zoals .apick-slot.free sinds Q-54),
                    // zodat afspraken en sterren opvallen. 's Nachts zonder vulling.
                    if (!night) {
                        fill.setColor(mix(accent, bg, FREE_FILL));
                        c.drawRoundRect(r, 6 * dp, 6 * dp, fill);
                    }
                    line.setColor(mix(accent, pill, night ? 0.06f : 0.08f));
                    line.setStyle(Paint.Style.STROKE);
                    c.drawRoundRect(r, 6 * dp, 6 * dp, line);
                    line.setStyle(Paint.Style.FILL_AND_STROKE);
                    textColor = freeText(night);
                }
                // Onder een afspraak ter info (Q-61, smal links) staat de tijd rechts, zodat hij leesbaar blijft.
                boolean right = !isPicked && AgendaLayout.infoIn(events.get(d), i);
                slotText(c, s, x0, y0, cw, textColor, isPicked || s.tip, right);
            }
            // Afspraken: gedempt, met een streep links (in de kleur van de agenda als er meer zijn) en de titel.
            // Ter info (Q-61) als laatste, bovenop: gestreept en lichter, smal links in zijn baan.
            for (int pass = 0; pass < 2; pass++) {
                for (AgendaGrid.Event ev : events.get(d)) {
                    if (ev.busy.info != (pass == 1)) continue;
                    float ex = x0 + AgendaLayout.laneX(ev, cw, 3 * dp);
                    float laneW = AgendaLayout.laneW(ev, cw, 3 * dp);
                    float ey = (float) (ev.top * rowH) + dp;
                    float eh = (float) (ev.len * rowH) - 2 * dp;
                    if (ey > sy + h || ey + eh < sy) continue;
                    if (ev.busy.info) drawInfo(c, ev, ex, ey, laneW, eh);
                    else drawEvent(c, ev, day, ex, ey, laneW, eh);
                }
            }
            // Halve uren tijdens een afspraak blijven te kiezen (tik), maar hun tijd staat nooit óver de afspraak (Q-68):
            // alleen rechts ernaast als daar een vrij stuk is dat breed genoeg is (bij een smalle afspraak).
            text.setTextSize(11 * dp);
            text.setTypeface(Typeface.DEFAULT);
            for (int i = firstRow; i <= lastRow; i++) {
                AgendaGrid.Slot s = slots.get(d).get(i);
                if (s.past || s.busy == null || (picked != null && s.at == picked)) continue;
                String tm = String.format(Locale.ROOT, "%02d:%02d", s.h, s.mi);
                if (!AgendaLayout.showSlotLabel(events.get(d), i, cw, 3 * dp, text.measureText(tm))) continue;
                slotText(c, s, x0, i * rowH, cw, muted, false, true);
            }
            if (d == 0) {
                float ny = (float) (nowMs - day.start) / AgendaGrid.BLOCK_MS * rowH;
                fill.setColor(danger);
                c.drawRect(x0, ny - dp, x0 + cw, ny + dp, fill);
                c.drawCircle(x0 + 3 * dp, ny, 4 * dp, fill);
            }
        }
        c.restore();

        // De kop met de dagen (schuift alleen opzij).
        fill.setColor(bg);
        c.drawRect(timeW, 0, w, hh, fill);
        c.save();
        c.clipRect(timeW, 0, w, hh);
        c.translate(timeW - sx, 0);
        DateTimeFormatter month = DateTimeFormatter.ofPattern("MMM", Locale.getDefault());
        for (int d = firstCol; d <= Math.min(lastCol + 1, days.size()); d++) {
            float x0 = d * cw;
            if (d == days.size()) {
                if (!hasMore()) break;
                r.set(x0 + 6 * dp, 8 * dp, x0 + cw - 6 * dp, headBase - 6 * dp);
                fill.setColor(mix(accent, bg, 0.1f));
                c.drawRoundRect(r, 8 * dp, 8 * dp, fill);
                text.setTextAlign(Paint.Align.CENTER);
                text.setTypeface(Typeface.DEFAULT_BOLD);
                text.setTextSize(12 * dp);
                text.setColor(accent);
                c.drawText(getContext().getString(R.string.apick_more), x0 + cw / 2, 25 * dp, text);
                text.setTypeface(Typeface.DEFAULT);
                text.setTextSize(10 * dp);
                c.drawText(getContext().getString(R.string.apick_more_sub), x0 + cw / 2, 38 * dp, text);
                text.setTextAlign(Paint.Align.LEFT);
                break;
            }
            AgendaGrid.Day day = days.get(d);
            String label = d == 0 ? getContext().getString(R.string.apick_today) : d == 1 ? getContext().getString(R.string.apick_tomorrow)
                    : day.date.getDayOfWeek().getDisplayName(TextStyle.SHORT, Locale.getDefault());
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(Typeface.DEFAULT);
            text.setTextSize(11 * dp);
            text.setColor(d == 0 ? accent : muted);
            c.drawText(label, x0 + cw / 2, 16 * dp, text);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextSize(17 * dp);
            text.setColor(d == 0 ? accent : ink);
            String num = String.valueOf(day.date.getDayOfMonth());
            c.drawText(num, x0 + cw / 2, 37 * dp, text);
            if (d == 0 || day.date.getDayOfMonth() == 1) {
                float nw = text.measureText(num);
                text.setTypeface(Typeface.DEFAULT);
                text.setTextSize(10 * dp);
                text.setTextAlign(Paint.Align.LEFT);
                text.setColor(muted);
                c.drawText(month.format(day.date), x0 + cw / 2 + nw / 2 + 3 * dp, 37 * dp, text);
            }
            text.setTextAlign(Paint.Align.LEFT);
            List<AgendaGrid.Busy> titles = allDay.get(d);
            for (int k = 0; k < Math.min(titles.size(), 2); k++) {
                float y0 = headBase + k * allDayH;
                r.set(x0 + 3 * dp, y0, x0 + cw - 3 * dp, y0 + allDayH - 2 * dp);
                AgendaGrid.Busy sb = titles.get(k);
                int sc = sourceColor(sb);
                fill.setColor(sc == -1 ? pill : mix(sc, pill, 0.1f));
                c.drawRoundRect(r, 3 * dp, 3 * dp, fill);
                if (sc != -1) {
                    // In de kleur van zijn agenda (zoals .apick-sw.srcsw): een streepje links; ter info gestippeld.
                    fill.setColor(sc);
                    if (sb.info) for (float yy = y0; yy < y0 + allDayH - 2 * dp; yy += 4 * dp) c.drawRect(r.left, yy, r.left + 3 * dp, Math.min(yy + 2 * dp, r.bottom), fill);
                    else c.drawRect(r.left, r.top, r.left + 3 * dp, r.bottom, fill);
                }
                text.setTextSize(10 * dp);
                text.setColor(sb.info ? muted : ink);
                if (sb.info) text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.ITALIC));
                String t = titles.get(k).title.isEmpty() ? getContext().getString(R.string.cal_busy) : titles.get(k).title;
                float tx = sc == -1 ? 6 * dp : 9 * dp;
                c.drawText(TextUtils.ellipsize(t, text, cw - 6 * dp - tx, TextUtils.TruncateAt.END).toString(), x0 + tx, y0 + 11 * dp, text);
                text.setTypeface(Typeface.DEFAULT);
            }
        }
        c.restore();
        line.setColor(pill);
        c.drawLine(0, hh, w, hh, line);

        // De tijden links (schuiven alleen op en neer).
        fill.setColor(bg);
        c.drawRect(0, hh, timeW, h, fill);
        c.save();
        c.clipRect(0, hh, timeW, h);
        c.translate(0, hh - sy);
        text.setTextSize(11 * dp);
        text.setTypeface(Typeface.DEFAULT);
        text.setColor(muted);
        text.setTextAlign(Paint.Align.RIGHT);
        for (int i = firstRow - firstRow % 2; i <= lastRow; i += 2) {
            c.drawText(String.format(Locale.ROOT, "%02d:00", i / 2), timeW - 6 * dp, i * rowH + 13 * dp, text);
        }
        text.setTextAlign(Paint.Align.LEFT);
        c.restore();
        line.setColor(pill);
        c.drawLine(timeW, 0, timeW, h, line);
    }

    /** Een gewone afspraak: gedempt, met een streep links in de kleur van de agenda, de titel en kort de tijd. */
    private void drawEvent(Canvas c, AgendaGrid.Event ev, AgendaGrid.Day day, float ex, float ey, float laneW, float eh) {
        int src = sourceColor(ev.busy);
        int stripe = src == -1 ? mix(muted, bg, 0.45f) : src;
        r.set(ex, ey, ex + laneW - dp, ey + eh);
        // Een lichte tint van de agendakleur (ook bij een eigen kleur): de tekst blijft in de gewone inktkleur leesbaar.
        fill.setColor(src == -1 ? pill : mix(src, pill, 0.1f));
        c.drawRoundRect(r, 4 * dp, 4 * dp, fill);
        fill.setColor(stripe);
        c.drawRect(ex, ey, ex + 3 * dp, ey + eh, fill);
        c.save();
        c.clipRect(ex + 5 * dp, ey, ex + laneW - 2 * dp, ey + eh);
        // De titel over zoveel regels als er passen (Q-68), daaronder kort de tijd ("18–19").
        String title = ev.busy.title.isEmpty() ? getContext().getString(R.string.cal_busy) : ev.busy.title;
        float avail = laneW - 9 * dp;
        AgendaLayout.Block block = AgendaLayout.block(eh, EV_PAD * dp, EV_TITLE_LINE * dp, EV_TIME_LINE * dp);
        text.setTextSize(11 * dp);
        text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setColor(ink);
        float base = ey + EV_PAD * dp + 10 * dp;
        for (String ln : AgendaLayout.wrap(title, text::measureText, avail, block.titleLines)) {
            c.drawText(ln, ex + 6 * dp, base, text);
            base += EV_TITLE_LINE * dp;
        }
        if (block.time) {
            text.setTypeface(Typeface.DEFAULT);
            text.setTextSize(10 * dp);
            text.setColor(muted);
            String span = AgendaLayout.span(ev.busy, day, zone, words);
            c.drawText(AgendaLayout.ellipsize(span, text::measureText, avail), ex + 6 * dp, base - 1 * dp, text);
        }
        c.restore();
    }

    /**
     * Een afspraak ter info (Q-61): in de kleur van zijn agenda, maar gestreept en doorzichtig met een gestippelde streep
     * links en de titel schuin en grijs, op één regel (zoals .apick-ev.info). De vrije halve uren eronder blijven kiesbaar.
     */
    private void drawInfo(Canvas c, AgendaGrid.Event ev, float ex, float ey, float laneW, float eh) {
        int src = sourceColor(ev.busy);
        int ic = src == -1 ? muted : src;
        float w = laneW - dp;
        c.save();
        r.set(ex, ey, ex + w, ey + eh);
        c.clipRect(r);
        // Schuine strepen (135°): 5 dp kleur, 5 dp niets.
        line.setColor(Color.argb(41, Color.red(ic), Color.green(ic), Color.blue(ic)));
        line.setStrokeWidth(5 * dp / 1.4142f);
        for (float k = -eh; k < w + eh; k += 10 * dp) c.drawLine(ex + k, ey, ex + k + eh, ey + eh, line);
        line.setStrokeWidth(dp);
        // Gestippelde streep links.
        fill.setColor(ic);
        for (float y = ey; y < ey + eh; y += 6 * dp) c.drawRect(ex, y, ex + 3 * dp, Math.min(y + 3 * dp, ey + eh), fill);
        String title = ev.busy.title.isEmpty() ? getContext().getString(R.string.cal_busy) : ev.busy.title;
        text.setTextSize(10 * dp);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.ITALIC));
        text.setColor(muted);
        float avail = w - 8 * dp;
        if (avail > 6 * dp) c.drawText(AgendaLayout.ellipsize(title, text::measureText, avail), ex + 5 * dp, ey + 11 * dp, text);
        text.setTypeface(Typeface.DEFAULT);
        c.restore();
    }

    /** De tijd van een halfuur (met een ster bij een voorstel) en eventueel "· taak". */
    private void slotText(Canvas c, AgendaGrid.Slot s, float x0, float y0, float cw, int color, boolean bold, boolean right) {
        text.setTextSize(11 * dp);
        text.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        text.setColor(color);
        String tm = (s.tip && !right ? "★ " : "") + String.format(Locale.ROOT, "%02d:%02d", s.h, s.mi);
        float base = y0 + rowH / 2 + 4 * dp;
        if (right) {
            text.setTextAlign(Paint.Align.RIGHT);
            c.drawText(tm, x0 + cw - 7 * dp, base, text);
            text.setTextAlign(Paint.Align.LEFT);
            return;
        }
        c.drawText(tm, x0 + 9 * dp, base, text);
        if (s.task != null) {
            float tw = text.measureText(tm) + 6 * dp;
            text.setTypeface(Typeface.DEFAULT);
            text.setColor(bold && color == Color.WHITE ? Color.WHITE : muted);
            float avail = cw - 18 * dp - tw;
            if (avail > 12 * dp) c.drawText(TextUtils.ellipsize("· " + s.task, text, avail, TextUtils.TruncateAt.END).toString(), x0 + 9 * dp + tw, base, text);
        }
    }
}
