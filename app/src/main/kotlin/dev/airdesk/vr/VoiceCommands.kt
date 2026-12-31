package dev.airdesk.vr

import java.text.Normalizer

/** Pure bilingual command parser. Converts one or more spoken clauses into structured VYRA actions. */
internal object VoiceCommands {
    sealed interface Command
    enum class Workspace : Command { STOP, APPS, FAVORITES, ARRANGE, UNDO, CLOSE_ALL, BACK, EXIT_CINEMA, RECENTER }
    enum class World : Command { LAKE, MOON, DUNES, FOREST, MEADOW, ROCKS, WINTER_NIGHT, OPEN_SKY, REAL }
    enum class Playback : Command { PLAY, PAUSE }
    enum class WindowAction { LEFT, RIGHT, UP, DOWN, FRONT, CLOSER, FARTHER, BIGGER, SMALLER, DOUBLE, CLOSE, CINEMA }
    enum class Side { LEFT, RIGHT, BESIDE }
    enum class TiltAction { TOWARD, AWAY, RESET }
    enum class LayoutPreset { FOCUS, CINEMA, WORK, RELAX }
    enum class NavTab { APPS, PC, WORLDS, SETTINGS, MAC }
    enum class VrSetting { HANDS, DWELL, STEREO, STICKY_WORLD }
    enum class WebAction { OPEN_URL, RELOAD, SCROLL_DOWN, SCROLL_UP, SELECT_RESULT }
    enum class DictateEditAction { DELETE_WORD, NEW_LINE, CLEAR, SEND, CANCEL }

    data class Open(val name: String) : Command
    data class Window(val action: WindowAction, val target: String? = null) : Command
    data class Search(val query: String, val youtube: Boolean) : Command
    data class Seek(val seconds: Int) : Command
    data class Speed(val rate: Float) : Command
    data class PlaceBeside(val target: String?, val reference: String, val side: Side = Side.BESIDE) : Command
    data class Tilt(val action: TiltAction, val target: String? = null) : Command
    data class Anchor(val target: String? = null) : Command
    data class WorkspaceLayout(val preset: LayoutPreset) : Command
    data class WorldAudioMute(val muted: Boolean) : Command
    data class WorldBlend(val world: World, val percent: Int? = null) : Command
    data class ImmersionStep(val delta: Int) : Command
    data class Flashlight(val enabled: Boolean) : Command
    data class Volume(val delta: Int) : Command
    data class SeekTo(val positionMs: Long) : Command
    data class VideoFormat(val format: Int) : Command
    data class NavigateTab(val tab: NavTab) : Command
    data class SettingToggle(val setting: VrSetting, val enabled: Boolean) : Command
    data class AppSearch(val query: String) : Command
    data class WebCommand(val action: WebAction, val value: String? = null, val index: Int? = null) : Command
    data class NumberMarkers(val show: Boolean) : Command
    data class PickNumber(val number: Int) : Command
    data class Dictate(val text: String) : Command
    data class DictateEdit(val action: DictateEditAction) : Command

    private val spaces = Regex("[\\s\\u200c\\u200d]+")
    private val punctuation = Regex("[,!?।॥，！？;]+|(?<![0-9০-৯]):(?!//)|:(?![0-9০-৯/])|(?<![a-z0-9০-৯])\\.|\\.(?![a-z0-9০-৯])")
    private val punctuationKeepComma = Regex("[!?।॥！？;]+|(?<![0-9০-৯]):(?!//)|:(?![0-9০-৯/])|(?<![a-z0-9০-৯])\\.|\\.(?![a-z0-9০-৯])")
    private val polite = Regex("^(?:please |vyra |ভাইরা |দয়া করে )+|(?: please| দয়া করে)$")
    private val stop = Regex(
        "(?:stop(?: listening| talking)?(?: now)?|cancel(?: that| listening)?|never mind|" +
            "থামো|থামুন|থাম|বন্ধ করো|শোনা বন্ধ করো|বাদ দাও|বাতিল করো|স্টপ|ক্যানসেল)",
    )

    fun isBangla(text: String): Boolean = text.any { it in '\u0980'..'\u09FF' }

    private fun normalize(text: String, keepCommas: Boolean = false): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase()
            .replace(spaces, " ")
            .replace(if (keepCommas) punctuationKeepComma else punctuation, " ")
            .trim()
            .replace(spaces, " ")
            .replace(polite, "")
            .trim()

    fun isStopListening(text: String): Boolean = stop.matches(normalize(text))

