package nl.detussenpartij.tick;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

public class VoicePlanTest {
    private static Supplier<String> ids() {
        int[] n = {0};
        return () -> "id" + (++n[0]);
    }

    @Test
    public void parsesTasksSubtasksDatesAndLists() {
        VoicePlan.Answer a = VoicePlan.parse("{\"transcript\":\"verjaardag Sam: taart, slingers. Morgen bellen\",\"left\":4,"
                + "\"tasks\":[{\"title\":\"Verjaardag Sam\",\"when\":null,\"remind_at\":null,\"list\":null,\"subtasks\":[\"Taart\",\"Slingers\"]},"
                + "{\"title\":\"Bellen\",\"when\":\"morgen\",\"remind_at\":\"2026-12-19T08:00:00.000Z\",\"list\":\"Werk\",\"subtasks\":[]}]}");
        assertEquals("verjaardag Sam: taart, slingers. Morgen bellen", a.transcript);
        assertEquals(2, a.tasks.size());
        assertEquals("Verjaardag Sam", a.tasks.get(0).title);
        assertEquals(Arrays.asList("Taart", "Slingers"), a.tasks.get(0).subtasks);
        assertNull(a.tasks.get(0).remindAt);
        assertNull(a.tasks.get(0).list);
        assertEquals("2026-12-19T08:00:00Z", a.tasks.get(1).remindAt);
        assertEquals("Werk", a.tasks.get(1).list);
        assertEquals(4, a.left);
        assertEquals("without the size of the budget there is nothing to say", -1, a.leftPct());
    }

    @Test
    public void brokenOrHostileAnswersOnlyKeepCleanText() {
        assertTrue(VoicePlan.parse("geen json").tasks.isEmpty());
        assertTrue(VoicePlan.parse("{}").tasks.isEmpty());
        assertEquals(-1, VoicePlan.parse("{}").left);
        VoicePlan.Answer a = VoicePlan.parse("{\"tasks\":[{\"title\":\"  Melk\\u200B\\n halen \",\"remind_at\":\"morgen\",\"list\":7,"
                + "\"subtasks\":[\"\",5,\"Echt\"],\"id\":\"x\",\"share\":\"iedereen\"},{\"title\":\"\"},\"tekst\",{\"title\":3}],\"left\":\"veel\"}");
        assertEquals(1, a.tasks.size());
        assertEquals("Melk halen", a.tasks.get(0).title);
        assertNull(a.tasks.get(0).remindAt); // geen tijdstip: geen herinnering
        assertNull(a.tasks.get(0).list);
        assertEquals(Collections.singletonList("Echt"), a.tasks.get(0).subtasks);
        assertEquals(-1, a.left);
        assertEquals(-1, a.leftPct());
    }

    @Test
    public void saysWhatIsLeftOfTheDayBudgetBelowAQuarter() throws Exception { // zoals aiLeftText op het web
        assertEquals(12, VoicePlan.parse("{\"tasks\":[{\"title\":\"a\"}],\"left\":1250,\"budget\":10000}").leftPct());
        assertEquals(0, VoicePlan.parse("{\"left\":0,\"budget\":10000}").leftPct());
        assertEquals(-1, VoicePlan.parse("{\"left\":2500,\"budget\":10000}").leftPct());
        VoicePlan.Preview p = VoicePlan.Preview.of(VoicePlan.parse("{\"tasks\":[{\"title\":\"a\"}],\"left\":1250,\"budget\":10000}"), "Inbox");
        assertEquals("bewaard met de lijst", 12, VoicePlan.Preview.fromJson(p.toJson()).leftPct);
    }

    @Test
    public void limitsCountsAndLength() throws Exception {
        JSONArray tasks = new JSONArray();
        JSONArray subs = new JSONArray();
        for (int i = 0; i < 30; i++) subs.put("s" + i);
        StringBuilder longTitle = new StringBuilder();
        for (int i = 0; i < 700; i++) longTitle.append('a');
        for (int i = 0; i < 30; i++) tasks.put(new JSONObject().put("title", i == 0 ? longTitle.toString() : "t" + i).put("subtasks", subs));
        VoicePlan.Answer a = VoicePlan.parse(new JSONObject().put("tasks", tasks).toString());
        assertEquals(VoicePlan.MAX_TASKS, a.tasks.size());
        assertEquals(VoicePlan.MAX_SUBTASKS, a.tasks.get(0).subtasks.size());
        assertEquals(VoicePlan.MAX_TITLE, a.tasks.get(0).title.length());
    }

    @Test
    public void createsParentThenItsSubtasks() throws Exception {
        VoicePlan.Answer a = VoicePlan.parse("{\"tasks\":[{\"title\":\"Feest\",\"subtasks\":[\"Taart\",\"Slingers\"]},"
                + "{\"title\":\"Bellen\",\"remind_at\":\"2026-12-19T08:00:00Z\",\"list\":\"Werk\"},{\"title\":\"Weg\"}]}");
        List<VoicePlan.Choice> choices = new ArrayList<>();
        choices.add(new VoicePlan.Choice(a.tasks.get(0), "Feestje", Collections.singletonList("Taart"))); // Slingers uitgevinkt
        choices.add(new VoicePlan.Choice(a.tasks.get(1), "Bellen", Collections.emptyList()));
        List<VoicePlan.Create> c = VoicePlan.creates(choices, "Thuis", ids());
        assertEquals(3, c.size());
        JSONObject top = c.get(0).body;
        assertEquals(3, top.length());
        assertEquals("id1", top.getString("id"));
        assertEquals("Feestje", top.getString("title"));
        assertEquals("Thuis", top.getString("list"));
        JSONObject child = c.get(1).body;
        assertEquals(3, child.length()); // geen lijst of datum: die van de hoofdtaak geldt
        assertEquals("id2", child.getString("id"));
        assertEquals("Taart", child.getString("title"));
        assertEquals("id1", c.get(1).parentId());
        assertNull(c.get(0).parentId());
        assertEquals("Werk", c.get(2).body.getString("list"));
        assertEquals("2026-12-19T08:00:00Z", c.get(2).body.getString("remind_at"));
        assertEquals(2, VoicePlan.topLevel(c));
    }

