package net.ankio.ledger.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import net.ankio.ledger.core.AutoExportSpec
import net.ankio.ledger.ledger

/**
 * Explicit-component entry point for local automation.
 *
 * Only accepts [AutoExportSpec.ACTION_EXPORT] and requires both the automatic export
 * switch and the external trigger switch. No implicit broadcasts and no caller data
 * beyond an optional format key.
 */
class AutoExportReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AutoExportSpec.ACTION_EXPORT) return
        dispatch(context, intent, goAsync(), AutoExportSpec.Trigger.EXTERNAL)
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        internal fun dispatch(context: Context, intent: Intent, pending: PendingResult, trigger: AutoExportSpec.Trigger) {
            scope.launch {
                try {
                    context.applicationContext.ledger.autoExport.export(
                        format = intent.getStringExtra(AutoExportSpec.EXTRA_FORMAT),
                        trigger = trigger,
                    )
                } finally {
                    pending.finish()
                }
            }
        }
    }
}

/** Internal-only receiver for the daily local alarm. Never exported. */
class AutoExportScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AutoExportSpec.ACTION_SCHEDULE) return
        AutoExportReceiver.dispatch(context, intent, goAsync(), AutoExportSpec.Trigger.SCHEDULE)
    }
}