    private val names = mapOf(
        "you tube" to "youtube", "youtube vr" to "youtube", "ইউটিউব" to "youtube",
        "ইউ টিউব" to "youtube", "ইউটিউব ভিআর" to "youtube", "ইউটিউবটা" to "youtube", "ইউটিউবের" to "youtube",
        "ক্রোম" to "chrome", "ক্রোমকে" to "chrome", "ক্রোমটা" to "chrome",
        "গুগল ক্রোম" to "chrome", "google chrome" to "chrome",
        "ফায়ারফক্স" to "firefox", "হোয়াটসঅ্যাপ" to "whatsapp", "ফেসবুক" to "facebook",
        "টেলিগ্রাম" to "telegram", "ক্যালকুলেটর" to "calculator", "গ্যালারি" to "gallery",
        "সিনেমা" to "local cinema", "লোকাল সিনেমা" to "local cinema", "cinema" to "local cinema",
        "movie" to "local cinema", "video" to "local cinema", "ভিডিও" to "local cinema",
        "ব্রাউজার" to "browser",
    ).mapKeys { normalize(it.key) }

    fun appName(name: String): String = normalize(name).let { names[it] ?: it }

    private val worlds = mapOf(
        World.LAKE to "lake|লেক|হ্রদ|লেকের কাছে|লেকে|হ্রদে",
        World.MOON to "moon|চাঁদ|চাঁদে|চাদে",
        World.DUNES to "dunes|desert|মরুভূমি|মরুভূমিতে|বালিয়াড়ি",
        World.FOREST to "forest|woods|জঙ্গল|জঙ্গলে|বন|বনে",
        World.MEADOW to "meadow|green field|মাঠ|মাঠে|সবুজ মাঠ|সবুজ মাঠে",
        World.ROCKS to "rocks|rocky landscape|পাথর|পাথুরে জায়গা|পাথুরে জায়গাটা",
        World.WINTER_NIGHT to "winter night|শীতের রাত|শীতের রাতটা",
        World.OPEN_SKY to "open sky|sky|খোলা আকাশ|আকাশ",
        World.REAL to "real world|real surroundings|my room|passthrough|বাস্তব জগৎ|বাস্তব দুনিয়া|আমার ঘরে|ঘরে",
    ).flatMap { (world, aliases) -> aliases.split('|').map { normalize(it) to world } }.toMap()

    private val worldPrefix = Regex(
        "^(?:(?:change|set|switch) (?:the )?(?:world|environment) to |" +
            "(?:take me|go|switch|change|move|return)(?: back)? (?:to |into )?|show |open |আমাকে )?(?:the |my )?",
    )
    private val worldSuffix = Regex("(?: দেখাও| নিয়ে যাও| নিয়ে চলো| ফিরে যাও| যাও| চলো| করো)$")
    private val openPrefix = Regex("^(?:open|launch|start|খোলো|খুলো|খুলুন|ওপেন করো) (?:the )?")
    private val openSuffix = Regex(" (?:খোলো|খুলো|খুলে দাও|খুলুন|খোল|ওপেন করো|open করো|open|চালু করো)$")
    private val youtube = "(?:youtube|you tube|ইউটিউব|ইউ টিউব)"
    private val searchEnglish = Regex(
        "^(?:search|look up)(?: (?:on )?($youtube|google|the web|web))?(?: for)? (.+?)" +
            "(?: (?:on|in) ($youtube|google|the web|web))?$",
    )
    private val searchBangla = Regex(
        "^(?:($youtube|গুগল|google|ব্রাউজার)(?: ?এ|ে|তে| ?খোলো আর| ?খুলে) )?" +
            "(.+?) (?:search|সার্চ|খুঁজে বের|খোঁজ) (?:করো|করুন|করে দাও)$",
    )
    private val searchPrefix = Regex("^($youtube|গুগল|google) (?:search|সার্চ) (.+)$")
    private val appSearchRegex = Regex(
        "^(?:search(?: my)? apps for|find app) (.+)$|^অ্যাপ (?:খুঁজো|সার্চ করো) (.+)$|^(.+?) অ্যাপ (?:খুঁজো|খোঁজ)$",
    )

    private val workspace = mapOf<Command, String>(
        Workspace.APPS to "show apps|show my apps|show all apps|open apps|home|go home|return home|আমার অ্যাপগুলো দেখাও|অ্যাপগুলো দেখাও|হোমে ফিরে যাও",
        Workspace.FAVORITES to "show favorites|show my favorites|আমার পছন্দের অ্যাপগুলো দেখাও|ফেভারিট দেখাও",
        Workspace.ARRANGE to "arrange windows|arrange all windows|arrange everything|gather windows|bring everything in front of me|সব উইন্ডো সাজাও|সবগুলো আমার সামনে নিয়ে আসো",
        Workspace.UNDO to "undo|undo that|undo the last move|restore the layout|আগের অবস্থায় ফিরে যাও|আগের মতো করো|আগের জায়গায় নাও|আনডু",
        Workspace.CLOSE_ALL to "close all windows|close everything|সব উইন্ডো বন্ধ করো|সবগুলো উইন্ডো বন্ধ করো",
        Workspace.BACK to "go back|back|go back to the previous page|পিছনে যাও|পেছনে যাও|আগের পেজে যাও",
        Workspace.EXIT_CINEMA to "exit cinema mode|leave cinema mode|সিনেমা মোড থেকে বের হও|সিনেমা মোড বন্ধ করো",
        Workspace.RECENTER to "recenter|recenter view|recenter workspace|রিসেন্টার|রিসেন্টার করো",
        Playback.PLAY to "play|resume|play video|play movie|resume video|resume playback|ভিডিও চালাও|ভিডিওটা চালাও|চালাও|প্লে করো|আবার চালাও",
        Playback.PAUSE to "pause|pause video|pause movie|pause playback|pause the video|পজ করো|পজ|ভিডিও থামাও|ভিডিওটা থামাও|ভিডিও পজ করো|ভিডিওটা পজ করো|pause করো",
    ).flatMap { (command, aliases) -> aliases.split('|').map { normalize(it) to command } }.toMap()

