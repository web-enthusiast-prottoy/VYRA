package dev.airdesk.vr

/** Metadata and outcome model shared across voice parsing, execution, and overlay feedback. */
internal object VoiceActions {
    enum class Outcome {
        COMPLETED,
        NEEDS_CLARIFICATION,
        NEEDS_CONFIRMATION,
        UNAVAILABLE,
        FAILED,
    }

    enum class Tone { NORMAL, POSITIVE, WARNING, ERROR }

    data class Spec(
        val name: String,
        val reversible: Boolean = false,
        val requiresConfirmation: Boolean = false,
        val requiresWindow: Boolean = false,
    )

    data class Result(
        val outcome: Outcome,
        val message: String,
        val tone: Tone = when (outcome) {
            Outcome.COMPLETED -> Tone.POSITIVE
            Outcome.NEEDS_CLARIFICATION, Outcome.NEEDS_CONFIRMATION -> Tone.WARNING
            Outcome.UNAVAILABLE, Outcome.FAILED -> Tone.ERROR
        },
    ) {
        val ok: Boolean get() = outcome == Outcome.COMPLETED
    }

    fun specFor(command: VoiceCommands.Command): Spec = when (command) {
        VoiceCommands.Workspace.STOP -> Spec("workspace.stop")
        VoiceCommands.Workspace.APPS -> Spec("workspace.apps")
        VoiceCommands.Workspace.FAVORITES -> Spec("workspace.favorites")
        VoiceCommands.Workspace.ARRANGE -> Spec("workspace.arrange", reversible = true, requiresWindow = true)
        VoiceCommands.Workspace.UNDO -> Spec("workspace.undo")
        VoiceCommands.Workspace.CLOSE_ALL -> Spec("workspace.close_all", requiresWindow = true)
        VoiceCommands.Workspace.BACK -> Spec("workspace.back")
        VoiceCommands.Workspace.EXIT_CINEMA -> Spec("workspace.exit_cinema", requiresWindow = true)
        VoiceCommands.Workspace.RECENTER -> Spec("device.recenter")
        is VoiceCommands.World -> Spec("world.select")
        is VoiceCommands.WorldAudioMute -> Spec("world.mute")
        is VoiceCommands.WorldBlend -> Spec("world.blend")
        is VoiceCommands.ImmersionStep -> Spec("world.immersion")
        is VoiceCommands.Flashlight -> Spec("device.flashlight")
        is VoiceCommands.Volume -> Spec("device.volume")
        is VoiceCommands.NavigateTab -> Spec("device.tab")
        is VoiceCommands.SettingToggle -> Spec("device.setting")
        is VoiceCommands.Open -> Spec("app.open")
        is VoiceCommands.AppSearch -> Spec("app.search")
        is VoiceCommands.Search -> Spec("web.search")
        is VoiceCommands.WebCommand -> when (command.action) {
            VoiceCommands.WebAction.OPEN_URL -> Spec("web.open_url")
            VoiceCommands.WebAction.RELOAD -> Spec("web.reload", requiresWindow = true)
            VoiceCommands.WebAction.SCROLL_DOWN -> Spec("web.scroll_down", requiresWindow = true)
            VoiceCommands.WebAction.SCROLL_UP -> Spec("web.scroll_up", requiresWindow = true)
            VoiceCommands.WebAction.SELECT_RESULT -> Spec("web.select_result", requiresWindow = true)
        }
        is VoiceCommands.Window -> Spec(
            name = "window.${command.action.name.lowercase()}",
            reversible = command.action != VoiceCommands.WindowAction.CLOSE &&
                command.action != VoiceCommands.WindowAction.CINEMA,
            requiresConfirmation = command.action == VoiceCommands.WindowAction.CLOSE,
            requiresWindow = true,
        )
        is VoiceCommands.PlaceBeside -> Spec("window.place_beside", reversible = true, requiresWindow = true)
        is VoiceCommands.Tilt -> Spec("window.tilt", reversible = true, requiresWindow = true)
        is VoiceCommands.Anchor -> Spec("window.anchor", requiresWindow = true)
        is VoiceCommands.WorkspaceLayout -> Spec("workspace.layout.${command.preset.name.lowercase()}", reversible = true)
        is VoiceCommands.Playback -> Spec("cinema.${command.name.lowercase()}", requiresWindow = true)
        is VoiceCommands.Seek -> Spec("cinema.seek", requiresWindow = true)
        is VoiceCommands.SeekTo -> Spec("cinema.seek_to", requiresWindow = true)
        is VoiceCommands.Speed -> Spec("cinema.speed", requiresWindow = true)
        is VoiceCommands.VideoFormat -> Spec("cinema.format", requiresWindow = true)
        is VoiceCommands.NumberMarkers -> Spec("numbers.${if (command.show) "show" else "hide"}")
        is VoiceCommands.PickNumber -> Spec("numbers.pick")
        is VoiceCommands.Dictate -> Spec("dictate.preview", requiresConfirmation = true)
        is VoiceCommands.DictateEdit -> Spec("dictate.${command.action.name.lowercase()}")
    }
}
