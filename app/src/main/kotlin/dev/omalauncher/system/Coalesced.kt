package dev.omalauncher.system

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class Coalesced(
    private val scope: CoroutineScope,
    private val work: suspend () -> Unit,
) {
    private var job: Job? = null
    private var again = false

    fun request() {
        if (job?.isActive == true) {
            again = true
            return
        }
        job =
            scope.launch {
                do {
                    again = false
                    work()
                } while (again)
            }
    }
}