    @Test
    public void inboxIsNotSentAndEmptyTitlesDrop() throws Exception {
        VoicePlan.Answer a = VoicePlan.parse("{\"tasks\":[{\"title\":\"Een\",\"subtasks\":[\"x\"]},{\"title\":\"Twee\"}]}");
        List<VoicePlan.Choice> choices = Arrays.asList(
                new VoicePlan.Choice(a.tasks.get(0), "  ", Collections.singletonList("x")),
                new VoicePlan.Choice(a.tasks.get(1), "Twee", Arrays.asList(" ", "y")));
        List<VoicePlan.Create> c = VoicePlan.creates(choices, WidgetFilter.INBOX, ids());
        assertEquals(2, c.size()); // de lege hoofdtaak valt weg, met zijn subtaak
        assertFalse(c.get(0).body.has("list"));
        assertEquals("y", c.get(1).title);
    }

    @Test
    public void localSubtaskHasParentAndList() throws Exception {
        VoicePlan.Answer a = VoicePlan.parse("{\"tasks\":[{\"title\":\"Feest\",\"subtasks\":[\"Taart\"]}]}");
        List<VoicePlan.Create> c = VoicePlan.creates(Collections.singletonList(
                new VoicePlan.Choice(a.tasks.get(0), "Feest", a.tasks.get(0).subtasks)), "Thuis", ids());
        JSONObject sub = VoicePlan.localTask(c.get(1), "Thuis", "2026-12-18T10:00:00Z");
        assertEquals("id1", sub.getString("parent_id"));
        assertEquals("Thuis", sub.getString("list"));
        assertTrue(VoicePlan.localTask(c.get(0), "Thuis", "2026-12-18T10:00:00Z").isNull("parent_id"));
    }

    @Test
    public void errorKeyAndVars() {
        String body = "{\"error\":\"…\",\"key\":\"err.voice_limit\",\"vars\":{\"max\":30}}";
        assertEquals("err.voice_limit", VoicePlan.errorKey(body));
        assertEquals(30, VoicePlan.errorVar(body, "max", 0));
        assertEquals("", VoicePlan.errorKey("<html>"));
        assertEquals(7, VoicePlan.errorVar("{}", "max", 7));
    }

    @Test
    public void clock() {
        assertEquals("0:00 / 1:00", VoicePlan.clock(0));
        assertEquals("0:07 / 1:00", VoicePlan.clock(7_400));
        assertEquals("1:00 / 1:00", VoicePlan.clock(75_000));
    }

    @Test
    public void thePreviewIsKeptWithWhatWasChangedInIt() throws Exception {
        VoicePlan.Answer a = VoicePlan.parse("{\"transcript\":\"party, call Sam\",\"tasks\":[{\"title\":\"Party\",\"subtasks\":[\"Cake\",\"Drinks\"]},"
                + "{\"title\":\"Call Sam\",\"remind_at\":\"2026-12-19T08:00:00Z\",\"list\":\"Work\"}]}");
        VoicePlan.Preview p = VoicePlan.Preview.of(a, "Home");
        p.items.get(0).line.title = "Birthday";
        p.items.get(0).subs.get(1).on = false;
        VoicePlan.Preview back = VoicePlan.Preview.fromJson(new JSONObject(p.toJson().toString()));
        assertEquals(p.toJson().toString(), back.toJson().toString());
        assertEquals("Birthday", back.items.get(0).line.title);
        assertFalse(back.items.get(0).subs.get(1).on);

        VoicePlan.Item party = back.items.get(0);
        List<VoicePlan.Create> creates = VoicePlan.creates(Collections.singletonList(party.choice()), back.fallback, ids());
        assertEquals(2, creates.size()); // the task and one subtask
        assertEquals("Birthday", creates.get(0).title);
        assertEquals("Home", creates.get(0).body.getString("list"));
        VoicePlan.Item sam = back.items.get(1);
        assertEquals("2026-12-19T08:00:00Z", sam.task.remindAt);
        assertEquals("Work", sam.task.list);

        sam.line.on = false;
        assertEquals(Collections.singletonList(party), back.chosen().items);
        party.line.title = "  ";
        assertTrue(back.chosen().items.isEmpty());
    }

    @Test
    public void eenTijdstipBuitenDeKalenderIsGeenHerinnering() {
        // Instant kent jaren die een datum niet kent: het voorbeeld (atZone) en Task zouden erop vastlopen.
        VoicePlan.Answer a = VoicePlan.parse("{\"tasks\":[{\"title\":\"Ver weg\",\"remind_at\":\"+1000000000-06-01T00:00:00Z\"},"
                + "{\"title\":\"Lang geleden\",\"remind_at\":\"-1000000000-06-01T00:00:00Z\"},"
                + "{\"title\":\"Bellen\",\"remind_at\":\"2026-12-19T08:00:00+02:00\"}]}");
        assertEquals(3, a.tasks.size());
        assertNull(a.tasks.get(0).remindAt);
        assertNull(a.tasks.get(1).remindAt);
        assertEquals("2026-12-19T06:00:00Z", a.tasks.get(2).remindAt);
    }
}
