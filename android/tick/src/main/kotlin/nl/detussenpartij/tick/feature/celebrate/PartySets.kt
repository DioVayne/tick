package nl.detussenpartij.tick.feature.celebrate

import nl.detussenpartij.tick.core.settings.Celebration
import kotlin.random.Random

/**
 * The two sets of pictures of the party of a tick (`SETS` in public/celebrate.js): where they are on the Tick's
 * server, how long one is shown, and the names of the files. The pictures are not in the app: one is fetched when it
 * is needed (PartyPictures). PartySetsTest checks the names against public/feest/.
 */
internal enum class PartySet(val kind: Celebration, val dir: String, val ext: String, val ms: Float, val widthDp: Float, val heightDp: Float, val names: List<String>) {
    /** Critters: a coin with a little made-up animal (an SVG of the subset CoinSvg reads). */
    ANIMALS(Celebration.ANIMALS, "/feest/diertjes/", ".svg", 1700f, 104f, 104f, PartyNames.ANIMALS),

    /** Pixel party: a small pixel animation (a GIF), shown twice its size with hard pixels. */
    PIXEL(Celebration.PIXEL, "/feest/pixelpret/", ".gif", 2100f, 160f, 144f, PartyNames.PIXEL),
    ;

    /** The address of a picture on the Tick's server. */
    fun path(name: String): String = dir + name + ext

    companion object {
        /** The set of a choice, or null: confetti and "Nothing" have no pictures. */
        fun of(kind: Celebration): PartySet? = entries.firstOrNull { it.kind == kind }
    }
}

/**
 * Which picture comes next (`pick`, `next` and `last` in celebrate.js): any of the set, but not the one that was
 * shown last; and one is chosen ahead of the tick, so it can be fetched before it is needed.
 */
internal class PartyPick(private val random: Random = Random.Default) {
    private val last = HashMap<PartySet, String>()
    private val next = HashMap<PartySet, String>()

    private fun pick(set: PartySet): String {
        val names = set.names
        var name = names[random.nextInt(names.size)]
        if (name == last[set] && names.size > 1) name = names[(names.indexOf(name) + 1) % names.size]
        return name
    }

    /** The picture to fetch ahead for the next tick (`warmUp`), or null when one is waiting already. */
    @Synchronized
    fun ahead(set: PartySet): String? = if (set in next) null else pick(set).also { next[set] = it }

    /** The picture chosen ahead could not be fetched: the next tick chooses anew. */
    @Synchronized
    fun missed(set: PartySet, name: String) {
        if (next[set] == name) next.remove(set)
    }

    /** The picture of this tick: the one chosen ahead, or one chosen now. */
    @Synchronized
    fun take(set: PartySet): String = (next.remove(set) ?: pick(set)).also { last[set] = it }
}

internal object PartyNames {
    val ANIMALS = listOf(
        "abbi", "bami", "beppo", "bibi", "bing", "bink", "blib", "bloo", "boba", "bobo", "boef", "boem", "bonbi",
        "bongo", "bubba", "bubi", "bubs", "chibi", "cocu", "diffa", "dippo", "dodo", "dodu", "doez", "doni", "drom",
        "dune", "dushi", "eppo", "faye", "fien", "fip", "fizz", "flik", "floep", "flo", "fluffy", "fons", "foxy",
        "fufu", "hikku", "izzy", "jelli", "jippu", "juno", "keks", "kiki", "kippo", "kiro", "kito", "kiwi", "knis",
        "knor", "knuf", "koda", "kumo", "kweb", "lila", "lilo", "lobi", "loek", "lolly", "lulu", "lumi", "mango",
        "melo", "milu", "mimi", "miso", "misti", "mochi", "momo", "mumbo", "nemoa", "nini", "nino", "nola", "noot",
        "nori", "nova", "nubi", "nuuk", "ommi", "oona", "orbi", "ori", "pebbi", "peppi", "piplu", "pippa", "pippo",
        "pips", "plop", "pluis", "plumi", "pofu", "pogo", "polka", "pomfu", "poppy", "prul", "puck", "puddi", "pufo",
        "puki", "roro", "rumi", "rumo", "sisu", "snoet", "snuf", "soes", "spik", "sprig", "sprit", "sprok", "suki",
        "sunny", "taffy", "teff", "tico", "tinka", "tinkel", "tipi", "tobi", "tofu", "tokki", "toto", "truff", "tufo",
        "tutu", "tuuli", "twie", "uki", "veer", "wisp", "wobbi", "woezi", "wolk", "wumi", "yoyo", "yuki", "yuna",
        "zaza", "zef", "zimbo", "zino", "zippo", "zuki", "zuzu",
    )

