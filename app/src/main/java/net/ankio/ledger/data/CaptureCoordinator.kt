package net.ankio.ledger.data

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.ankio.ledger.core.*
import net.ankio.ledger.ledger

class CaptureCoordinator(context: Context) {
    private val app = context.ledger
    private val mutex = Mutex()

    suspend fun acceptRecognition(capture: Capture, bill: ParsedBill?, screenshot: ByteArray? = null, merchantIcon: ByteArray? = null, eventKey:String?=null, allowed: () -> Boolean): IngestResult = mutex.withLock {
        if (!allowed() || bill == null) return@withLock IngestResult.Ignored
        val direction = bill.direction?.name ?: net.ankio.ledger.core.Direction.EXPENSE.name
        val acceptedBill = if (net.ankio.ledger.capture.ResultCategoryCatalog.isValid(app, direction, bill.category)) bill
            else bill.copy(category = net.ankio.ledger.capture.ResultCategoryCatalog.fallback(app, direction))
        synchronized(app.channels) {
            if (!allowed()) IngestResult.Ignored
            else app.store.ingest(capture.copy(text = capture.text.take(32_768)), acceptedBill, eventKey=eventKey, screenshot = screenshot, merchantIcon = merchantIcon).also {
                when {
                    it is IngestResult.Saved && it.record.state == RecordState.POSTED -> app.ledgerChanged()
                    it is IngestResult.Saved || it == IngestResult.DuplicateSkipped && merchantIcon != null -> app.changed()
                }
            }
        }
    }


}
