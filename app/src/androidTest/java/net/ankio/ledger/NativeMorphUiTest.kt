package net.ankio.ledger

import android.animation.ValueAnimator
import android.graphics.drawable.ColorDrawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.ankio.ledger.ui.LedgerWebBridge
import net.ankio.ledger.ui.MainActivity
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real native sheets and JavaScript geometry, including interrupted surface transitions. */
@RunWith(AndroidJUnit4::class)
class NativeMorphUiTest {
    @Test fun closingStageKeepsFadedContentUntilRemoval() {
        org.junit.Assume.assumeTrue(ValueAnimator.areAnimatorsEnabled())
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            WebUiProbe(scenario).ready()
            scenario.onActivity { it.showAbout() }
            waitFor(scenario) { it.window.decorView.findViewWithTag<View>("about-page")?.width?.let { w -> w>0 }==true }
            SystemClock.sleep(500)
            var removedAlpha=-1f
            scenario.onActivity { activity ->
                val page=activity.window.decorView.findViewWithTag<View>("about-page")!!
                activity.pageHost.setOnHierarchyChangeListener(object:ViewGroup.OnHierarchyChangeListener {
                    override fun onChildViewAdded(parent:View?,child:View?) {}
                    override fun onChildViewRemoved(parent:View?,child:View?) {
                        if(child?.tag=="native-morph-stage")removedAlpha=page.alpha
                    }
                })
                activity.modelPage!!.dismiss()
                animation(activity)!!.end()
                assertNull(activity.modelPage)
                activity.pageHost.setOnHierarchyChangeListener(null)
            }
            assertEquals("The close endpoint must not restore opaque content during teardown",0f,removedAlpha,.01f)
        }
    }
    @Test fun aboutUsesFluidOriginAndPrivacyOpensCenteredDialog() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val web=WebUiProbe(scenario);web.ready()
            scenario.onActivity { activity ->
                LedgerWebBridge(activity).aboutFrom(bounds(activity))
            }
            waitFor(scenario) { it.window.decorView.findViewWithTag<View>("about-page")?.width?.let { width -> width>0 }==true }
            scenario.onActivity { activity ->
                val page=activity.window.decorView.findViewWithTag<View>("about-page")!!
                val surface=activity.window.decorView.findViewWithTag<View>("native-morph-surface")!!
                val stage=activity.window.decorView.findViewWithTag<View>("native-morph-stage")!!
                if(ValueAnimator.areAnimatorsEnabled()) {
                    val animation=animation(activity)!!
                    animation.pause();animation.setCurrentFraction(0f)
                    assertEquals(48,surface.layoutParams.width)
                    assertEquals(48,surface.layoutParams.height)
                    animation.setCurrentFraction(.08f)
                    assertTrue("Panel expands from the tapped control",surface.layoutParams.width>48)
                    assertTrue("Content reveals during expansion",page.alpha>0f && page.alpha<1f)
                    val dim=(stage.background as ColorDrawable).alpha
                    assertTrue("Scrim fades with the surface",dim in 1..55)
                    val alpha=page.alpha
                    activity.modelPage!!.dismiss()
                    assertEquals("Interrupted close keeps the presented opacity",alpha,page.alpha,.03f)
                } else activity.modelPage!!.dismiss()
            }
            waitFor(scenario) { it.modelPage==null }
            // 隐私与许可改为居中弹窗：关闭按钮固定在滚动区外，不随正文滚动。
            scenario.onActivity { it.privacy() }
            waitFor(scenario) {
                val sheet=it.privacyDialog
                sheet?.dialog?.isShowing==true && sheet.dialog.window?.decorView?.let { decor -> decor.width>0 && decor.height>0 }==true
            }
            scenario.onActivity { activity ->
                assertNull(activity.modelPage)
                val sheet=activity.privacyDialog!!
                val buttons=children(sheet.dialog.window!!.decorView).filterIsInstance<Button>()
                buttons.single { it.text.toString()=="查看完整说明" }.performClick()
            }
            SystemClock.sleep(150)
            var closeY=-1
            scenario.onActivity { activity ->
                val decor=activity.privacyDialog!!.dialog.window!!.decorView
                val close=children(decor).filterIsInstance<Button>().single { it.text.toString()=="关闭" }
                val scrolls=children(decor).filterIsInstance<ScrollView>()
                assertTrue("Privacy dialog body is scrollable",scrolls.isNotEmpty())
                assertFalse("Close stays outside the scrolling body",children(close).any { it is ScrollView } ||
                    generateSequence(close.parent as? View) { it.parent as? View }.any { it is ScrollView })
                val initial=IntArray(2).also(close::getLocationOnScreen)[1];closeY=initial
                scrolls.forEach { body -> body.scrollTo(0,body.getChildAt(0).height) }
                assertTrue("Expanded privacy body can scroll",scrolls.any { it.scrollY>0 })
                assertEquals("Close stays fixed while body scrolls",initial,IntArray(2).also(close::getLocationOnScreen)[1])
                assertTrue("Close stays visible",close.isShown)
            }
            scenario.onActivity { it.privacyDialog!!.dialog.onBackPressed() }
            waitFor(scenario) { it.privacyDialog==null && it.modelPage==null }
            scenario.onActivity { assertFalse(it.isFinishing) }
        }
    }

    @Test fun malformedOrOffscreenOriginsCannotOpenNativeSurfaces() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val web=WebUiProbe(scenario);web.ready()
            scenario.onActivity { activity ->
                val bridge=LedgerWebBridge(activity)
                val valid=JSONObject(bounds(activity))
                listOf("not-json","{}",valid.toString().repeat(30),
                    JSONObject(valid.toString()).put("left",-1).toString(),
                    JSONObject(valid.toString()).put("top",activity.webView.height+1).toString(),
                    JSONObject(valid.toString()).put("width",0).toString(),
                    JSONObject(valid.toString()).put("radius",-1).toString(),
                    JSONObject(valid.toString()).put("viewportWidth",0).toString()
                ).forEach { input -> bridge.aboutFrom(input);bridge.privacyFrom(input) }
                assertNull(activity.modelPage)
                assertNull(activity.privacyDialog)
                bridge.aboutFrom(valid.toString())
                assertNotNull(activity.modelPage)
                activity.modelPage!!.dismiss(false)
            }
        }
    }

    private fun bounds(activity:MainActivity)=JSONObject().put("left",12).put("top",50)
        .put("width",48).put("height",48).put("radius",24)
        .put("viewportWidth",activity.webView.width).toString()

    private fun animation(activity:MainActivity)=activity.modelPage?.let { page ->
        page.javaClass.getDeclaredField("animator").apply { isAccessible=true }.get(page) as? ValueAnimator
    }
    private fun children(view:View):List<View> = listOf(view)+if(view is ViewGroup)(0 until view.childCount).flatMap { children(view.getChildAt(it)) } else emptyList()
    private fun waitFor(scenario:ActivityScenario<MainActivity>,condition:(MainActivity)->Boolean) {
        val deadline=SystemClock.elapsedRealtime()+5000
        var result=false
        while(!result && SystemClock.elapsedRealtime()<deadline) {
            scenario.onActivity { result=condition(it) };if(!result)SystemClock.sleep(30)
        }
        assertTrue("Native sheet did not reach expected state",result)
    }
}
