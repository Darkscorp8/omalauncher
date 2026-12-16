package dev.omalauncher.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SearchAliasesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun aliasesPersistWithVersionAndIsolateProfileKeys() {
        val file = File(temp.root, SearchAliases.FILE_NAME)
        val store = SearchAliases(file)
        store.addAlias("a:org.telegram.messenger/Main", "тг")
        store.addAlias("a:org.telegram.messenger/Main", "телега")
        store.addAlias("a:org.telegram.messenger/Main#10", "рабочий тг")

        val reloaded = SearchAliases(file)
        assertEquals(listOf("тг", "телега"), reloaded.aliasesFor("a:org.telegram.messenger/Main"))
        assertEquals(listOf("рабочий тг"), reloaded.aliasesFor("a:org.telegram.messenger/Main#10"))

        reloaded.reset()
        assertTrue(reloaded.all().isEmpty())
    }

    @Test fun savedScenariosRoundTripWithConfirmationFlags() {
        val file = File(temp.root, SavedScenarios.FILE_NAME)
        val store = SavedScenarios(file)
        store.save(SavedScenario("s1", "Update system", ScenarioKind.TERMINAL, "sudo pacman -Syu", requiresConfirm = true))
        store.save(SavedScenario("s2", "Open style", ScenarioKind.ACTION, "style", requiresConfirm = false))

        val reloaded = SavedScenarios(file)
        assertEquals(2, reloaded.list().size)
        assertTrue(reloaded.list().first { it.id == "s1" }.requiresConfirm)

        reloaded.remove("s1")
        assertEquals(listOf("s2"), reloaded.list().map { it.id })
    }

    @Test fun boundJobActivationRespectsConfirmAndDisablesStaleBindings() {
        val scenarios = SavedScenarios(File(temp.root, SavedScenarios.FILE_NAME))
        val jobStore = dev.omalauncher.jobs.JobStore(File(temp.root, "jobs"), File(temp.root, "runs"), File(temp.root, "job-state.json"))
        val askSpec = dev.omalauncher.jobs.JobSpec(id = "j1", title = "Ask Job", agent = "claude", prompt = "do work", mode = dev.omalauncher.jobs.JobMode.ASK)
        val roSpec = dev.omalauncher.jobs.JobSpec(id = "j2", title = "RO Job", agent = "claude", prompt = "read", mode = dev.omalauncher.jobs.JobMode.READ_ONLY)
        jobStore.saveFromUi(askSpec, "claude", dev.omalauncher.jobs.JobMode.ASK)
        jobStore.saveFromUi(roSpec, "claude", dev.omalauncher.jobs.JobMode.READ_ONLY)

        assertTrue(scenarios.bindApprovedJob(askSpec, approved = true))
        assertTrue(scenarios.bindApprovedJob(roSpec, approved = true))

        val s1 = scenarios.list().first { it.id == "job-j1" }
        val s2 = scenarios.list().first { it.id == "job-j2" }
        assertTrue(scenarios.resolveAgentActivation(s1, jobStore) is AgentActivation.Confirm)
        assertTrue(scenarios.resolveAgentActivation(s2, jobStore) is AgentActivation.RunJob)

        jobStore.delete("j2")
        assertEquals(AgentActivation.Disabled, scenarios.resolveAgentActivation(s2, jobStore))
    }

    @Test fun review_readOnlyShortcutCannotRunReplacementFullJobWithoutConfirmation() {
        val scenarios = SavedScenarios(File(temp.root, SavedScenarios.FILE_NAME))
        val jobs = dev.omalauncher.jobs.JobStore(File(temp.root, "jobs"), File(temp.root, "runs"), File(temp.root, "state.json"))
        val read = dev.omalauncher.jobs.JobSpec(id = "daily", title = "Read", agent = "claude", prompt = "read", mode = dev.omalauncher.jobs.JobMode.READ_ONLY)
        jobs.saveFromUi(read, read.agent, read.mode)
        assertTrue(scenarios.bindApprovedJob(read, approved = true))
        val replacement = read.copy(title = "Edit", prompt = "edit", mode = dev.omalauncher.jobs.JobMode.FULL)
        jobs.saveFromGuest(replacement)
        val pending = jobs.find(read.id)!!.spec
        assertTrue(jobs.approve(pending.id, pending.agent, pending.mode, dev.omalauncher.jobs.JobToml.digest(pending)))
        val old = scenarios.list().single()
        val action = scenarios.resolveAgentActivation(old, jobs)
        assertTrue("Stale read-only shortcut returned " + action, action !is AgentActivation.RunJob)
    }

    @Test fun review_confirmedJobPreservesIdentityAndRevalidatesAcrossCancelAndLinuxWait() {
        val scenarios = SavedScenarios(File(temp.root, SavedScenarios.FILE_NAME))
        val jobs = dev.omalauncher.jobs.JobStore(File(temp.root, "jobs"), File(temp.root, "runs"), File(temp.root, "state.json"))
        val j1 = dev.omalauncher.jobs.JobSpec(id = "j1", title = "Job 1", agent = "claude", prompt = "check status", projectId = "proj-1", mode = dev.omalauncher.jobs.JobMode.ASK)
        val j2 = dev.omalauncher.jobs.JobSpec(id = "j2", title = "Job 2", agent = "codex", prompt = "check status", projectId = "proj-2", mode = dev.omalauncher.jobs.JobMode.ASK)
        jobs.saveFromUi(j1, j1.agent, j1.mode)
        jobs.saveFromUi(j2, j2.agent, j2.mode)
        assertTrue(scenarios.bindApprovedJob(j1, approved = true))
        assertTrue(scenarios.bindApprovedJob(j2, approved = true))

        val s2 = scenarios.list().first { it.id == "job-j2" }
        val act = scenarios.resolveAgentActivation(s2, jobs) as AgentActivation.Confirm
        val confirmed = PendingConfirmedJob(act.jobId!!, act.jobDigest!!, act.payload)
        var started = mutableListOf<dev.omalauncher.jobs.JobSpec>()
        var cleared = 0
        PromptDispatch.dispatchConfirmedJob(
            confirmed = confirmed,
            linux = true,
            findJob = jobs::find,
            digestOf = dev.omalauncher.jobs.JobToml::digest,
            whenLinux = { it() },
            startJob = { started += it },
            onClear = { cleared++ },
        )
        assertEquals(1, started.size)
        assertEquals("j2", started.single().id)
        assertEquals("proj-2", started.single().projectId)
        assertEquals("codex", started.single().agent)
        assertEquals(1, cleared)

        started.clear()
        var deferred: (() -> Unit)? = null
        PromptDispatch.dispatchConfirmedJob(
            confirmed = confirmed,
            linux = false,
            findJob = jobs::find,
            digestOf = dev.omalauncher.jobs.JobToml::digest,
            whenLinux = { deferred = it },
            startJob = { started += it },
            onClear = { cleared++ },
        )
        assertTrue(started.isEmpty())
        jobs.setPaused("j2", true)
        deferred!!.invoke()
        assertTrue("Paused job must not start when Linux arrives", started.isEmpty())

        jobs.setPaused("j2", false)
        jobs.delete("j2")
        PromptDispatch.dispatchConfirmedJob(
            confirmed = confirmed,
            linux = true,
            findJob = jobs::find,
            digestOf = dev.omalauncher.jobs.JobToml::digest,
            whenLinux = { it() },
            startJob = { started += it },
            onClear = { cleared++ },
        )
        assertTrue("Deleted job must not start", started.isEmpty())
    }

    @Test fun review_cancelledLinuxWaitDoesNotStartJobOrClearNewerDraft() {
        val jobs = dev.omalauncher.jobs.JobStore(File(temp.root, "jobs2"), File(temp.root, "runs2"), File(temp.root, "state2.json"))
        val spec = dev.omalauncher.jobs.JobSpec(id = "j1", title = "Job 1", agent = "claude", prompt = "check status", mode = dev.omalauncher.jobs.JobMode.ASK)
        jobs.saveFromUi(spec, spec.agent, spec.mode)
        val confirmed = PendingConfirmedJob(spec.id, dev.omalauncher.jobs.JobToml.digest(spec), spec.prompt)
        var generation = 1L
        val reqGen = generation
        val started = mutableListOf<dev.omalauncher.jobs.JobSpec>()
        var cleared = 0
        var deferred: (() -> Unit)? = null
        PromptDispatch.dispatchConfirmedJob(
            confirmed = confirmed,
            linux = false,
            findJob = jobs::find,
            digestOf = dev.omalauncher.jobs.JobToml::digest,
            whenLinux = { deferred = it },
            startJob = { started += it },
            onClear = { if (generation == reqGen) cleared++ },
            isStillActive = { generation == reqGen },
        )
        generation++
        deferred!!.invoke()
        assertTrue("Cancelled callback must not start job", started.isEmpty())
        assertEquals("Cancelled callback must not clear newer draft", 0, cleared)
    }

    @Test fun review_repeatedSubmitWhileLinuxStartsCoalescesToSingleBoundJob() {
        val jobs = dev.omalauncher.jobs.JobStore(File(temp.root, "jobs3"), File(temp.root, "runs3"), File(temp.root, "state3.json"))
        val spec = dev.omalauncher.jobs.JobSpec(id = "j1", title = "Job 1", agent = "claude", prompt = "check status", projectId = "p1", mode = dev.omalauncher.jobs.JobMode.ASK)
        jobs.saveFromUi(spec, spec.agent, spec.mode)
        val controller = PromptSubmitController()
        controller.confirmJob(spec.id, dev.omalauncher.jobs.JobToml.digest(spec), spec.prompt)

        var linuxReady = false
        val startedJobs = mutableListOf<dev.omalauncher.jobs.JobSpec>()
        val genericPrompts = mutableListOf<String>()
        var cleared = 0
        var readyCallback: (() -> Unit)? = null

        repeat(2) {
            controller.submit(
                prompt = spec.prompt,
                isLinuxReady = { linuxReady },
                findJob = jobs::find,
                digestOf = dev.omalauncher.jobs.JobToml::digest,
                whenLinux = { readyCallback = it },
                startJob = { startedJobs += it },
                startGenericAgent = { genericPrompts += it },
                onClear = { cleared++ },
            )
        }
        assertTrue(startedJobs.isEmpty())
        assertTrue(genericPrompts.isEmpty())

        linuxReady = true
        readyCallback!!.invoke()
        assertEquals(1, startedJobs.size)
        assertEquals("j1", startedJobs.single().id)
        assertTrue(genericPrompts.isEmpty())
        assertEquals(1, cleared)

        controller.submit(
            prompt = spec.prompt,
            isLinuxReady = { linuxReady },
            findJob = jobs::find,
            digestOf = dev.omalauncher.jobs.JobToml::digest,
            whenLinux = { it() },
            startJob = { startedJobs += it },
            startGenericAgent = { genericPrompts += it },
            onClear = { cleared++ },
        )
        assertEquals(1, startedJobs.size)
        assertEquals(listOf(spec.prompt), genericPrompts)
    }

    @Test fun review_cancelDuringWaitIgnoresBothReadyAndReplay() {
        val jobs = dev.omalauncher.jobs.JobStore(File(temp.root, "jobs"), File(temp.root, "runs"), File(temp.root, "state.json"))
        val spec = dev.omalauncher.jobs.JobSpec(id = "j1", title = "Job", agent = "claude", prompt = "read")
        jobs.saveFromUi(spec, spec.agent, spec.mode)
        val c = PromptSubmitController()
        c.confirmJob(spec.id, dev.omalauncher.jobs.JobToml.digest(spec), spec.prompt)
        var ready = false
        var callback: (() -> Unit)? = null
        var actions = 0
        c.submit(spec.prompt, { ready }, jobs::find, dev.omalauncher.jobs.JobToml::digest,
            { callback = it }, { actions++ }, { actions++ }, { actions++ })
        c.clear()
        ready = true
        repeat(2) { callback!!.invoke() }
        assertEquals(0, actions)
    }

    @Test fun review_onDemandStartupDropAllowsRetryAndFailedGenericSendPreservesDraft() {
        val jobs = dev.omalauncher.jobs.JobStore(File(temp.root, "jobs4"), File(temp.root, "runs4"), File(temp.root, "state4.json"))
        val spec = dev.omalauncher.jobs.JobSpec(id = "j1", title = "Job 1", agent = "claude", prompt = "check status", projectId = "p1", mode = dev.omalauncher.jobs.JobMode.ASK)
        jobs.saveFromUi(spec, spec.agent, spec.mode)
        val controller = PromptSubmitController()
        controller.confirmJob(spec.id, dev.omalauncher.jobs.JobToml.digest(spec), spec.prompt)

        var linuxRunning = false
        val startedJobs = mutableListOf<dev.omalauncher.jobs.JobSpec>()
        val genericPrompts = mutableListOf<String>()
        var cleared = 0
        var readyCb: (() -> Unit)? = null
        var droppedCb: (() -> Unit)? = null

        repeat(2) {
            controller.submit(
                prompt = spec.prompt,
                isLinuxReady = { linuxRunning },
                findJob = jobs::find,
                digestOf = dev.omalauncher.jobs.JobToml::digest,
                whenLinux = { onReady, onCancelled ->
                    readyCb = onReady
                    droppedCb = onCancelled
                },
                startJob = { startedJobs += it },
                startGenericAgent = {
                    genericPrompts += it
                    true
                },
                onClear = { cleared++ },
            )
        }
        assertTrue(controller.hasInFlightJob)
        assertTrue(startedJobs.isEmpty())

        droppedCb!!.invoke()
        assertFalse(controller.hasInFlightJob)
        readyCb!!.invoke()
        assertTrue(startedJobs.isEmpty())
        assertEquals(0, cleared)

        linuxRunning = true
        controller.submit(
            prompt = "ordinary failed",
            isLinuxReady = { linuxRunning },
            findJob = jobs::find,
            digestOf = dev.omalauncher.jobs.JobToml::digest,
            whenLinux = { onReady, _ -> onReady() },
            startJob = { startedJobs += it },
            startGenericAgent = { false },
            onClear = { cleared++ },
        )
        assertEquals("Failed ordinary send must not clear draft", 0, cleared)

        controller.submit(
            prompt = "ordinary ok",
            isLinuxReady = { linuxRunning },
            findJob = jobs::find,
            digestOf = dev.omalauncher.jobs.JobToml::digest,
            whenLinux = { onReady, _ -> onReady() },
            startJob = { startedJobs += it },
            startGenericAgent = {
                genericPrompts += it
                true
            },
            onClear = { cleared++ },
        )
        assertEquals(listOf("ordinary ok"), genericPrompts)
        assertEquals(1, cleared)
    }
}
