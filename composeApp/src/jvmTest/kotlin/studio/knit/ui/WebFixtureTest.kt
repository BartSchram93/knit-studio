package studio.knit.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import studio.knit.data.JvmFileStore
import studio.knit.data.KnitRepository
import studio.knit.data.jvmDriver
import studio.knit.model.DayLog
import studio.knit.model.Pattern
import studio.knit.model.Progress
import studio.knit.model.Row
import studio.knit.model.Section
import studio.knit.model.SizedInt
import studio.knit.model.Yarn
import studio.knit.pdf.PatternPdf
import studio.knit.stitch.StitchLibrary
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Writes a backup made by the phone apps' own code (patterns with progress, an attached PDF, a
 * yarn photo) for the web test (web-tests/e2e.cjs), which restores it in the browser: the path
 * by which the knitting moves from the iPhone app to the web version.
 */
class WebFixtureTest {
    @Test fun writeBackupForTheWebTest() = runBlocking {
        val dir = File("build/web-fixture").apply { deleteRecursively(); mkdirs() }
        val repo = KnitRepository(jvmDriver(), io = Dispatchers.Unconfined, files = JvmFileStore(File(dir, "files")))
        val written = Pattern(
            id = "blanket", name = "Dekentje",
            sections = listOf(Section("s1", "Border", castOn = SizedInt(40), rows = listOf(Row("r1", text = "K2, p2 to end."), Row("r2", text = "P2, k2 to end.")))),
            progress = Progress(startedAt = 0, positions = mapOf("s1" to 1), days = mapOf("2026-12-01" to DayLog(rows = 12, seconds = 1800))),
        )
        val pdfBytes = PatternPdf(written, StitchLibrary()).render()
        val pdf = repo.storeFile("Balaclava.pdf", pdfBytes)
        repo.create(written)
        repo.create(Pattern(id = "balaclava", name = "Balaclava", files = listOf(pdf)))
        val photo = javaClass.getResourceAsStream("/yarn.jpg")!!.readBytes()
        repo.saveYarn(Yarn(id = "y1", brand = "Holst", name = "Supersoft", skeins = 6.0, photoId = repo.addStashPhoto(photo)))
        val backup = File(dir, "Knit Studio backup.knitbackup").apply { writeText(repo.exportBackup()) }
        File(dir, "pattern.pdf").writeBytes(pdfBytes)
        assertTrue(backup.length() > pdfBytes.size)
    }
}
