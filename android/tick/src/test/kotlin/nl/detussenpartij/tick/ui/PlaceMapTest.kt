package nl.detussenpartij.tick.ui

import android.Manifest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.places.PlaceMapPhase
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.Spot
import nl.detussenpartij.tick.core.places.TaskPlace
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.places.LOOK_MS
import nl.detussenpartij.tick.feature.places.LatLng
import nl.detussenpartij.tick.feature.places.PlaceHere
import nl.detussenpartij.tick.feature.places.PlaceTexts
import nl.detussenpartij.tick.screenshots.FakeMap
import nl.detussenpartij.tick.screenshots.LinesTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Picking a place on the map, and the list of favourite places in Settings: the same screen as in the web app
 * (public/map.js), with a made-up map ([FakeMap]) in place of the page. Without a map the same screen does the same work
 * (`TaskLinesTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlaceMapTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun app(lines: LinesTick, lang: String = "en", over: Screen = Screen.Destination(Dest.TASK, "passport"), width: Int = 411, height: Int = 891, act: AppStage.() -> Unit) {
        val stack = BackStack(listOf(Screen.Destination(Dest.TASKS, TaskView.All.arg), over))
        appStage(lines.tick, lang, width = width, height = height, content = { Shell(lines.tick.features, stack) }, act = act)
    }

    private fun place(lines: LinesTick, id: String = "passport"): TaskPlace? = PlaceRules.of(runBlocking { lines.tick.repo.task(id) }!!)

    private fun saved(lines: LinesTick) = runBlocking { lines.tick.repo.places.saved.first() }

    private fun AppStage.look() = rest(LOOK_MS + 200)

    @Test fun `the map is there at once, and the place under the pin is the place`() {
        for (lang in listOf("en", "nl")) {
            val lines = LinesTick(lang)
            FakeMap().run {
                use {
                    app(lines, lang) {
                        click(s(R.string.add_place))
                        assertEquals("no window before it", 1, controls.size)
                        assertTrue(all().toString(), has(s(R.string.map_search_button)) && has(s(R.string.map_my_location)) && has(s(R.string.map_favorites)))
                        for (button in listOf(R.string.map_use_place, R.string.map_add_place, R.string.map_save_favorite, R.string.map_close)) assertTrue(s(button), canClick(s(button)))
                        push(52.3, 5.4)
                        look()
                        click(s(R.string.map_use_place))
                        assertEquals(Spot(s(R.string.map_pinned_place), 52.3, 5.4, 500), place(lines)!!.first)
                    }
                }
            }
        }
    }

    @Test fun `the radius is in view at once, with the places used last under it`() {
        val lines = LinesTick("en")
        FakeMap().run {
            use {
                // The heights of a small and of a larger phone.
                for (height in listOf(731, 891)) app(lines, height = height) {
                    click(s(R.string.add_place))
                    val slider = spot(s(R.string.map_radius), last = true)
                    assertTrue("$height: the whole slider: $slider", slider.height >= 17f)
                    val use = place(s(R.string.map_use_place))
                    assertTrue("$height: above the buttons: $slider, $use", slider.bottom + 10 <= use.top)
                    assertTrue("the places used last are there: ${all()}", has(s(R.string.nat_place_recent)))
                }
            }
        }
    }

    @Test fun `a favourite goes under the pin, and a pushed map is that favourite no more`() {
        val lines = LinesTick("en")
        FakeMap().run {
            use {
                app(lines) {
                    click(s(R.string.add_place))
                    click("Home")
                    assertEquals(52.0912, pin.lat, 0.0)
                    assertEquals("its own radius", 300, metres)
                    assertTrue(isSelected("Home"))
                    push(52.2, 5.2)
                    look()
                    assertFalse(isSelected("Home"))
                    slide(s(R.string.map_radius), 800f)
                    assertEquals("the circle on the map follows", 800, metres)
                    click(s(R.string.map_use_place))
                    assertEquals(Spot(s(R.string.map_pinned_place), 52.2, 5.2, 800), place(lines)!!.first)
                }
            }
        }
    }

    @Test fun `Another place asks to move the map first, and then has both`() {
        val lines = LinesTick("en")
        FakeMap().run {
            use {
                app(lines) {
                    click(s(R.string.add_place))
                    click("Home")
                    click(s(R.string.map_add_place))
                    assertTrue(all().toString(), has(s(R.string.map_add_place_hint)))
                    assertEquals(listOf("Home"), circles.map { it.name })
                    click(s(R.string.map_add_place))
                    assertTrue(all().toString(), has(s(R.string.map_move_first)))
                    push(52.5, 5.5)
                    look()
                    click(s(R.string.map_use_places))
                    assertEquals(listOf(s(R.string.map_pinned_place), "Home"), place(lines)!!.spots.map { it.name })
                }
            }
        }
    }

    @Test fun `what was chosen and typed on the map stays when the phone is turned`() {
        val lines = LinesTick("en")
        FakeMap().run {
            use {
                app(lines) {
                    click(s(R.string.add_place))
                    push(52.3, 5.4)
                    look()
                    type(s(R.string.map_search_label), "mill lane")
                    click(s(R.string.map_save_favorite))
                    type(s(R.string.map_favorite_name), "Allotment")
                    // The new page of the map starts wherever it likes.
                    show(1.0, 1.0)
                    turn(891)
                    settle()
                    assertEquals("a map of the new screen", 2, controls.size)
                    assertEquals("back under the pin", 52.3, pin.lat, 0.0)
                    assertEquals("mill lane", text(s(R.string.map_search_label)))
                    assertEquals("Allotment", text(s(R.string.map_favorite_name)))
                    click(s(R.string.map_save))
                    assertEquals(52.3, saved(lines).single { it.name == "Allotment" }.lat, 0.0)
                }
            }
        }
    }

    @Test fun `without a connection the known places are there, with a plain word, and the map can be tried again`() {
        for ((phase, words) in listOf(PlaceMapPhase.OFFLINE to R.string.nat_place_map_offline, PlaceMapPhase.FAILED to R.string.nat_place_map_failed)) {
            val lines = LinesTick("en")
            FakeMap(phase).run {
                use {
                    app(lines) {
                        click(s(R.string.add_place))
                        settle()
                        assertTrue(all().toString(), has(s(words)))
                        assertFalse("nothing chosen, nothing to use", canClick(s(R.string.map_use_place)))
                        click("Work")
                        this@run.phase = PlaceMapPhase.SHOWN
                        click(s(R.string.render_retry))
                        settle()
                        assertFalse(all().toString(), has(s(words)))
                        assertEquals("the map opens at what was chosen meanwhile", saved(lines).single { it.name == "Work" }.lat, pin.lat, 0.0)
                        click(s(R.string.map_use_place))
                        assertEquals("Work", place(lines)!!.first.name)
                    }
                }
            }
        }
    }

    @Test fun `a new place starts where the phone is, without choosing anything`() {
        val lines = LinesTick("en")
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val real = PlaceHere.locate
        PlaceHere.locate = { LatLng(51.5, 4.5) }
        try {
            FakeMap().run {
                use {
                    app(lines) {
                        click(s(R.string.add_place))
                        settle()
                        assertEquals(51.5, pin.lat, 0.0)
                        click(s(R.string.map_close))
                        assertNull(place(lines))
                    }
                }
            }
        } finally {
            PlaceHere.locate = real
            shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    @Test fun `every button of the screen is large enough for a finger`() {
        FakeMap().run {
            use {
                app(LinesTick("en")) {
                    click(s(R.string.add_place))
                    for (name in listOf(R.string.map_search_button, R.string.map_my_location, R.string.map_on_arrive, R.string.map_use_place, R.string.map_add_place, R.string.map_save_favorite, R.string.map_close)) {
                        assertTrue("${s(name)}: ${fingerRoom(s(name))}", fingerRoom(s(name)) >= 47.9f)
                    }
                    assertTrue("Home: ${fingerRoom("Home")}", fingerRoom("Home") >= 47.9f)
                }
            }
        }
    }

    // ---------- Settings ----------

    @Test fun `Settings has the favourite places, with a new one, a change and a delete`() {
        for (lang in listOf("en", "nl")) {
            val lines = LinesTick(lang)
            val home = if (lang == "nl") "Thuis" else "Home"
            FakeMap().run {
                use {
                    app(lines, lang, Screen.Destination(Dest.SETTINGS, "placelist")) {
                        settle()
                        val texts = PlaceTexts(RuntimeEnvironment.getApplication())
                        assertTrue(all().toString(), has(home) && has(texts.radius(300)))

                        click(s(R.string.set_place_add))
                        assertEquals("the usual circle", 500, metres)
                        click(s(R.string.map_save))
                        assertTrue(all().toString(), has(s(R.string.map_name_needed)))
                        type(s(R.string.map_favorite_name), "Sanne")
                        push(52.6, 5.6)
                        look()
                        slide(s(R.string.map_radius), 250f)
                        click(s(R.string.map_save))
                        assertEquals(Spot("Sanne", 52.6, 5.6, 250), saved(lines).single { it.name == "Sanne" }.spot)
                        assertTrue("back in the list: ${all()}", has("Sanne") && has(s(R.string.set_place_add)))

                        click("${s(R.string.set_place_edit)}, Sanne")
                        assertEquals("Sanne", text(s(R.string.map_favorite_name)))
                        assertEquals(52.6, pin.lat, 0.0)
                        type(s(R.string.map_favorite_name), "Sanne thuis")
                        slide(s(R.string.map_radius), 600f)
                        turn(891)
                        settle()
                        assertEquals("Sanne thuis", text(s(R.string.map_favorite_name)))
                        click(s(R.string.map_save))
                        assertEquals(Spot("Sanne thuis", 52.6, 5.6, 600), saved(lines).single { it.name == "Sanne thuis" }.spot)

                        click("${s(R.string.set_place_edit)}, Sanne thuis")
                        click(s(R.string.map_delete))
                        assertTrue(all().toString(), has(s(R.string.map_delete_note)))
                        click(s(R.string.map_delete), last = true)
                        assertFalse(saved(lines).any { it.name == "Sanne thuis" })
                    }
                }
            }
        }
    }

    @Test fun `a favourite that cannot be saved keeps the screen open with what was typed`() {
        val lines = LinesTick("en")
        FakeMap().run {
            use {
                app(lines, over = Screen.Destination(Dest.SETTINGS, "placelist")) {
                    click(s(R.string.set_place_add))
                    type(s(R.string.map_favorite_name), "Home")
                    click(s(R.string.map_save))
                    assertTrue(all().toString(), has(s(R.string.map_favorite_exists)))
                    lines.tick.server.offline = true
                    type(s(R.string.map_favorite_name), "Shed")
                    click(s(R.string.map_save))
                    assertTrue(all().toString(), has(s(R.string.map_online_only)))
                    assertEquals("Shed", text(s(R.string.map_favorite_name)))
                }
            }
        }
    }

    @Test fun `on a phone on its side and on a tablet the map is a map, not a strip in the panel of the task`() {
        for ((width, height) in listOf(891 to 411, 800 to 1280, 1280 to 800)) {
            val lines = LinesTick("en")
            FakeMap().run {
                use {
                    app(lines, width = width, height = height) {
                        click(s(R.string.add_place))
                        assertTrue("$width x $height: the map is $size", size.width.value >= 400 && size.height.value >= 300)
                        // On a phone on its side the lower buttons are a scroll away.
                        for (button in listOfNotNull(R.string.map_search_button, R.string.map_use_place.takeIf { height > 500 }, R.string.map_close.takeIf { height > 500 })) {
                            val at = place(s(button))
                            assertTrue("$width x $height: ${s(button)} at $at", at.left >= 0 && at.right <= width && canTap(s(button)))
                        }
                    }
                }
            }
        }
    }
}
