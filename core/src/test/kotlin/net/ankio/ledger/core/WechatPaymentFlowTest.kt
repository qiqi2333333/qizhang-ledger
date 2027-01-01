package net.ankio.ledger.core

import org.junit.Assert.*
import org.junit.Test

class WechatPaymentFlowTest {
    @Test fun miniProgramCashierAssociatesProxyAndUnknownWindow() {
        val flow=WechatPaymentFlow()
        val cashier=PaymentPageDetector.WECHAT_LITE_RESULT
        val proxy="com.tencent.mm.plugin.appbrand.ui.AppBrandTaskProxyUI"
        val brand=PaymentPageDetector.WECHAT_BRAND_RESULT
        assertEquals(cashier,flow.observe(PaymentApps.WECHAT,101,cashier,1_000L))
        assertEquals(null,flow.observe(PaymentApps.WECHAT,102,proxy,1_260L))
        assertEquals(brand,flow.observe(PaymentApps.WECHAT,103,brand,1_390L))
        assertEquals(WechatPaymentFlow.WECHAT_FLOW_WINDOW,flow.observe(PaymentApps.WECHAT,104,"FrameLayout",1_600L))
        assertEquals(WechatPaymentFlow.WECHAT_FLOW_WINDOW,flow.observe(PaymentApps.WECHAT,104,WechatPaymentFlow.WECHAT_FLOW_WINDOW,2_000L))
        assertTrue(CapturePrivacy.autoCompatOcrAllowed(PaymentPage(PaymentApps.WECHAT,104,WechatPaymentFlow.WECHAT_FLOW_WINDOW,emptyList())))
        assertNotNull(PaymentPageDetector.compatMatch(PaymentPage(PaymentApps.WECHAT,104,WechatPaymentFlow.WECHAT_FLOW_WINDOW,emptyList())))
    }

    @Test fun staleOldWindowEventsDoNotCloseTheFlowButNewScreensDo() {
        val flow=WechatPaymentFlow()
        assertEquals(PaymentPageDetector.WECHAT_LITE_RESULT,flow.observe(PaymentApps.WECHAT,201,PaymentPageDetector.WECHAT_LITE_RESULT,1_000L))
        // A stale LauncherUI event from an already-existing window must not kill a live cashier.
        assertNull(flow.observe(PaymentApps.WECHAT,201,"com.tencent.mm.ui.LauncherUI",1_200L))
        assertNull(flow.observe(PaymentApps.WECHAT,200,"FrameLayout",1_250L))
        assertEquals(WechatPaymentFlow.WECHAT_FLOW_WINDOW,flow.observe(PaymentApps.WECHAT,202,"FrameLayout",1_300L))
        // A new real WeChat screen ends the flow.
        assertNull(flow.observe(PaymentApps.WECHAT,203,"com.tencent.mm.ui.chatting.ChattingUI",1_500L))
        assertNull(flow.observe(PaymentApps.WECHAT,204,"FrameLayout",1_550L))
    }

    @Test fun thirdPartySdkEntryStartsFlowForOpaqueResultIncludingSameWindow() {
        val flow=WechatPaymentFlow()
        val entry=WechatPaymentFlow.WECHAT_PAY_ENTRY
        assertNull(flow.observe(PaymentApps.WECHAT,101,entry,1_000L))
        // Cashier and result can reuse the entry window or open a new one.
        assertEquals(WechatPaymentFlow.WECHAT_FLOW_WINDOW,flow.observe(PaymentApps.WECHAT,101,"FrameLayout",1_300L))
        assertEquals(WechatPaymentFlow.WECHAT_FLOW_WINDOW,flow.observe(PaymentApps.WECHAT,102,"FrameLayout",1_450L))
        assertTrue(flow.isLinked(102,5_000L))
        assertFalse(flow.isLinked(102,30_000L))
        assertNotNull(PaymentPageDetector.compatMatch(PaymentPage(PaymentApps.WECHAT,102,WechatPaymentFlow.WECHAT_FLOW_WINDOW,emptyList())))
    }

    @Test fun externalPayFlowSurvivesReadableCashierAndAppSwitch() {
        val flow=WechatPaymentFlow()
        assertNull(flow.observe(PaymentApps.WECHAT,201,WechatPaymentFlow.WECHAT_PAY_ORDER_HANDLER,1_000L))
        assertEquals("com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI",
            flow.observe(PaymentApps.WECHAT,201,"com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI",1_400L))
        assertEquals(WechatPaymentFlow.WECHAT_FLOW_WINDOW,flow.observe(PaymentApps.WECHAT,202,"FrameLayout",5_500L))
        // A new real WeChat screen closes the external flow.
        assertNull(flow.observe(PaymentApps.WECHAT,203,"com.tencent.mm.ui.LauncherUI",6_000L))
        assertNull(flow.observe(PaymentApps.WECHAT,204,"FrameLayout",6_200L))
    }

    @Test fun unknownWindowWithoutLivePaymentFlowIsNotAssociated() {
        val flow=WechatPaymentFlow()
        assertNull(flow.observe(PaymentApps.WECHAT,301,"FrameLayout",1_000L))
        assertNull(flow.observe(PaymentApps.WECHAT,301,"k2",1_100L))
        assertNull(flow.observe(PaymentApps.ALIPAY,302,"FrameLayout",1_200L))
        assertEquals(PaymentPageDetector.WECHAT_LITE_RESULT,flow.observe(PaymentApps.WECHAT,303,PaymentPageDetector.WECHAT_LITE_RESULT,1_300L))
        // Too late to be adjacent to the cashier.
        assertNull(flow.observe(PaymentApps.WECHAT,304,"FrameLayout",8_000L))
        assertNull(flow.observe(PaymentApps.WECHAT,304,"com.tencent.mm.ui.chatting.ChattingUI",8_100L))
    }
}