    private val deviceAliases = mapOf<Command, String>(
        WorldAudioMute(true) to "mute world sound|mute the world sound|mute environmental sounds|mute environment sound|ওয়ার্ল্ড সাউন্ড বন্ধ করো|পরিবেশের শব্দ বন্ধ করো|শব্দ বন্ধ করো",
        WorldAudioMute(false) to "unmute world sound|unmute the world sound|bring back environmental sounds|bring back the environmental sounds|unmute environmental sounds|ওয়ার্ল্ড সাউন্ড চালু করো|পরিবেশের শব্দ চালু করো|শব্দ চালু করো",
        Volume(1) to "volume up|turn up volume|turn up the volume|increase volume|louder|আওয়াজ বাড়াও|ভলিউম বাড়াও|সাউন্ড বাড়াও",
        Volume(-1) to "volume down|turn down volume|turn down the volume|decrease volume|lower volume|quieter|আওয়াজ কমাও|ভলিউম কমাও|সাউন্ড কমাও",
        Flashlight(true) to "turn on flashlight|turn on the flashlight|flashlight on|টর্চ জ্বালাও|টর্চ অন করো|ফ্ল্যাশলাইট চালু করো",
        Flashlight(false) to "turn off flashlight|turn off the flashlight|flashlight off|টর্চ বন্ধ করো|ফ্ল্যাশলাইট বন্ধ করো",
        ImmersionStep(25) to "increase immersion|more immersion|ইমার্শন বাড়াও",
        ImmersionStep(-25) to "decrease immersion|less immersion|ইমার্শন কমাও",
        ImmersionStep(-100) to "turn off immersion|exit immersion|ইমার্শন বন্ধ করো",
        VideoFormat(0) to "switch to 2d|switch to flat|flat mode|2d mode|২ডি মোড|ফ্ল্যাট মোড",
        VideoFormat(1) to "switch to 3d|switch to 3d sbs|switch to 3d side by side|3d side by side|সিনেমা ৩ডি করো|৩ডি সাইড বাই সাইড",
        VideoFormat(2) to "switch to 3d top bottom|3d top bottom|top bottom mode|৩ডি টপ বটম",
        NavigateTab(NavTab.SETTINGS) to "open settings|show settings|show me where the settings are|সেটিংস খোলো|সেটিংস দেখাও",
        NavigateTab(NavTab.WORLDS) to "show worlds|open worlds|show environments|ওয়ার্ল্ড দেখাও|পরিবেশ দেখাও",
        NavigateTab(NavTab.PC) to "open pc|open pc screen|show pc|পিসি দেখাও|পিসি স্ক্রিন খোলো",
        NavigateTab(NavTab.MAC) to "open mac|open my mac|show my mac|show mac|আমার ম্যাক দেখাও|আমার ম্যাকটা দেখাও|ম্যাক খোলো",
        SettingToggle(VrSetting.HANDS, true) to "turn on hand tracking|enable hand tracking|হ্যান্ড ট্র্যাকিং চালু করো",
        SettingToggle(VrSetting.HANDS, false) to "turn off hand tracking|disable hand tracking|হ্যান্ড ট্র্যাকিং বন্ধ করো",
        SettingToggle(VrSetting.DWELL, true) to "turn on gaze select|enable gaze select|turn on dwell|গেজ সিলেক্ট চালু করো",
        SettingToggle(VrSetting.DWELL, false) to "turn off gaze select|disable gaze select|turn off dwell|গেজ সিলেক্ট বন্ধ করো",
        SettingToggle(VrSetting.STEREO, true) to "switch to headset mode|enable headset mode|vr headset mode|হেডসেট মোড চালু করো",
        SettingToggle(VrSetting.STEREO, false) to "switch to single view|disable headset mode|phone mode|সিঙ্গেল ভিউ চালু করো",
        SettingToggle(VrSetting.STICKY_WORLD, true) to "turn on sticky world|enable sticky world|স্টিকি ওয়ার্ল্ড চালু করো",
        SettingToggle(VrSetting.STICKY_WORLD, false) to "turn off sticky world|disable sticky world|স্টিকি ওয়ার্ল্ড বন্ধ করো",
        WorkspaceLayout(LayoutPreset.FOCUS) to "focus mode|focus layout|ফোকাস মোড|ফোকাস লেআউট",
        WorkspaceLayout(LayoutPreset.CINEMA) to "cinema layout|সিনেমা লেআউট",
        WorkspaceLayout(LayoutPreset.WORK) to "work mode|work layout|ওয়ার্ক মোড|ওয়ার্ক লেআউট",
        WorkspaceLayout(LayoutPreset.RELAX) to "relax mode|relax layout|রিল্যাক্স মোড",
        WebCommand(WebAction.RELOAD) to "reload|reload page|refresh|refresh page|রিফ্রেশ করো|রিলোড করো",
        WebCommand(WebAction.SCROLL_DOWN) to "scroll down|scroll down slowly|নিচে নামো|নিচে স্ক্রল করো",
        WebCommand(WebAction.SCROLL_UP) to "scroll up|উপরে ওঠো|উপরে স্ক্রল করো",
        NumberMarkers(true) to "show numbers|নম্বর দেখাও",
        NumberMarkers(false) to "hide numbers|নম্বর লুকাও|নম্বর বন্ধ করো",
        DictateEdit(DictateEditAction.DELETE_WORD) to "delete last word|delete the last word|শেষ শব্দটা মুছে দাও",
        DictateEdit(DictateEditAction.NEW_LINE) to "new line|new paragraph|নতুন লাইন|নতুন প্যারাগ্রাফ",
        DictateEdit(DictateEditAction.CLEAR) to "clear text|clear dictation|সব মুছে দাও",
        DictateEdit(DictateEditAction.SEND) to "send|confirm|insert text|পাঠাও|কনফার্ম করো|বসাও",
        DictateEdit(DictateEditAction.CANCEL) to "discard text|cancel typing|লেখা বাদ দাও",
    ).flatMap { (cmd, aliases) -> aliases.split('|').map { normalize(it) to cmd } }.toMap()

