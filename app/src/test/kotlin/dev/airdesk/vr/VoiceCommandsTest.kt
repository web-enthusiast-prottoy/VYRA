package dev.airdesk.vr

import dev.airdesk.vr.VoiceCommands.Anchor
import dev.airdesk.vr.VoiceCommands.AppSearch
import dev.airdesk.vr.VoiceCommands.Command
import dev.airdesk.vr.VoiceCommands.Dictate
import dev.airdesk.vr.VoiceCommands.DictateEdit
import dev.airdesk.vr.VoiceCommands.DictateEditAction
import dev.airdesk.vr.VoiceCommands.Flashlight
import dev.airdesk.vr.VoiceCommands.ImmersionStep
import dev.airdesk.vr.VoiceCommands.LayoutPreset
import dev.airdesk.vr.VoiceCommands.NavTab
import dev.airdesk.vr.VoiceCommands.NavigateTab
import dev.airdesk.vr.VoiceCommands.NumberMarkers
import dev.airdesk.vr.VoiceCommands.Open
import dev.airdesk.vr.VoiceCommands.PickNumber
import dev.airdesk.vr.VoiceCommands.PlaceBeside
import dev.airdesk.vr.VoiceCommands.Playback
import dev.airdesk.vr.VoiceCommands.Search
import dev.airdesk.vr.VoiceCommands.Seek
import dev.airdesk.vr.VoiceCommands.SeekTo
import dev.airdesk.vr.VoiceCommands.SettingToggle
import dev.airdesk.vr.VoiceCommands.Side
import dev.airdesk.vr.VoiceCommands.Speed
import dev.airdesk.vr.VoiceCommands.Tilt
import dev.airdesk.vr.VoiceCommands.TiltAction
import dev.airdesk.vr.VoiceCommands.VideoFormat
import dev.airdesk.vr.VoiceCommands.Volume
import dev.airdesk.vr.VoiceCommands.VrSetting
import dev.airdesk.vr.VoiceCommands.WebAction
import dev.airdesk.vr.VoiceCommands.WebCommand
import dev.airdesk.vr.VoiceCommands.Window
import dev.airdesk.vr.VoiceCommands.WindowAction
import dev.airdesk.vr.VoiceCommands.Workspace
import dev.airdesk.vr.VoiceCommands.WorkspaceLayout
import dev.airdesk.vr.VoiceCommands.World
import dev.airdesk.vr.VoiceCommands.WorldAudioMute
import dev.airdesk.vr.VoiceCommands.WorldBlend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandsTest {
    private fun expect(command: Command, vararg examples: String) {
        examples.forEach { assertEquals(it, command, VoiceCommands.parse(it)) }
    }

    @Test fun interruptionRequiresACompleteInstruction() {
        val stops = arrayOf("stop", "Stop listening!", "cancel", "থামো।", "বাদ দাও", "শোনা বন্ধ করো", "Vyra, stop.")
        expect(Workspace.STOP, *stops)
        stops.forEach { assertTrue(VoiceCommands.isStopListening(it)) }
        listOf("pause", "close this window", "ভিডিওটা থামাও", "search YouTube for stop motion").forEach {
            assertFalse(VoiceCommands.isStopListening(it))
        }
    }

    @Test fun applicationsAndAliases() {
        expect(Open("youtube"), "Open YouTube", "  OPEN   YOU TUBE. ", "ইউটিউব খোলো।", "YouTube খোলো", "ইউ টিউব খুলে দাও")
        expect(Open("youtube"), "Open the YouTube app", "ইউটিউবটা খুলো")
        expect(Open("chrome"), "Launch Chrome", "ক্রোম খোলো", "Google Chrome ওপেন করো")
        expect(Open("local cinema"), "open cinema", "লোকাল সিনেমা খোলো")
        expect(Open("my notes"), "Open My Notes")
        expect(Workspace.APPS, "Show my apps", "আমার অ্যাপগুলো দেখাও")
        expect(Workspace.FAVORITES, "Show my favorites", "আমার পছন্দের অ্যাপগুলো দেখাও")
        expect(AppSearch("camera"), "Search apps for camera", "Find app camera", "অ্যাপ খুঁজো camera")
    }

    @Test fun allWorldsHaveBilingualCommands() {
        expect(World.LAKE, "Switch to Lake", "আমাকে লেকের কাছে নিয়ে যাও")
        expect(World.MOON, "Take me to the moon", "আমাকে চাঁদে নিয়ে যাও", "চাঁদে নিয়ে চলো", "change the world to Moon")
        expect(World.DUNES, "Show the dunes", "মরুভূমি দেখাও")
        expect(World.FOREST, "Go to Forest", "জঙ্গলে নিয়ে যাও")
        expect(World.MEADOW, "Meadow", "সবুজ মাঠে নিয়ে যাও")
        expect(World.ROCKS, "Rocks", "পাথুরে জায়গাটা দেখাও")
        expect(World.WINTER_NIGHT, "Winter Night", "শীতের রাতটা দেখাও")
        expect(World.OPEN_SKY, "Open Sky", "খোলা আকাশ দেখাও")
        expect(World.REAL, "Real world", "Show my real surroundings", "আমার ঘরে ফিরে যাও")
    }

    @Test fun worldAudioImmersionAndDeviceControls() {
        expect(WorldAudioMute(true), "Mute the world sound", "পরিবেশের শব্দ বন্ধ করো")
        expect(WorldAudioMute(false), "Bring back the environmental sounds", "শব্দ চালু করো")
        expect(Volume(1), "Volume up", "Turn up the volume", "আওয়াজ বাড়াও")
        expect(Volume(-1), "Volume down", "আওয়াজ কমাও")
        expect(Flashlight(true), "Turn on the flashlight", "টর্চ জ্বালাও")
        expect(Flashlight(false), "Turn off the flashlight", "টর্চ বন্ধ করো")
        expect(WorldBlend(World.MOON, 50), "Blend the Moon with my room at fifty percent", "Blend Moon at 50%", "রুমের সাথে চাঁদ ৫০% মেশাও")
        expect(WorldBlend(World.LAKE, null), "Blend Lake with my room")
        expect(ImmersionStep(25), "Increase immersion", "ইমার্শন বাড়াও")
        expect(ImmersionStep(-25), "Decrease immersion", "ইমার্শন কমাও")
        expect(Workspace.RECENTER, "Recenter", "Recenter view", "রিসেন্টার করো")
    }

    @Test fun spatialActionsDistinguishNamesAndReferences() {
        expect(Window(WindowAction.LEFT), "Move this to my left", "এইটা left side এ নিয়ে যাও।")
        expect(Window(WindowAction.RIGHT), "Put it on the right", "এটা একটু ডানদিকে সরাও।")
        expect(Window(WindowAction.BIGGER), "Make this bigger", "Window টা একটু বড় করো।", "এটাকে বড় করো।")
        expect(Window(WindowAction.SMALLER), "Make it a little smaller", "উইন্ডোটা ছোট করো")
        expect(Window(WindowAction.CLOSER), "Bring it closer", "এটা কাছে আনো")
        expect(Window(WindowAction.DOUBLE), "Make this twice as big")
        expect(Window(WindowAction.CLOSE), "Close that one", "Close this window", "এই উইন্ডোটা বন্ধ করো")
        expect(Window(WindowAction.LEFT, "youtube"), "Move the YouTube window to the left", "ইউটিউব বামে সরাও")
        expect(Window(WindowAction.CLOSE, "chrome"), "Close Chrome", "ক্রোম বন্ধ করো")
        expect(PlaceBeside("chrome", "youtube", Side.BESIDE), "Put Chrome beside YouTube", "ক্রোমকে ইউটিউবের পাশে রাখো")
        expect(PlaceBeside(null, "youtube", Side.LEFT), "Place it to the left of YouTube")
        expect(Tilt(TiltAction.TOWARD, null), "Tilt it toward me")
        expect(Tilt(TiltAction.RESET, null), "Reset tilt", "টিল্ট রিসেট করো")
        expect(Anchor(null), "Keep this here", "Anchor this window")
        expect(WorkspaceLayout(LayoutPreset.FOCUS), "Focus mode", "ফোকাস মোড")
        expect(WorkspaceLayout(LayoutPreset.WORK), "Work layout", "ওয়ার্ক লেআউট")
        expect(Workspace.ARRANGE, "Arrange everything", "সবগুলো আমার সামনে নিয়ে আসো")
        expect(Workspace.CLOSE_ALL, "Close all windows", "সব উইন্ডো বন্ধ করো")
    }

    @Test fun navigationSettingsAndNumberedPicking() {
        expect(NavigateTab(NavTab.SETTINGS), "Open Settings", "Show me where the settings are", "সেটিংস খোলো")
        expect(NavigateTab(NavTab.WORLDS), "Show worlds", "ওয়ার্ল্ড দেখাও")
        expect(NavigateTab(NavTab.MAC), "Open my Mac", "আমার ম্যাক দেখাও")
        expect(SettingToggle(VrSetting.HANDS, true), "Turn on hand tracking", "হ্যান্ড ট্র্যাকিং চালু করো")
        expect(SettingToggle(VrSetting.STEREO, true), "Switch to headset mode")
        expect(NumberMarkers(true), "Show numbers", "নম্বর দেখাও")
        expect(NumberMarkers(false), "Hide numbers", "নম্বর লুকাও")
        expect(PickNumber(3), "Three", "3", "তিন নম্বরটা", "৩")
    }

    @Test fun undoTargetsOnlyReversibleLayoutChanges() {
        expect(Workspace.UNDO, "Undo", "Undo that.", "আগের অবস্থায় ফিরে যাও।", "আগের মতো করো")
        assertNull(VoiceCommands.parse("Undo the payment"))
    }

    @Test fun cinemaPlaybackSeekTimestampAndFormat() {
        expect(Playback.PLAY, "Play", "Resume playback", "ভিডিওটা চালাও")
        expect(Playback.PAUSE, "Pause", "ভিডিওটা থামাও", "pause করো")
        expect(Seek(-30), "rewind 30 seconds", "ভিডিওটা ত্রিশ সেকেন্ড পিছিয়ে দাও")
        expect(Seek(10), "skip forward ten seconds", "১০ সেকেন্ড এগিয়ে দাও")
        expect(SeekTo(90_000L), "Jump to 1:30", "১:৩০ এ যাও")
        expect(SeekTo(150_000L), "Jump to 2 minutes 30 seconds", "২ মিনিট ৩০ সেকেন্ডে যাও")
        expect(Speed(1.5f), "Set playback speed to 1.5x.", "স্পিড দেড় গুণ করে দাও")
        expect(VideoFormat(1), "Switch to 3D side by side", "সিনেমা ৩ডি করো")
        expect(VideoFormat(0), "Flat mode")
        expect(Window(WindowAction.CINEMA), "Enter cinema mode", "এটাকে সিনেমা মোডে নিয়ে যাও")
        expect(Workspace.EXIT_CINEMA, "Exit cinema mode", "সিনেমা মোড বন্ধ করো")
    }

    @Test fun searchBrowserAndDictation() {
        expect(Search("stop motion", true), "Search YouTube for stop motion", "Search stop motion on YouTube")
        expect(Search("কক্সবাজারের ভিডিও", true), "YouTube খোলো আর কক্সবাজারের ভিডিও সার্চ করো।")
        expect(Search("বাংলাদেশের সুন্দর জায়গার ভিডিও", true), "YouTube এ বাংলাদেশের সুন্দর জায়গার ভিডিও সার্চ করো।")
        expect(Search("weather in dhaka", false), "Search the web for weather in Dhaka")
        expect(WebCommand(WebAction.OPEN_URL, value = "https://github.com"), "Go to github.com")
        expect(WebCommand(WebAction.RELOAD), "Reload page", "রিফ্রেশ করো")
        expect(WebCommand(WebAction.SCROLL_DOWN), "Scroll down slowly", "নিচে নামো")
        expect(WebCommand(WebAction.SELECT_RESULT, index = 2), "Play the second result", "দ্বিতীয়টা চালাও")
        expect(Dictate("Hello world"), "Type Hello world.")
        expect(Dictate("আমি দশ মিনিটের মধ্যে আসছি"), "লিখো আমি দশ মিনিটের মধ্যে আসছি।")
        expect(DictateEdit(DictateEditAction.DELETE_WORD), "Delete the last word", "শেষ শব্দটা মুছে দাও")
    }

    @Test fun compoundWorkflowsAndSafetyRejection() {
        assertEquals(
            listOf(Open("youtube"), Open("chrome")),
            VoiceCommands.parseSteps("Open YouTube and Chrome together"),
        )
        assertEquals(
            listOf(Open("youtube"), Open("chrome")),
            VoiceCommands.parseSteps("ইউটিউব আর ক্রোম একসাথে খোলো"),
        )
        assertEquals(
            listOf(Seek(-30), Speed(1.5f)),
            VoiceCommands.parseSteps("ভিডিওটা ত্রিশ সেকেন্ড পিছিয়ে দাও, তারপর স্পিড দেড় গুণ করে দাও।"),
        )
        assertEquals(
            listOf(World.MOON, Open("youtube"), Window(WindowAction.FRONT, "youtube"), Window(WindowAction.RIGHT, "chrome")),
            VoiceCommands.parseSteps("আমাকে চাঁদে নিয়ে যাও, সামনে ইউটিউব খোলো, আর ডান পাশে ক্রোম রাখো।"),
        )
        assertEquals(
            listOf(Open("youtube"), Window(WindowAction.LEFT)),
            VoiceCommands.parseSteps("Open YouTube and move it left"),
        )
        assertEquals(
            listOf(Workspace.STOP),
            VoiceCommands.parseSteps("Open YouTube and stop"),
        )
        assertTrue(VoiceCommands.parseSteps("Open YouTube and delete all files").isEmpty())
    }

    @Test fun actionRegistryExposesSpecsForCommands() {
        val closeSpec = VoiceActions.specFor(Window(WindowAction.CLOSE, "youtube"))
        assertTrue(closeSpec.requiresConfirmation)
        assertEquals("window.close", closeSpec.name)
        val moveSpec = VoiceActions.specFor(Window(WindowAction.LEFT))
        assertTrue(moveSpec.reversible)
        assertFalse(moveSpec.requiresConfirmation)
    }

    @Test fun unknownOrSensitiveRequestsDoNotTriggerActions() {
        listOf("", "delete all files", "Send a message to Sam", "Open", "Search YouTube", "pay a bill",
            "reset my password", "I want to close all windows", "skip 0 seconds forward", "speed 9x",
            "search on YouTube", "rewind 30 seconds forward", "search for " + "a".repeat(250),
        ).forEach { assertNull(it, VoiceCommands.parse(it)) }
    }
}
