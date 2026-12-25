package nl.detussenpartij.tick;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.regex.Pattern;

/**
 * Q-66: het rooster van "Herinner me" tekende na vegen of bladeren maar een stukje (zonder dagkop) en glitchte. Oorzaak:
 * de eigen methode heette scrollTo(float, float); computeScroll gaf de int-waarden van OverScroller door en Java koos
 * daarmee View.scrollTo(int, int), die het hele beeld (kop en al) wegschoof. Het rooster schuift alleen met eigen
 * offsets; de View zelf mag nooit scrollen.
 */
public class AgendaPickScrollTest {
    private static String source() throws Exception {
        Path p = Paths.get("src/main/java/nl/detussenpartij/tick/AgendaPickView.java");
        if (!Files.exists(p)) p = Paths.get("app").resolve(p);
        return new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
    }

    @Test
    public void viewDeclaresNoScrollToOverload() {
        for (Method m : AgendaPickView.class.getDeclaredMethods()) {
            assertFalse("AgendaPickView mag geen eigen " + m.getName() + " hebben (botst met View)",
                    m.getName().equals("scrollTo") || m.getName().equals("scrollBy"));
        }
    }

    @Test
    public void viewNeverScrollsItself() throws Exception {
        String code = source().replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\n]*", "");
        assertFalse("roep View.scrollTo/scrollBy niet aan; gebruik moveTo",
                Pattern.compile("\\bscroll(To|By)\\s*\\(").matcher(code).find());
        assertFalse("setScrollX/Y verschuift het hele beeld", Pattern.compile("\\bsetScroll[XY]\\s*\\(").matcher(code).find());
    }

    @Test
    public void flingAndPagingGoThroughMoveTo() throws Exception {
        String code = source();
        assertTrue(code.contains("moveTo(scroller.getCurrX(), scroller.getCurrY())"));
    }
}