    private val numberWords = mapOf(
        "zero" to 0, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "fifteen" to 15, "twenty" to 20, "twenty five" to 25, "thirty" to 30,
        "forty" to 40, "forty five" to 45, "fifty" to 50, "sixty" to 60,
        "seventy five" to 75, "eighty" to 80, "ninety" to 90, "hundred" to 100, "one hundred" to 100,
        "first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5,
        "sixth" to 6, "seventh" to 7, "eighth" to 8, "ninth" to 9,
        "শূন্য" to 0, "এক" to 1, "দুই" to 2, "তিন" to 3, "চার" to 4, "পাঁচ" to 5,
        "ছয়" to 6, "সাত" to 7, "আট" to 8, "নয়" to 9, "দশ" to 10,
        "পনেরো" to 15, "বিশ" to 20, "পঁচিশ" to 25, "ত্রিশ" to 30,
        "চল্লিশ" to 40, "পঞ্চাশ" to 50, "ষাট" to 60, "পঁচাত্তর" to 75, "একশো" to 100,
        "প্রথম" to 1, "দ্বিতীয়" to 2, "তৃতীয়" to 3, "চতুর্থ" to 4, "পঞ্চম" to 5,
        "ষষ্ঠ" to 6, "সপ্তম" to 7, "অষ্টম" to 8, "নবম" to 9,
    )

    private fun parseNumber(raw: String): Int? {
        val clean = raw.trim()
        numberWords[clean]?.let { return it }
        if (clean.isNotEmpty() && clean.all { it.isDigit() }) {
            return clean.map { it.digitToInt() }.joinToString("").toIntOrNull()
        }
        return null
    }

    private val seek = Regex(
        "^(?:seek |skip |jump |ভিডিওটা |ভিডিও )?(?:(forward|fast forward|rewind|backward|back|ahead|পিছিয়ে|এগিয়ে) )?" +
            "([0-9০-৯]{1,4}|ten|twenty|thirty|sixty|দশ|বিশ|ত্রিশ|ষাট) (?:seconds?|secs?|সেকেন্ড)" +
            "(?: (forward|backward|back|ahead|পিছিয়ে|পেছনে|এগিয়ে))?(?: দাও| যাও| করো)?$",
    )
    private val seekToClock = Regex("^(?:jump|go|seek) to (\\d{1,2}:\\d{2}(?::\\d{2})?)$|^([0-9০-৯]{1,2}:[0-9০-৯]{2}) ?(?:এ|তে)? যাও$")
    private val seekToWords = Regex(
        "^(?:jump|go|seek) to (?:(\\S+) hours? )?(?:(\\S+) minutes? )?(?:(\\S+) seconds?)?$|" +
            "^(?:(\\S+) মিনিট )?(?:(\\S+) সেকেন্ড)(?:ে| এ| তে)? যাও$|^(\\S+) মিনিটে যাও$",
    )
    private val speed = Regex(
        "^(?:set |change )?(?:playback )?(?:speed|স্পিড|গতি) (?:to )?" +
            "(0[.]75|1(?:[.]0|[.]25|[.]5)?|2|দেড়|দুই|এক)(?: ?(?:x|times|গুণ))?(?: করে দাও| করো)?$",
    )

