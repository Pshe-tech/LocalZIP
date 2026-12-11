package com.aistudio.sevenzipmobile.data.saf

import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DocumentWriteJournalTest {
    @get:Rule val folder = TemporaryFolder()
    private val uri = "content://documents/report.zip"
    private val original by lazy { folder.newFile().apply { writeText("original archive") } }
    private val prepared by lazy { folder.newFile().apply { writeText("replacement") } }
    private val records by lazy { folder.newFolder() }
    private var providerWritable = true
    private fun journal() = DocumentWriteJournal(records, { original.inputStream() }, {
        if (!providerWritable) throw IOException("Provider offline")
        original.outputStream()
    })

    @Test fun failedWriteRestoresOriginal() {
        assertThrows(IOException::class.java) {
            journal().replace(uri, prepared) { it.write(1); throw IOException("Write failure") }
        }
        assertEquals("original archive", original.readText())
        assertEquals(0, records.list()!!.size)
    }

    @Test fun interruptedWriteKeepsReadableBackupUntilProviderRecovers() {
        assertThrows(SimulatedProcessExit::class.java) {
            journal().replace(uri, prepared) { it.write(1); throw SimulatedProcessExit() }
        }
        providerWritable = false
        val restarted = journal()
        restarted.recoverPending()
        assertEquals("original archive", restarted.open(uri).bufferedReader().use { it.readText() })
        assertEquals(1, records.list()!!.size)
        providerWritable = true
        restarted.recoverPending()
        assertEquals("original archive", original.readText())
        assertEquals(0, records.list()!!.size)
    }

    @Test fun restartKeepsFullyWrittenReplacement() {
        assertThrows(SimulatedProcessExit::class.java) {
            journal().replace(uri, prepared) { it.write(prepared.readBytes()); throw SimulatedProcessExit() }
        }
        journal().recoverPending()
        assertEquals(prepared.readText(), original.readText())
        assertEquals(0, records.list()!!.size)
    }

    @Test fun shortWriteReportedAsSuccessByProviderIsRolledBack() {
        assertThrows(IOException::class.java) { journal().replace(uri, prepared) { it.write(1) } }
        assertEquals("original archive", original.readText())
    }

    private class SimulatedProcessExit : Error()
}
