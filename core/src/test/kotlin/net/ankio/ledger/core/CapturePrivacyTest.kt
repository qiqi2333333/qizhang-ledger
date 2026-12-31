package net.ankio.ledger.core

import org.junit.Assert.*
import org.junit.Test

class CapturePrivacyTest {
    @Test fun explicitShakeAcceptsReadOnlyThirdPartyPagesWithoutAnActivityTemplate() {
        for(pkg in listOf("com.xunmeng.pinduoduo","com.sankuai.meituan","com.taobao.idlefish","com.ss.android.ugc.aweme")) {
            val order=PaymentPage(pkg,8,"$pkg.OrderActivity",listOf("订单详情","实付 ¥6.89"))
            assertTrue(pkg,CapturePrivacy.manualAllowed(order))
            assertNull(PaymentPageDetector.detect(order))
            assertFalse(CapturePrivacy.manualAllowed(order.copy(texts=listOf("请输入支付密码","¥6.89"))))
            assertFalse(CapturePrivacy.manualAllowed(order.copy(editable=true)))
        }
    }
    private fun page(activity:String=PaymentPageDetector.WECHAT_FRAMEWORK_RESULT,vararg text:String)=
        PaymentPage(PaymentApps.WECHAT,7,activity,text.toList())
    @Test fun manualShakeCannotBypassInputAndAuthenticationGuards() {
        assertFalse(CapturePrivacy.manualAllowed(page(text=arrayOf("支付成功","请输入支付密码"))))
        assertFalse(CapturePrivacy.manualAllowed(page(text=arrayOf("支付成功","人脸验证"))))
        assertFalse(CapturePrivacy.manualAllowed(page(text=arrayOf("支付成功")).copy(editable=true)))
        assertFalse(CapturePrivacy.manualAllowed(page("com.tencent.mm.plugin.wallet.pwd.ui.WalletPasswordUI","支付成功")))
        assertFalse(CapturePrivacy.manualAllowed(page()))
    }
    @Test fun readOnlyBillDetailsRemainAvailableForExplicitShake() {
        val detail=page("com.tencent.mm.plugin.remittance.ui.RemittanceDetailUI")
        assertTrue(CapturePrivacy.manualAllowed(detail))
        assertNull(PaymentPageDetector.detect(detail))
        assertTrue(CapturePrivacy.manualAllowed(page("com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyDetailUI")))
        assertTrue(CapturePrivacy.manualAllowed(page("com.tencent.mm.plugin.wallet_core.ui.WalletOrderInfoUI")))
        assertTrue(CapturePrivacy.manualAllowed(page(text=arrayOf("支付成功","¥0.01"))))
    }
    @Test fun compatOcrFallbackOnlyAcceptsUnreadablePaymentFlowSurfaces() {
        for(activity in listOf("com.tencent.mm.plugin.wallet_core.ui.WalletOrderInfoNewUI",
            "com.tencent.mm.plugin.remittance.ui.RemittanceResultNewUI",
            "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyDetailUI",
            "com.tencent.mm.framework.app.UIPageFragmentActivity",
            "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI")) {
            assertTrue(activity,CapturePrivacy.compatOcrAllowed(page(activity)))
        }
        // The shared WebView container is opt-in only; it must never be implicitly accepted.
        assertFalse(CapturePrivacy.manualAllowed(page("com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI")))
        assertFalse(CapturePrivacy.compatOcrAllowed(page("com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI","支付成功")))
        assertTrue(CapturePrivacy.compatOcrAllowed(PaymentPage(PaymentApps.ALIPAY,7,
            "com.alipay.android.msp.ui.views.MspContainerActivity",emptyList())))
        assertFalse(CapturePrivacy.compatOcrAllowed(page(text=arrayOf("支付成功","¥13.00"))))
        assertFalse(CapturePrivacy.compatOcrAllowed(page("com.tencent.mm.plugin.wallet.pwd.ui.WalletPasswordUI")))
        assertFalse(CapturePrivacy.compatOcrAllowed(page().copy(editable=true)))
        assertFalse(CapturePrivacy.compatOcrAllowed(page("com.tencent.mm.ui.chatting.ChattingUI")))
        assertFalse(CapturePrivacy.compatOcrAllowed(page("com.tencent.mm.ui.LauncherUI")))
        assertFalse(CapturePrivacy.compatOcrAllowed(page("com.tencent.mm.plugin.wallet.pwd.ui.WalletPasswordUI","请输入支付密码")))
    }
    @Test fun automaticCompatOcrOnlyAcceptsKnownPaymentResultSurfaces() {
        for(activity in listOf("com.tencent.mm.plugin.remittance.ui.RemittanceResultNewUI",
            "com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI",
            "com.tencent.mm.framework.app.UIPageFragmentActivity",
            PaymentPageDetector.WECHAT_LITE_RESULT,
            PaymentPageDetector.WECHAT_LITE_OPAQUE_RESULT,
            PaymentPageDetector.WECHAT_BRAND_RESULT,
            "com.tencent.mm.plugin.wallet.pay.ui.WalletBrandUI",
            WechatPaymentFlow.WECHAT_FLOW_WINDOW)) {
            assertTrue(activity,CapturePrivacy.autoCompatOcrAllowed(page(activity)))
        }
        for(activity in listOf("com.tencent.mm.plugin.remittance.ui.RemittanceResultNewUI",
            "com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI",
            "com.tencent.mm.framework.app.UIPageFragmentActivity",
            PaymentPageDetector.WECHAT_LITE_RESULT,
            PaymentPageDetector.WECHAT_LITE_OPAQUE_RESULT,
            PaymentPageDetector.WECHAT_BRAND_RESULT)) {
            assertTrue(activity,CapturePrivacy.compatOcrAllowed(page(activity)))
        }
        // Input pages, bill details and generic WebView containers stay manual-shake only.
        for(activity in listOf("com.tencent.mm.plugin.remittance.ui.RemittanceUI",
            "com.tencent.mm.plugin.remittance.ui.RemittanceDetailUI",
            "com.tencent.mm.plugin.webview.ui.tools.MMWebViewUI",
            "com.tencent.mm.plugin.wallet_core.ui.WalletOrderInfoNewUI",
            "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyDetailUI",
            "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyPrepareUI")) {
            assertTrue(activity,CapturePrivacy.compatOcrAllowed(page(activity)))
            assertFalse(activity,CapturePrivacy.autoCompatOcrAllowed(page(activity)))
        }
        assertFalse(CapturePrivacy.autoCompatOcrAllowed(page("com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI","支付成功")))
        assertTrue(CapturePrivacy.autoCompatOcrAllowed(PaymentPage(PaymentApps.ALIPAY,7,
            "com.alipay.android.msp.ui.views.MspContainerActivity",emptyList())))
    }
}
