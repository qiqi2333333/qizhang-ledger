package net.ankio.ledger.data

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import net.ankio.ledger.core.AutoExportSpec
import net.ankio.ledger.ledger

/** No intent filter. ADB or a system diagnostic caller must also hold DUMP. */
class AutoExportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AutoExportSpec.ACTION_EXPORT ||
            intent.component != ComponentName(context, AutoExportReceiver::class.java)) return
        val format = intent.getStringExtra(AutoExportSpec.EXTRA_FORMAT)
        val id = intent.getStringExtra(AutoExportSpec.EXTRA_REQUEST).orEmpty()
        if (!AutoExportSpec.validRequestId(id)) return
        val manager = context.applicationContext.ledger.autoExport
        dispatch(goAsync()) { manager.export(format, AutoExportSpec.Trigger.EXTERNAL, id) }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        internal fun dispatch(pending: PendingResult, task: () -> Unit) {
            scope.launch {
                try { task() } finally { pending.finish() }
            }
        }
    }
}

/** Only the app's immutable alarms and OS lifecycle broadcasts reach this receiver. */
class AutoExportScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.applicationContext.ledger.autoExport
        val action = intent.action
        AutoExportReceiver.dispatch(goAsync()) {
            when (action) {
                AutoExportSpec.ACTION_SCHEDULE -> manager.export(trigger = AutoExportSpec.Trigger.SCHEDULE)
                AutoExportSpec.ACTION_CHANGE -> manager.runPendingChange()
                Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED ->
                    if (manager.config().enabled) manager.syncScheduler()
                else -> Unit
            }
        }
    }
}