    val PIXEL = listOf(
        "aap-breakdance", "aardbei-magic", "alien-flags", "ananas-power", "anemoon-trophy", "astronaut-moonwalk",
        "aubergine-skate", "avocado-guitar", "axolotl-trophy", "ballerina-hula", "banaan-breakdance",
        "batterij-juggle", "beer-power", "bij-mix", "bloem-power", "boek-drums", "boterham-drums", "brievenbus-skate",
        "broccoli-trophy", "burger-cheer", "cactus-skate", "cadeau-breakdance", "camera-shake", "cassette-pogo",
        "champignon-magic", "clown-skate", "clownvis-jetpack", "confetti", "corgi-pogo", "cowboy-mix",
        "cupcake-flags", "detective-tap", "dino-headbang", "discobal-flags", "disco", "dj-trophy", "dobbelsteen-mix",
        "donut-pogo", "draak-hula", "druif-tap", "duivel-tap", "eend-headbang", "eenhoorn-magic", "egel-tap",
        "ei-pogo", "elf-breakdance", "engel-guitar", "fee-trophy", "feniks-power", "flamingo-mix", "fopsnor-love",
        "giraffe-moonwalk", "haai-guitar", "hamster-drums", "held-headbang", "high-five", "ijsje-hula", "kaas-tap",
        "kabouter-skate", "kers-shake", "kikker-cheer", "kikkerprins-love", "kip-balloons", "klavertje-guitar",
        "knoflook-flags", "koala-jetpack", "koe-magic", "koffie-cheer", "kok-juggle", "kokosnoot-love",
        "konijn-skate", "koning-shake", "krab-juggle", "lamp-salto", "leeuw-trophy", "lieveheersbeestje-love",
        "lolly-breakdance", "luiaard-guitar", "maan-drums", "monster-cheer", "muis-mix", "mummie-salto",
        "narwal-shake", "ninja-balloons", "octopus-power", "olifant-shake", "oma-cheer", "opa-guitar", "orc-drums",
        "panda-salto", "papegaai-breakdance", "pauw-pogo", "peer-juggle", "pelikaan-hula", "pinguin-moonwalk",
        "piraat-drums", "piraatkapitein-jetpack", "pizza-moonwalk", "planeet-guitar", "popcorn-jetpack",
        "potlood-moonwalk", "puffin-salto", "punk-love", "radijs-shake", "radio-trophy", "raket-magic",
        "regenboog-juggle", "rekenmachine-jetpack", "ridder-salto", "robot-jetpack", "schaap-headbang",
        "schilder-breakdance", "schildpad-love", "slak-magic", "slijm-mix", "sneeuwpop-power", "sneeuwvlok-headbang",
        "spook-pogo", "sporter-pogo", "surfer-magic", "sushi-balloons", "taco-mix", "televisie-headbang",
        "theepot-tap", "tijger-love", "tomaat-salto", "tovenaar-flags", "ufo-balloons", "uil-skate",
        "vampier-moonwalk", "varken-hula", "viking-power", "vlam-moonwalk", "vleermuis-balloons", "vlinder-jetpack",
        "vogelvrij-juggle", "vos-juggle", "vuurvlieg-cheer", "walrus-flags", "walvis-drums", "wasbeer-flags",
        "watermeloen-hula", "wekker-hula", "wolk-salto", "wortel-headbang", "yeti-shake", "zebra-cheer",
        "zeemeermin-balloons", "zeester-tap", "zon-balloons",
    )
}
