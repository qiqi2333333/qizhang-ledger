package net.ankio.ledger.core

/** Applies before pixels are requested, for both automatic capture and accidental shakes. */
object CapturePrivacy {
    private val sensitiveActivity=Regex("password|passwd|pwd|verification|verify|authentication|biometric|fingerprint|faceid|securekeyboard",RegexOption.IGNORE_CASE)
    private val sensitiveLabels=listOf("密码","验证码","安全验证","身份验证","指纹验证","人脸验证","面容验证","刷脸验证","指纹支付","刷脸支付","验证指纹","验证身份","确认支付","确认付款","立即付款")
    private val systemPackage = Regex("(?:^|[.])(?:inputmethod|keyboard|launcher|permissioncontroller)(?:[.]|$)",RegexOption.IGNORE_CASE)
    private val readOnlyWechatBills = setOf(
        "com.tencent.mm.plugin.remittance.ui.RemittanceDetailUI",
        "com.tencent.mm.plugin.wallet_core.ui.WalletOrderInfoNewUI",
        "com.tencent.mm.plugin.wallet_core.ui.WalletOrderInfoUI",
        "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyDetailUI")
    // WeChat 8.0.55+ obfuscates accessibility node text on many payment surfaces.
    // Only payment-flow activities are candidates for the opt-in local OCR fallback;
    // chat, launcher and password/verification surfaces can never enter it.
    // Recent WeChat bill details (e.g. 8.0.8x) render inside a shared WebView container
    // that exposes a single empty accessibility node. It is allowed ONLY through the
    // explicit opt-in compat branch, never as an implicitly readable bill activity.
    private val wechatCompatActivity = Regex("wallet|remittance|luckymoney|uipagefragment|\\.pay\\.|paydesk|kinda|wxaliteapp(?:transparent)?liteui|plugin\\.webview\\.ui\\.tools\\.MMWebViewUI",RegexOption.IGNORE_CASE)
    private val alipayCompatActivity = Regex("cashier|payresult|transfer|\\.msp\\.|\\.pay\\.",RegexOption.IGNORE_CASE)

    fun sensitive(page:PaymentPage):Boolean = page.editable || sensitiveActivity.containsMatchIn(page.activity) ||
        page.texts.any { text -> sensitiveLabels.any(text::contains) }

    fun manualAllowed(page:PaymentPage):Boolean {
        if(!manualPackageAllowed(page.packageName) || sensitive(page))return false
        // A genuinely unreadable shared container can also be an authentication screen.
        // Only established read-only bill activities can be explicitly shaken with no text.
        return page.texts.any(String::isNotBlank) || page.packageName==PaymentApps.WECHAT && page.activity in readOnlyWechatBills
    }

    /** Explicit shake opt-in for payment windows whose accessibility tree exposes no text. */
    fun compatOcrAllowed(page:PaymentPage):Boolean {
        if(!manualPackageAllowed(page.packageName) || sensitive(page) || page.texts.any(String::isNotBlank))return false
        return when(page.packageName) {
            PaymentApps.WECHAT -> wechatCompatActivity.containsMatchIn(page.activity)
            PaymentApps.ALIPAY -> alipayCompatActivity.containsMatchIn(page.activity)
            else -> false
        }
    }

    // Automatic compat OCR has no user gesture to vouch for the page. Only known
    // payment-result surfaces qualify (including mini-program cashier/result windows
    // associated with a live WeChat Pay flow); transfer amount inputs, history pages
    // and generic WebView containers stay manual-shake only. The OCR text must still
    // prove a completed payment before any record is created.
    private val wechatAutoCompatResults = setOf(
        "com.tencent.mm.plugin.remittance.ui.RemittanceResultNewUI",
        "com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI",
        "com.tencent.mm.framework.app.UIPageFragmentActivity",
        "com.tencent.mm.plugin.lite.ui.WxaLiteAppTransparentLiteUI",
        "com.tencent.mm.plugin.lite.ui.WxaLiteAppLiteUI",
        WechatPaymentFlow.WECHAT_FLOW_WINDOW,
    )
    // Mini-program cashiers and payment results can render in WeChat Pay's brand
    // window or a LiteApp variant that does not expose accessibility text.
    private val wechatAutoCompatPattern = Regex("(?:^|\\.)(?:WalletBrandUI|WalletPayResultUI|WxaLiteApp[A-Za-z0-9]*LiteUI)$")

    fun autoCompatOcrAllowed(page:PaymentPage):Boolean {
        if(!manualPackageAllowed(page.packageName) || sensitive(page) || page.texts.any(String::isNotBlank))return false
        return when(page.packageName) {
            PaymentApps.WECHAT -> page.activity in wechatAutoCompatResults ||
                wechatAutoCompatPattern.containsMatchIn(page.activity)
            PaymentApps.ALIPAY -> alipayCompatActivity.containsMatchIn(page.activity)
            else -> false
        }
    }

    /** Explicit user capture is application-independent; system/input surfaces stay excluded. */
    fun manualPackageAllowed(pkg:String?):Boolean = !pkg.isNullOrBlank() && pkg.contains('.') &&
        pkg !in setOf("com.qizhang.ledger","net.ankio.ledger","com.android.systemui","com.android.settings","android") &&
        !systemPackage.containsMatchIn(pkg)
}
