package dev.omalauncher.node

import android.content.Context

object AssistantNode {
    init {
        System.loadLibrary("assistant_phone")
    }

    @JvmStatic external fun init(context: Context)

    @JvmStatic external fun start(
        folder: String,
        name: String,
    ): String

    @JvmStatic external fun id(
        folder: String,
        name: String,
    ): String

    @JvmStatic external fun nodes(
        folder: String,
        name: String,
    ): String

    @JvmStatic external fun addNode(
        folder: String,
        name: String,
        node: String,
        id: String,
        addresses: String,
        bluetooth: Boolean,
    )

    @JvmStatic external fun removeNode(
        folder: String,
        id: String,
    )

    @JvmStatic external fun relays(
        folder: String,
        name: String,
    ): String

    @JvmStatic external fun setRelays(
        folder: String,
        name: String,
        relays: String,
    )

    @JvmStatic external fun setWidgetSources(
        folder: String,
        name: String,
        sources: String,
    )

    @JvmStatic external fun peers(): String

    @JvmStatic external fun publish(
        name: String,
        value: String,
    )

    @JvmStatic external fun stop()
}
