package dev.omalauncher.widgets.runtime

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.structuralEqualityPolicy
import dev.omalauncher.widgets.lang.Builtins
import dev.omalauncher.widgets.lang.SlotMember
import dev.omalauncher.widgets.lang.Value

internal class SlotMemberStates(
    members: List<SlotMember>,
    private val readSlot: (Int) -> Value,
) {
    private val states = members.associateWith { member ->
        derivedStateOf(structuralEqualityPolicy()) { value(member) }
    }

    private fun value(member: SlotMember): Value = Builtins.member(readSlot(member.slot), member.field)

    fun read(member: SlotMember): Value = states[member]?.value ?: value(member)
}
