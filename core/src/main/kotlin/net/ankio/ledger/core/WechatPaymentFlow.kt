package net.ankio.ledger.core

/** In-memory WeChat Pay flow association for mini-program cashiers whose window
 *  reports no declared Activity class. Only window IDs, class names and timestamps
 *  are kept; no view text, pixels or account data. */
class WechatPaymentFlow {
    private var flowWindow = -1
    private var flowAt = 0L
    private var bridgeUntil = 0L
    private var linkedWindow = -1
    private var linkedAt = 0L

    /** Returns the activity class to use for automatic capture, or null when the
     *  window is unrelated to a live WeChat Pay flow. */
    fun observe(pkg: String, windowId: Int, activity: String, nowMs: Long): String? {
        if (pkg != PaymentApps.WECHAT) return null
        if (activity == WECHAT_FLOW_WINDOW) {
            return if (windowId == linkedWindow && nowMs - linkedAt <= LINK_TTL_MS) WECHAT_FLOW_WINDOW else null
        }
        if (CapturePrivacy.autoCompatOcrAllowed(PaymentPage(pkg, windowId, activity, emptyList()))) {
            flowWindow = windowId
            flowAt = nowMs
            bridgeUntil = nowMs + BRIDGE_MS
            linkedWindow = -1
            return activity
        }
        if (activity in flowBridges) {
            if (flowWindow >= 0 && nowMs - flowAt <= FLOW_TTL_MS) {
                bridgeUntil = maxOf(bridgeUntil, nowMs + BRIDGE_MS)
            }
            linkedWindow = -1
            return null
        }
        if (isUnknownWindow(activity)) {
            if (flowWindow >= 0 && windowId > flowWindow &&
                (nowMs - flowAt <= BRIDGE_MS || nowMs <= bridgeUntil + BRIDGE_MS)) {
                linkedWindow = windowId
                linkedAt = nowMs
                return WECHAT_FLOW_WINDOW
            }
            return null
        }
        // A different real WeChat screen ends the flow. Stale events from older
        // windows must not cancel a live cashier/result window.
        if (windowId > flowWindow) reset()
        return null
    }

    fun reset() {
        flowWindow = -1
        flowAt = 0L
        bridgeUntil = 0L
        linkedWindow = -1
        linkedAt = 0L
    }

    companion object {
        const val WECHAT_FLOW_WINDOW = "com.tencent.mm.payment.flow.FlowWindow"
        private const val BRIDGE_MS = 2_500L
        private const val FLOW_TTL_MS = 120_000L
        private const val LINK_TTL_MS = 15_000L
        // Transient proxy/entry activities that belong to WeChat Pay but are
        // neither a result window nor a different user screen.
        private val flowBridges = setOf(
            "com.tencent.mm.plugin.appbrand.ui.AppBrandTaskProxyUI",
            "com.tencent.mm.plugin.base.stub.WXPayEntryActivity",
            "com.tencent.mm.plugin.wallet_index.ui.OrderHandlerUI",
            "com.tencent.mm.plugin.offline.ui.WalletOfflineEntranceUI",
        )
        private fun isUnknownWindow(activity: String): Boolean =
            activity.isEmpty() || !activity.contains('.') ||
                activity in setOf("FrameLayout", "android.widget.FrameLayout")
    }
}
