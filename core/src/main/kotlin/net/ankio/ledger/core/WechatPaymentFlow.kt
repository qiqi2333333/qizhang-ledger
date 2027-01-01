package net.ankio.ledger.core

/** In-memory WeChat Pay flow association for cashiers and result windows whose
 *  window reports no usable declared Activity class. This covers both mini-programs
 *  and third-party apps that jump into WeChat Pay via its SDK. Only window IDs,
 *  class names and timestamps are kept; no view text, pixels or account data. */
class WechatPaymentFlow {
    private var flowWindow = -1
    private var flowAt = 0L
    private var bridgeUntil = 0L
    private var linkedWindow = -1
    private var linkedAt = 0L
    private var externalPay = false

    /** Returns the activity class to use for automatic capture, or null when the
     *  window is unrelated to a live WeChat Pay flow. */
    fun observe(pkg: String, windowId: Int, activity: String, nowMs: Long): String? {
        if (pkg != PaymentApps.WECHAT) return null
        if (activity == WECHAT_FLOW_WINDOW) {
            return if (windowId == linkedWindow && nowMs - linkedAt <= LINK_TTL_MS) WECHAT_FLOW_WINDOW else null
        }
        if (CapturePrivacy.autoCompatOcrAllowed(PaymentPage(pkg, windowId, activity, emptyList()))) {
            // A new result surface starts its own flow; the same/adjacent window
            // continues an external SDK payment session.
            if (flowWindow < 0 || windowId != flowWindow || nowMs - flowAt > flowTtl()) externalPay = false
            flowWindow = windowId
            flowAt = nowMs
            bridgeUntil = nowMs + associateWindowMs()
            linkedWindow = -1
            return activity
        }
        if (activity in externalPayEntries) {
            // Third-party apps enter WeChat Pay through declared SDK bridge activities.
            // Start a bounded flow here so a following opaque result window is still
            // associated when the cashier itself exposed readable native text.
            if (flowWindow < 0 || nowMs - flowAt > flowTtl()) {
                flowWindow = windowId
                flowAt = nowMs
                externalPay = true
            }
            bridgeUntil = maxOf(bridgeUntil, nowMs + associateWindowMs())
            linkedWindow = -1
            return null
        }
        if (activity in flowBridges) {
            if (flowWindow >= 0 && nowMs - flowAt <= flowTtl()) {
                bridgeUntil = maxOf(bridgeUntil, nowMs + associateWindowMs())
            }
            linkedWindow = -1
            return null
        }
        if (isUnknownWindow(activity)) {
            if (flowWindow >= 0 && windowId >= flowWindow &&
                (nowMs - flowAt <= associateWindowMs() || nowMs <= bridgeUntil)) {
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

    /** Whether [windowId] is the live opaque payment window. Used by the page
     *  probe to allow reading an accessibility tree that announced no Activity. */
    fun isLinked(windowId: Int, nowMs: Long): Boolean =
        windowId == linkedWindow && nowMs - linkedAt <= LINK_TTL_MS

    private fun flowTtl(): Long = if (externalPay) EXTERNAL_FLOW_TTL_MS else FLOW_TTL_MS
    private fun associateWindowMs(): Long = if (externalPay) EXTERNAL_BRIDGE_MS else BRIDGE_MS

    fun reset() {
        flowWindow = -1
        flowAt = 0L
        bridgeUntil = 0L
        linkedWindow = -1
        linkedAt = 0L
        externalPay = false
    }

    companion object {
        const val WECHAT_FLOW_WINDOW = "com.tencent.mm.payment.flow.FlowWindow"
        const val WECHAT_PAY_ENTRY = "com.tencent.mm.plugin.base.stub.WXPayEntryActivity"
        const val WECHAT_PAY_ORDER_HANDLER = "com.tencent.mm.plugin.wallet_index.ui.OrderHandlerUI"
        private const val BRIDGE_MS = 4_000L
        private const val EXTERNAL_BRIDGE_MS = 6_000L
        private const val FLOW_TTL_MS = 120_000L
        // Switching to a third-party app, entering the password and returning
        // takes longer than an in-WeChat payment.
        private const val EXTERNAL_FLOW_TTL_MS = 180_000L
        private const val LINK_TTL_MS = 20_000L
        // WeChat Pay SDK entry/result activities used when another app launches payment.
        private val externalPayEntries = setOf(WECHAT_PAY_ENTRY, WECHAT_PAY_ORDER_HANDLER)
        // Transient proxy/entry activities that belong to WeChat Pay but are
        // neither a result window nor a different user screen.
        private val flowBridges = setOf(
            "com.tencent.mm.plugin.appbrand.ui.AppBrandTaskProxyUI",
            "com.tencent.mm.plugin.offline.ui.WalletOfflineEntranceUI",
        )
        private fun isUnknownWindow(activity: String): Boolean =
            activity.isEmpty() || !activity.contains('.') ||
                activity in setOf("FrameLayout", "android.widget.FrameLayout")
    }
}
