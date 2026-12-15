package dev.omalauncher.wayland

class FractionalScaleManager(
    client: Client,
    id: Int,
    version: Int,
) : Resource(client, id, version) {
    override val iface = "wp_fractional_scale_manager_v1"

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        when (opcode) {
            0 -> destroy()
            1 -> {
                val newId = args.newId()
                val surface = client.get<Surface>(args.obj()) ?: return
                if (surface.fractionalScale != null) {
                    client.postError(id, 0, "wl_surface already has a fractional scale object")
                    return
                }
                val resource = client.register(FractionalScaleSurface(client, newId, version, surface))
                surface.fractionalScale = resource
                val displayId = client.server.toplevelOf(surface)?.displayId ?: 0
                resource.sendPreferredScale(client.server.outputFor(displayId).fractionalScale)
            }
        }
    }
}

class FractionalScaleSurface(
    client: Client,
    id: Int,
    version: Int,
    private val surface: Surface,
) : Resource(client, id, version) {
    override val iface = "wp_fractional_scale_v1"

    private var lastSent = -1

    fun sendPreferredScale(scale120: Int) {
        val clamped = scale120.coerceAtLeast(1)
        if (clamped == lastSent) return
        lastSent = clamped
        send(event(0).uint(clamped))
    }

    override fun request(
        opcode: Int,
        args: Args,
    ) {
        if (opcode == 0) destroy()
    }

    override fun onDestroy() {
        if (surface.fractionalScale === this) surface.fractionalScale = null
    }
}
