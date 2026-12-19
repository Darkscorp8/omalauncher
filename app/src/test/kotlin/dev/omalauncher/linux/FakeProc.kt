package dev.omalauncher.linux

import java.io.File

internal const val TEST_UID = 10227
internal const val PROOT_EXE = "/data/app/~~x==/dev.omalauncher-y==/lib/arm64/libproot.so"
internal const val LOADER_EXE = "/data/app/~~x==/dev.omalauncher-y==/lib/arm64/libproot-loader.so"

internal class FakeProc(
    val root: File,
) {
    private val exes = HashMap<String, String>()

    fun process(
        pid: Int,
        ppid: Int,
        tracer: Int = 0,
        uid: Int = TEST_UID,
        exe: String? = null,
        start: Long = 100L,
        comm: String = "sleep",
        argv: String? = "sleep 999",
    ) {
        val dir = File(root, "$pid").apply { mkdirs() }
        File(dir, "stat").writeText(
            "$pid ($comm) S $ppid $pid $pid 0 -1 4194560 1543 0 0 0 5 7 0 0 20 0 1 0 $start 9338880 891 18446744073709551615\n",
        )
        File(dir, "status").writeText(
            "Name:\t$comm\nState:\tS (sleeping)\nPPid:\t$ppid\nTracerPid:\t$tracer\nUid:\t$uid\t$uid\t$uid\t$uid\nVmRSS:\t    1234 kB\n",
        )
        if (argv != null) File(dir, "cmdline").writeText(argv.split(' ').joinToString("") { "$it\u0000" })
        if (exe != null) exes["$pid"] = exe
    }

    fun exe(dir: File): String? = exes[dir.name]
}
