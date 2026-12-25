package nl.detussenpartij.tick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * The manifest as it goes into the app: that of `:tick`, `:core`, the libraries and the preset together (so run it
 * with `-PtickPreset=play` too).
 */
class ManifestTest {
    private val app: Element by lazy { xml(File(System.getProperty("tick.manifest")!!)).all("application").single() }

    private fun xml(file: File): Element = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(file).documentElement

    private fun Element.all(tag: String): List<Element> = getElementsByTagName(tag).let { found -> List(found.length) { found.item(it) as Element } }

    private fun Element.android(name: String): String? = getAttributeNodeNS("http://schemas.android.com/apk/res/android", name)?.value

    @Test fun `nothing of the app goes into a backup or to a new phone`() {
        assertEquals("false", app.android("allowBackup"))
        val rules = app.android("dataExtractionRules")
        assertNotNull("from Android 12 allowBackup alone does not stop a copy to a new phone", rules)
        val file = xml(File("src/main/res/xml/${rules!!.removePrefix("@xml/")}.xml"))
        for (way in listOf("cloud-backup", "device-transfer")) {
            val section = file.all(way).single()
            assertEquals("$way: every domain, whole", DOMAINS.map { it to "." }, section.all("exclude").map { it.getAttribute("domain") to it.getAttribute("path") })
            assertEquals("$way: an include would be an exception to that", 0, section.all("include").size)
        }
        assertEquals("no class of our own that makes backups", null, app.android("backupAgent"))
    }

    private companion object {
        /** Every domain of the format (developer.android.com, "Back up user data with Auto Backup"). */
        val DOMAINS = listOf("root", "file", "database", "sharedpref", "external", "device_root", "device_file", "device_database", "device_sharedpref")
    }
}
