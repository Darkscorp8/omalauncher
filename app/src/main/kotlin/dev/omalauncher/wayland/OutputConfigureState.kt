package dev.omalauncher.wayland

internal class OutputConfigureState {
    private var previous: List<OutputInfo>? = null

    fun <T> apply(outputs: List<OutputInfo>, configure: (Boolean) -> T): T {
        val force = previous != outputs
        previous = null
        val result = configure(force)
        previous = outputs
        return result
    }
}
