package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.time.ZoneId
import java.util.Locale
import java.util.Random

internal fun oldJobDigest(raw: JobSpec): String {
    val spec = raw.normalized()
    return sha256(
        listOf(
            spec.version.toString(),
            spec.id,
            spec.title,
            spec.agent,
            spec.prompt,
            spec.workdir.orEmpty(),
            spec.projectId.orEmpty(),
            spec.schedule,
            spec.mode.wire,
            spec.onMissed.wire,
            spec.notify.wire,
            spec.timeoutMinutes.toString(),
            spec.resume.toString(),
            spec.exact.toString(),
        ),
    )
}

internal fun oldLegacyJobDigest(spec: JobSpec): String =
    sha256(
        listOf(
            spec.version.toString(),
            spec.id,
            spec.agent,
            spec.prompt,
            spec.workdir.orEmpty(),
            spec.projectId.orEmpty(),
            spec.schedule,
            spec.mode.wire,
            spec.onMissed.wire,
            spec.timeoutMinutes.toString(),
            spec.resume.toString(),
            spec.exact.toString(),
        ),
    )

private fun sha256(fields: List<String>): String =
    MessageDigest
        .getInstance("SHA-256")
        .digest(fields.joinToString("\u0000").toByteArray())
        .joinToString("") { "%02x".format(it) }

internal fun randomDigestSpecs(count: Int, seed: Long): List<JobSpec> {
    val random = Random(seed)
    val samples = listOf("", "  ", "a\u0000b", "日本語", "ไทย", "e\u0301", "ß", "İ", "😀", "\uD800", " x \n y ", "a\u001fb", "المهام")
    fun text() = samples[random.nextInt(samples.size)] + samples[random.nextInt(samples.size)]
    fun optional() = if (random.nextBoolean()) null else text()
    return List(count) {
        JobSpec(
            version = random.nextInt(), id = text(), title = text(), agent = text(), prompt = text(),
            workdir = optional(), projectId = optional(), schedule = text(),
            mode = JobMode.entries[random.nextInt(JobMode.entries.size)],
            onMissed = MissedPolicy.entries[random.nextInt(MissedPolicy.entries.size)],
            notify = NotifyPolicy.entries[random.nextInt(NotifyPolicy.entries.size)],
            timeoutMinutes = random.nextInt(),
            resume = random.nextBoolean(), exact = random.nextBoolean(), paused = random.nextBoolean(),
        )
    }
}

class JobDigestEncodingTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    @Test
    fun digestAndLegacyDigestKeepTheirExactOldBytesAcrossLocalesAndUnicode() {
        val original = Locale.getDefault()
        try {
            val specs = randomDigestSpecs(450, 605L)
            for (locale in listOf(Locale.US, Locale.forLanguageTag("tr"), Locale.forLanguageTag("ar"), Locale.forLanguageTag("th"), Locale.forLanguageTag("ja"))) {
                Locale.setDefault(locale)
                for (spec in specs) {
                    assertEquals(oldJobDigest(spec), JobToml.digest(spec))
                    assertEquals(oldLegacyJobDigest(spec), JobToml.legacyDigest(spec))
                }
            }
        } finally { Locale.setDefault(original) }
    }

    @Test
    fun persistedApprovalMatchesTheOldEncoderAndStillRejectsAnEditedSpec() {
        val jobs = File(tmp.root, "jobs")
        val runs = File(tmp.root, "runs")
        val state = File(tmp.root, "state.json")
        fun store() = JobStore(jobs, runs, state, { 1_700_000_000_000L }, { ZoneId.of("UTC") })
        val spec = JobSpec(id = "job", title = "Résumé 日本語", agent = "claude", prompt = "проверь α", schedule = "@every 1h", resume = true)
        val saved = store()
        saved.saveFromUi(spec, "claude", JobMode.ASK)
        val approvedDigest = oldJobDigest(spec)
        assertEquals(approvedDigest, saved.approvalRecord("job")?.digest)
        assertTrue(state.readText().contains(approvedDigest))
        assertTrue(store().find("job")!!.approved)
        File(jobs, "job.toml").writeText(JobToml.encode(spec.copy(prompt = "другой запрос")))
        assertFalse(store().find("job")!!.approved)
    }
}
