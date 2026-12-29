package dev.omalauncher.system

import dev.omalauncher.R
import dev.omalauncher.widgets.WidgetHealth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GuidedDiagnosticsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun baseInput(
        linuxInstalled: Boolean = true,
        linuxStopped: Boolean = false,
        setupComplete: Boolean = true,
        freeSpaceBytes: Long = 8_000_000_000L,
        widgets: List<WidgetDiagnosticItem> = emptyList(),
    ) = DiagnosticInput(
        capturedAtMs = 1_000_000L,
        appVersionName = "1.19.0",
        appVersionCode = 55,
        owlLevel = 30,
        androidSdk = 35,
        linuxInstalled = linuxInstalled,
        linuxStopped = linuxStopped,
        linuxStarting = false,
        linuxRunning = linuxInstalled && !linuxStopped,
        setupComplete = setupComplete,
        freeSpaceBytes = freeSpaceBytes,
        serviceActive = linuxInstalled && !linuxStopped,
        loadedWidgets = widgets.size,
        widgets = widgets,
    )

    @Test
    fun stoppedLinuxAndNotInstalledAreNotErrors() {
        val stopped = buildLocalReport(baseInput(linuxInstalled = true, linuxStopped = true))
        val rootfsStopped = stopped.findings.first { it.area == DiagnosticArea.ROOTFS }
        assertEquals(DiagnosticStatus.STOPPED, rootfsStopped.status)

        val noLinux = buildLocalReport(baseInput(linuxInstalled = false))
        val rootfsMissing = noLinux.findings.first { it.area == DiagnosticArea.ROOTFS }
        assertEquals(DiagnosticStatus.UNAVAILABLE, rootfsMissing.status)
    }

    @Test
    fun diagnosesAllFailureFixturesOffline() {
        val input =
            baseInput(
                setupComplete = false,
                freeSpaceBytes = 100L * 1_048_576L,
                widgets =
                    listOf(
                        WidgetDiagnosticItem("broken.owl", WidgetHealth.BROKEN, "syntax error", canRestoreRevision = true),
                    ),
            ).copy(
                setupBacklogFailed = true,
                setupBacklogError = "step failed",
                packageMetadataPresent = false,
                bridgeFailed = true,
                staleWindowCount = 2,
                failedTaskCount = 1,
                overdueResources = 1,
                gpuSupported = true,
                gpuWanted = true,
                gpuActive = false,
                deniedCapabilities = listOf("calendar"),
            )

        val report = buildLocalReport(input)
        assertEquals(DiagnosticStatus.ERROR, report.overallStatus)
        assertTrue(report.findings.any { it.area == DiagnosticArea.SETUP && it.status == DiagnosticStatus.ERROR })
        assertTrue(report.findings.any { it.area == DiagnosticArea.PACKAGES && it.status == DiagnosticStatus.ERROR })
        assertTrue(report.findings.any { it.area == DiagnosticArea.STORAGE && it.status == DiagnosticStatus.ERROR })
        assertTrue(report.findings.any { it.area == DiagnosticArea.SERVICES && it.id == "services-bridge-failed" })
        assertTrue(report.findings.any { it.area == DiagnosticArea.SERVICES && it.id == "services-stale-windows" })
        assertTrue(report.findings.any { it.area == DiagnosticArea.TASKS && it.status == DiagnosticStatus.ERROR })
        assertTrue(report.findings.any { it.area == DiagnosticArea.WIDGETS && it.status == DiagnosticStatus.ERROR })
        assertTrue(report.findings.any { it.area == DiagnosticArea.BUDGETS && it.status == DiagnosticStatus.WARNING })
        assertTrue(report.findings.any { it.area == DiagnosticArea.GPU && it.status == DiagnosticStatus.WARNING })
        assertTrue(report.findings.any { it.area == DiagnosticArea.PERMISSIONS && it.status == DiagnosticStatus.WARNING })
    }

    @Test
    fun aWidgetFindingNamesItsFileAndItsHealthAsText() {
        val widget = WidgetDiagnosticItem("broken.owl", WidgetHealth.BROKEN, null, canRestoreRevision = false)
        val finding = buildLocalReport(baseInput(widgets = listOf(widget))).findings.first { it.id == "widget-broken.owl" }
        assertEquals(DiagnosticStatus.ERROR, finding.status)
        assertEquals(diagText(R.string.diagnostics_widget_issue, "broken.owl", diagText(R.string.diagnostics_widget_health_broken)), finding.summary)
    }

    @Test
    fun deepProbeNeverStartsStoppedGuestAndHandlesTimeoutAndCancellation() =
        runBlocking {
            var probeCalled = false
            val stopped =
                runDeepProbe(installed = true, stopped = true) {
                    probeCalled = true
                    DeepProbeResult(DiagnosticStatus.OK, DiagText.Raw("ran"))
                }
            assertFalse(probeCalled)
            assertEquals(DiagnosticStatus.STOPPED, stopped.status)

            val timedOut =
                runDeepProbe(installed = true, stopped = false, timeoutMs = 20L) {
                    delay(200L)
                    DeepProbeResult(DiagnosticStatus.OK, DiagText.Raw("late"))
                }
            assertTrue(timedOut.timedOut)
            assertEquals(DiagnosticStatus.UNAVAILABLE, timedOut.status)

            val gate = CompletableDeferred<Unit>()
            var probeResult: DeepProbeResult? = null
            val job =
                launch {
                    probeResult =
                        runDeepProbe(installed = true, stopped = false, timeoutMs = 5_000L) {
                            gate.complete(Unit)
                            delay(5_000L)
                            DeepProbeResult(DiagnosticStatus.OK, DiagText.Raw("done"))
                        }
                }
            gate.await()
            job.cancel(CancellationException("user cancelled"))
            job.join()
            assertTrue(probeResult?.cancelled == true)
        }

    @Test
    fun partialRecoveryRepairsOneAndStopsAfterFailedRetry() =
        runBlocking {
            val quarantined = mutableSetOf<String>()
            var setupRetried = 0
            val ops =
                object : RecoveryOps {
                    override suspend fun retrySetupStep(): Boolean {
                        setupRetried++
                        return false
                    }

                    override fun isolateWidget(fileName: String): Boolean {
                        quarantined += fileName
                        return true
                    }

                    override suspend fun restoreWidgetRevision(fileName: String): Boolean = false

                    override fun openPermissions(): Boolean = true

                    override fun openLinuxSettings(): Boolean = true

                    override fun openActivity(): Boolean = true
                }
            val executor = RecoveryExecutor(ops)

            val widget = WidgetDiagnosticItem("bad.owl", WidgetHealth.BROKEN, "err", canRestoreRevision = true)
            val report = buildLocalReport(baseInput(setupComplete = false, widgets = listOf(widget)).copy(setupBacklogFailed = true))
            val isolateOpt = report.findings.first { it.area == DiagnosticArea.WIDGETS }.recovery.first { it.kind == RecoveryActionKind.ISOLATE_WIDGET }
            val setupOpt = report.findings.first { it.area == DiagnosticArea.SETUP }.recovery.first { it.kind == RecoveryActionKind.RETRY_SETUP_STEP }

            val isolateOutcome = executor.execute(isolateOpt)
            assertTrue(isolateOutcome.succeeded)
            assertTrue(isolateOutcome.verified)
            assertTrue("bad.owl" in quarantined)
            assertEquals(0, setupRetried)

            val firstSetupFail = executor.execute(setupOpt)
            assertFalse(firstSetupFail.succeeded)
            assertTrue(firstSetupFail.stoppedAfterFailure)
            assertEquals(1, setupRetried)

            val secondAttempt = executor.execute(setupOpt)
            assertFalse(secondAttempt.succeeded)
            assertTrue(secondAttempt.stoppedAfterFailure)
            assertEquals(1, setupRetried)
        }

    @Test
    fun restoreRecoveryDoesNotReportVerifiedWhileTheOperationIsPending() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val result = CompletableDeferred<Boolean>()
        val ops = object : RecoveryOps {
            override suspend fun retrySetupStep() = false
            override fun isolateWidget(fileName: String) = false
            override suspend fun restoreWidgetRevision(fileName: String): Boolean {
                started.complete(Unit)
                return result.await()
            }
            override fun openPermissions() = true
            override fun openLinuxSettings() = true
            override fun openActivity() = true
        }
        val option = RecoveryOption(
            "restore", RecoveryActionKind.RESTORE_WIDGET_REVISION, "bad.owl",
            DiagText.Raw("restore"), DiagText.Raw("restore revision"), requiresConfirmation = true,
        )
        val executor = RecoveryExecutor(ops)
        val operation = async { executor.execute(option) }
        started.await()
        assertFalse(operation.isCompleted)
        result.complete(false)
        val outcome = operation.await()
        assertFalse(outcome.succeeded)
        assertFalse(outcome.verified)
        assertTrue(outcome.stoppedAfterFailure)
        assertTrue(executor.execute(option).stoppedAfterFailure)
    }

    @Test
    fun dismissalsPersistThroughVersionedStorage() {
        val file = File(temp.root, DiagnosticDismissals.FILE_NAME)
        val store = DiagnosticDismissals(file)
        store.dismiss("storage-low")
        assertTrue("storage-low" in DiagnosticDismissals(file).all())

        val report = buildLocalReport(baseInput(freeSpaceBytes = 1_000L * 1_048_576L), dismissals = store.all())
        assertFalse(report.findings.any { it.id == "storage-low" })
    }

    @Test
    fun shareableReportExcludesAllPlantedSecretsAndExpiresTempFiles() {
        val secrets =
            listOf(
                "SECRET_URL=https://internal.corp.example/token=abc123",
                "SECRET_PATH=/data/user/0/dev.omalauncher/files/secret.key",
                "SECRET_CMD=curl -H Authorization:BearerXYZ",
                "SECRET_HOST=laptop.local",
                "SECRET_DEVICE=PIXEL9-SERIAL-998877",
                "SECRET_ACCOUNT=alice@example.com",
                "SECRET_NOTIF=OTP code is 445566",
                "SECRET_PROMPT=rewrite my private diary",
            )
        val input =
            baseInput(
                widgets = listOf(WidgetDiagnosticItem("secret_widget.owl", WidgetHealth.BROKEN, secrets.joinToString(" "), canRestoreRevision = false)),
            ).copy(
                linuxFailedMessage = secrets.joinToString("\n"),
                setupBacklogError = secrets.first(),
                deniedCapabilities = listOf("location"),
            )
        val report = buildLocalReport(input)
        val preview = ShareableDiagnosticsReport.buildExport(report, input)

        for (secret in secrets) {
            assertFalse("Leaked $secret", secret in preview.text)
            assertFalse("Leaked token from $secret", secret.substringAfter("=") in preview.text)
        }
        assertFalse("secret_widget.owl" in preview.text)
        assertTrue("[versions]" in preview.text)
        assertTrue("[status_summary]" in preview.text)
        assertTrue("[counts]" in preview.text)
        assertTrue("[timings]" in preview.text)

        val trimmed =
            ShareableDiagnosticsReport.buildExport(
                report,
                input,
                sections = setOf(ShareableDiagnosticsReport.ExportSection.VERSIONS),
            )
        assertTrue("[versions]" in trimmed.text)
        assertFalse("[counts]" in trimmed.text)

        val shareDir = File(temp.root, "share")
        val old = File(shareDir, "diagnostics-report-1000.txt").apply {
            parentFile?.mkdirs()
            writeText("stale")
            setLastModified(1_000L)
        }
        val fresh = ShareableDiagnosticsReport.writeTempExport(shareDir, preview.text, nowMs = 10_000_000L)
        assertFalse(old.exists())
        assertTrue(fresh.exists())
        ShareableDiagnosticsReport.deleteExportFile(fresh)
        assertFalse(fresh.exists())
    }
}