    private fun media(text: String): Command? {
        seek.matchEntire(text)?.let { match ->
            val (before, number, after) = match.destructured
            val seconds = parseNumber(number) ?: return null
            val direction = after.ifEmpty { before }
            if (seconds == 0 || (before.isNotEmpty() && after.isNotEmpty())) return null
            return when (direction) {
                "back", "backward", "rewind", "পিছিয়ে", "পেছনে" -> Seek(-seconds)
                "forward", "fast forward", "ahead", "এগিয়ে" -> Seek(seconds)
                else -> null
            }
        }
        seekToClock.matchEntire(text)?.let { match ->
            val stamp = match.groupValues[1].ifEmpty { match.groupValues[2] }
            val parts = stamp.split(':').mapNotNull(::parseNumber)
            if (parts.size == 2) return SeekTo((parts[0] * 60L + parts[1]) * 1000L)
            if (parts.size == 3) return SeekTo((parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L)
        }
        seekToWords.matchEntire(text)?.let { match ->
            val g = match.groupValues
            val hours = g[1].takeIf { it.isNotEmpty() }?.let(::parseNumber) ?: 0
            val minutes = (g[2].ifEmpty { g[4] }.ifEmpty { g[6] }).takeIf { it.isNotEmpty() }?.let(::parseNumber) ?: 0
            val seconds = (g[3].ifEmpty { g[5] }).takeIf { it.isNotEmpty() }?.let(::parseNumber) ?: 0
            if (listOf(g[1], g[2], g[3], g[4], g[5], g[6]).any { it.isNotEmpty() }) {
                val totalMs = (hours * 3600L + minutes * 60L + seconds) * 1000L
                if (totalMs > 0 || g[1].isNotEmpty() || g[2].isNotEmpty() || g[3].isNotEmpty() || g[4].isNotEmpty() || g[5].isNotEmpty() || g[6].isNotEmpty()) {
                    return SeekTo(totalMs)
                }
            }
        }
        val rate = speed.matchEntire(text)?.groupValues?.get(1) ?: return null
        return Speed(when (rate) {
            "এক" -> 1f
            "দেড়" -> 1.5f
            "দুই" -> 2f
            else -> rate.toFloat()
        })
    }

    private val blendRegex = Regex(
        "^blend (?:the )?(.+?) with (?:my )?room(?: at ([0-9]{1,3}|twenty five|fifty|seventy five|hundred|one hundred)(?: ?%| percent))?$|" +
            "^blend (?:the )?(.+?) at ([0-9]{1,3}|twenty five|fifty|seventy five|hundred|one hundred)(?: ?%| percent)$|" +
            "^রুমের সাথে (.+?) ([0-9০-৯]{1,3}|পঁচিশ|পঞ্চাশ|পঁচাত্তর|একশো)(?: ?%| শতাংশ) মেশাও$|" +
            "^(.+?) ([0-9০-৯]{1,3}|পঁচিশ|পঞ্চাশ|পঁচাত্তর|একশো)(?: ?%| শতাংশ) মেশাও$",
    )

    private fun parseBlend(text: String): WorldBlend? {
        val m = blendRegex.matchEntire(text) ?: return null
        val rawWorld = m.groupValues[1].ifEmpty { m.groupValues[3] }.ifEmpty { m.groupValues[5] }.ifEmpty { m.groupValues[7] }
        val rawPct = m.groupValues[2].ifEmpty { m.groupValues[4] }.ifEmpty { m.groupValues[6] }.ifEmpty { m.groupValues[8] }
        val world = worlds[rawWorld.trim()] ?: return null
        val pct = if (rawPct.isEmpty()) null else parseNumber(rawPct)?.coerceIn(0, 100) ?: return null
        return WorldBlend(world, pct)
    }

    private val close = Regex("^(?:close|dismiss) (.+)$|^(.+) বন্ধ (?:করো|করে দাও|করুন)$")
    private val movement = Regex(
        "^(?:move|put|place|bring|push|make|resize|shift|take) (.+?) (?:to |on |in )?(?:my |the )?" +
            "(left|right|up|down|front|center|centre|front of me|closer|nearer|farther|further|away|larger|bigger|smaller|twice as big)(?: side)?$",
    )
    private val banglaMovement = Regex(
        "^(.+?) (বামে|বাম দিকে|বামদিকে|বাঁয়ে|ডানে|ডান দিকে|ডানদিকে|উপরে|ওপরে|নিচে|সামনে|কাছে|দূরে|বড়|ছোট|" +
            "left|right|up|down|closer|bigger|smaller)(?: side)?(?: ?এ)? (?:সরাও|নিয়ে যাও|নিয়ে আসো|আনো|রাখো|করো|করে দাও|move করো|move)$",
    )
    private val banglaSideFirst = Regex(
        "^(বামে|বাম দিকে|বামদিকে|বাঁয়ে|বাম পাশে|ডানে|ডান দিকে|ডানদিকে|ডান পাশে|সামনে)(?: ?এ)? (.+?) (?:রাখো|দাও)$",
    )
    private val besideEnglish = Regex(
        "^(?:put|place|move) (.+?) (beside|next to|to the left of|on the left of|left of|to the right of|on the right of|right of) (.+)$",
    )
    private val besideBangla = Regex(
        "^(.+?)(?:কে)? (.+?)(?: এর|ের|র)? (পাশে|বাম পাশে|বামে|ডান পাশে|ডানে) (?:রাখো|বসাও|সরাও|নিয়ে যাও)$",
    )
    private val tiltRegex = Regex(
        "^tilt (?:(.+?) )?(toward me|towards me|closer|down|away|up)$|^reset (?:(.+?) )?tilt$|" +
            "^(?:(.+?) )?(?:আমার দিকে )?কাত করো$|^টিল্ট রিসেট করো$",
    )
    private val anchorRegex = Regex("^(?:keep|anchor|pin) (?:(.+?) )?here$|^(?:anchor|pin) (.+)$|^(.+?) এখানে রাখো$")
    private val directionOnly = Regex("^(?:move |make |bring |push |go )?(left|right|up|down|closer|farther|further|bigger|smaller|larger)$")
    private val cinema = Regex("^(?:enter |open |start |go into )?cinema mode$|^(?:put |take )?(.+?) (?:in|into) cinema mode$|^(?:(.+?) )?সিনেমা মোডে (?:নিয়ে যাও|চালু করো)$")
    private val targetSuffix = Regex("(?: window| ?উইন্ডো(?:টা|টি)?| ?টা| ?কে)$")
    private val fillers = Regex("^(?:the |my |এই |ওই )|(?: a little| a bit| একটু| সামান্য)$")
    private val references = setOf("it", "this", "that", "that one", "this one", "window", "screen", "এটা", "এটাকে", "এইটা", "ওটা", "উইন্ডো", "উইন্ডোটা")

    private fun resolveTarget(raw: String): String? {
        val name = raw.replace(fillers, "").trim()
        if (name in references || name.isEmpty()) return null
        val label = name.removePrefix("this ").removePrefix("that ").replace(targetSuffix, "").trim()
        return if (label in references) null else appName(label).ifEmpty { null }
    }

    private fun window(action: WindowAction, raw: String): Window = Window(action, resolveTarget(raw))

    private fun parseActionDirection(direction: String): WindowAction? = when (direction) {
        "left", "বামে", "বাম দিকে", "বামদিকে", "বাঁয়ে", "বাম পাশে" -> WindowAction.LEFT
        "right", "ডানে", "ডান দিকে", "ডানদিকে", "ডান পাশে" -> WindowAction.RIGHT
        "up", "উপরে", "ওপরে" -> WindowAction.UP
        "down", "নিচে" -> WindowAction.DOWN
        "front", "front of me", "center", "centre", "সামনে" -> WindowAction.FRONT
        "closer", "nearer", "কাছে" -> WindowAction.CLOSER
        "farther", "further", "away", "দূরে" -> WindowAction.FARTHER
        "bigger", "larger", "বড়" -> WindowAction.BIGGER
        "smaller", "ছোট" -> WindowAction.SMALLER
        "twice as big" -> WindowAction.DOUBLE
        else -> null
    }

    private fun spatial(text: String): Command? {
        close.matchEntire(text)?.let { return window(WindowAction.CLOSE, it.groupValues[1].ifEmpty { it.groupValues[2] }) }
        cinema.matchEntire(text)?.let { return window(WindowAction.CINEMA, it.groupValues[1].ifEmpty { it.groupValues[2] }) }
        besideEnglish.matchEntire(text)?.let { m ->
            val target = resolveTarget(m.groupValues[1])
            val ref = resolveTarget(m.groupValues[3]) ?: return null
            val side = when {
                "left" in m.groupValues[2] -> Side.LEFT
                "right" in m.groupValues[2] -> Side.RIGHT
                else -> Side.BESIDE
            }
            return PlaceBeside(target, ref, side)
        }
        besideBangla.matchEntire(text)?.let { m ->
            val target = resolveTarget(m.groupValues[1])
            val ref = resolveTarget(m.groupValues[2]) ?: return null
            val side = when {
                "বাম" in m.groupValues[3] -> Side.LEFT
                "ডান" in m.groupValues[3] -> Side.RIGHT
                else -> Side.BESIDE
            }
            return PlaceBeside(target, ref, side)
        }
        tiltRegex.matchEntire(text)?.let { m ->
            if (text.startsWith("reset") || text == "টিল্ট রিসেট করো") {
                return Tilt(TiltAction.RESET, resolveTarget(m.groupValues[3]))
            }
            val dir = m.groupValues[2]
            val action = if (dir == "away" || dir == "up") TiltAction.AWAY else TiltAction.TOWARD
            val target = resolveTarget(m.groupValues[1].ifEmpty { m.groupValues[4] })
            return Tilt(action, target)
        }
        anchorRegex.matchEntire(text)?.let { m ->
            return Anchor(resolveTarget(m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] }))
        }
        banglaSideFirst.matchEntire(text)?.let { m ->
            val action = parseActionDirection(m.groupValues[1]) ?: return null
            return window(action, m.groupValues[2])
        }
        val match = movement.matchEntire(text) ?: banglaMovement.matchEntire(text)
        val direction = match?.groupValues?.get(2) ?: directionOnly.matchEntire(text)?.groupValues?.get(1) ?: return null
        val action = parseActionDirection(direction) ?: return null
        return window(action, match?.groupValues?.get(1).orEmpty())
    }

    private fun search(text: String): Command? {
        appSearchRegex.matchEntire(text)?.let { m ->
            val query = m.groupValues[1].ifEmpty { m.groupValues[2] }.ifEmpty { m.groupValues[3] }.trim()
            if (query.isNotEmpty() && query.length <= 80) return AppSearch(query)
        }
        val match = searchEnglish.matchEntire(text) ?: searchBangla.matchEntire(text)
            ?: searchPrefix.matchEntire(text) ?: return null
        val first = match.groupValues[1]
        val last = match.groupValues.getOrNull(3).orEmpty()
        if (first.isNotEmpty() && last.isNotEmpty()) return null
        val provider = first.ifEmpty { last }
        val query = match.groupValues[2].trim()
        if (query.isEmpty() || query.length > 240 || query in setOf("for", "youtube", "google", "the web", "web")) return null
        if (query.startsWith("on ") || query.endsWith(" এ") || query.endsWith(" গিয়ে")) return null
        return Search(query, appName(provider) == "youtube")
    }

    private val urlRegex = Regex("^(?:go to|open|visit|browse) ((?:https?://)?[a-z0-9-]+(?:\\.[a-z0-9-]+)+(?:/\\S*)?)$")
    private val resultEnglish = Regex("^(?:play|open|click|select) (?:the )?([a-z0-9]+) (?:result|video|one|item)$")
    private val resultBangla = Regex("^(প্রথম|দ্বিতীয়|তৃতীয়|চতুর্থ|পঞ্চম|ষষ্ঠ|সপ্তম|অষ্টম|নবম|[0-9০-৯]+)(?: নম্বর)?(?:টা|টি| ভিডিওটা)? (?:চালাও|খোলো|ওপেন করো)$")
    private val numberOnly = Regex("^(?:number )?([1-9]|[১-৯]|one|two|three|four|five|six|seven|eight|nine|এক|দুই|তিন|চার|পাঁচ|ছয়|সাত|আট|নয়|প্রথম|দ্বিতীয়|তৃতীয়|চতুর্থ|পঞ্চম)(?: নম্বর(?:টা|টি)?)?$|^([1-9]|[১-৯]|এক|দুই|তিন|চার|পাঁচ|ছয়|সাত|আট|নয়) নম্বর(?:টা|টি)?$")

    private fun webOrNumber(text: String): Command? {
        urlRegex.matchEntire(text)?.let { m ->
            val raw = m.groupValues[1]
            val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
            return WebCommand(WebAction.OPEN_URL, value = url)
        }
        resultEnglish.matchEntire(text)?.let { m ->
            val idx = parseNumber(m.groupValues[1])?.takeIf { it in 1..9 } ?: return null
            return WebCommand(WebAction.SELECT_RESULT, index = idx)
        }
        resultBangla.matchEntire(text)?.let { m ->
            val idx = parseNumber(m.groupValues[1])?.takeIf { it in 1..9 } ?: return null
            return WebCommand(WebAction.SELECT_RESULT, index = idx)
        }
        numberOnly.matchEntire(text)?.let { m ->
            val raw = m.groupValues[1].ifEmpty { m.groupValues[2] }
            val idx = parseNumber(raw)?.takeIf { it in 1..9 } ?: return null
            return PickNumber(idx)
        }
        return null
    }

    private val dictatePrefix = Regex("^(?:please |vyra |ভাইরা |দয়া করে )*(?:type|dictate|write|লিখো|লিখুন|টাইপ করো)\\s+(.+)$", RegexOption.IGNORE_CASE)

    private fun parseDictation(rawText: String): Dictate? {
        val cleaned = rawText.trim().trimEnd('.', '!', '?', '।')
        val m = dictatePrefix.matchEntire(cleaned) ?: return null
        val payload = m.groupValues[1].trim()
        if (payload.isEmpty() || payload.length > 240) return null
        return Dictate(payload)
    }

    private fun parseSingle(input: String, rawText: String? = null): Command? {
        if (stop.matches(input)) return Workspace.STOP
        if (input.isBlank() || input.length > 300) return null
        if (rawText != null) parseDictation(rawText)?.let { return it }
        workspace[input]?.let { return it }
        deviceAliases[input]?.let { return it }
        search(input)?.let { return it }
        parseBlend(input)?.let { return it }
        val world = input.replace(worldPrefix, "").replace(worldSuffix, "")
        worlds[world]?.let { return it }
        worlds[world.removeSuffix(" world").removeSuffix(" environment")]?.let { return it }
        media(input)?.let { return it }
        webOrNumber(input)?.let { return it }
        spatial(input)?.let { return it }
        if (clauseSplitter.containsMatchIn(input)) return null
        val name = input.replace(openPrefix, "").replace(openSuffix, "").trim()
        if (name.isEmpty() || name == input) return null
        return Open(appName(name.removeSuffix(" app")))
    }

    fun parse(text: String): Command? {
        val input = normalize(text)
        return parseSingle(input, text)
    }

    private val compoundOpenEn = Regex("^open (.+?) and (.+?)(?: together)?$")
    private val compoundOpenBn = Regex("^(.+?) (?:আর|এবং) (.+?) একসাথে (?:খোলো|খুলো|চালু করো)$")
    private val banglaOpenPlaced = Regex("^(সামনে|বামে|বাম দিকে|বাম পাশে|ডানে|ডান দিকে|ডান পাশে) (.+?) (?:খোলো|খুলো|ওপেন করো)$")
    private val clauseSplitter = Regex("(?:,\\s*(?:and\\s+then|then|and|আর|তারপর|এরপর|এবং)|\\s+(?:and\\s+then|then|and|আর|তারপর|এরপর|এবং)|[,，])\\s*")

    private fun parseClauseSteps(clause: String): List<Command>? {
        val norm = normalize(clause)
        if (norm.isEmpty()) return null
        banglaOpenPlaced.matchEntire(norm)?.let { m ->
            val dir = parseActionDirection(m.groupValues[1]) ?: return null
            val target = resolveTarget(m.groupValues[2]) ?: return null
            return listOf(Open(target), Window(dir, target))
        }
        parseSingle(norm)?.let { return listOf(it) }
        return null
    }

    private val nonAppVerbs = setOf(
        "move", "put", "place", "close", "dismiss", "delete", "remove", "send", "pay", "reset",
        "search", "make", "take", "switch", "turn", "scroll", "play", "pause", "stop", "cancel",
        "skip", "rewind", "seek", "jump", "set", "type", "dictate", "write", "tilt", "show", "go",
    )

    /** Parses single or multi-clause instructions atomically; any unsafe/unknown clause rejects the sequence. */
    fun parseSteps(text: String): List<Command> {
        val input = normalize(text)
        if (input.isBlank() || input.length > 350) return emptyList()
        if (stop.matches(input)) return listOf(Workspace.STOP)
        parseSingle(input, text)?.let { return listOf(it) }

        val splitSource = normalize(text, keepCommas = true)
        val parts = splitSource.split(clauseSplitter).filter { it.isNotBlank() }
        if (parts.size in 2..5) {
            if (parts.any { stop.matches(normalize(it)) }) return listOf(Workspace.STOP)
            val out = ArrayList<Command>(parts.size)
            var allParsed = true
            for (part in parts) {
                val steps = parseClauseSteps(part)
                if (steps == null) {
                    allParsed = false
                    break
                }
                out.addAll(steps)
            }
            if (allParsed && out.isNotEmpty()) return out
        }

        compoundOpenEn.matchEntire(input)?.let { m ->
            val aWords = m.groupValues[1].trim().split(' ')
            val bWords = m.groupValues[2].trim().split(' ')
            if (aWords.size <= 3 && bWords.size <= 3 && (aWords + bWords).none { it in nonAppVerbs }) {
                val a = appName(m.groupValues[1])
                val b = appName(m.groupValues[2])
                if (a.isNotEmpty() && b.isNotEmpty()) return listOf(Open(a), Open(b))
            }
        }
        compoundOpenBn.matchEntire(input)?.let { m ->
            val a = appName(m.groupValues[1])
            val b = appName(m.groupValues[2])
            if (a.isNotEmpty() && b.isNotEmpty()) return listOf(Open(a), Open(b))
        }
        return emptyList()
    }
}
