package com.drdisagree.xmorphclock.xposed.adapter

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import com.drdisagree.xmorphclock.xposed.clock.ClockHost
import com.drdisagree.xmorphclock.xposed.clock.DepthLayer
import com.drdisagree.xmorphclock.xposed.hook.HookEnv
import com.drdisagree.xmorphclock.xposed.hook.findMethod
import com.drdisagree.xmorphclock.xposed.hook.hookAfter
import com.drdisagree.xmorphclock.xposed.hook.onEachPreDraw
import com.drdisagree.xmorphclock.xposed.report.HookReporter
import java.lang.reflect.Method
import java.util.WeakHashMap

/** Infinix XOS / Transsion: hides the ROM clock and draws ours in a sibling slot. */
class TranssionClockAdapter : ClockAdapter {

    override val name = "TrClockSection"

    private val section: Class<*>? by lazy { HookEnv.findClass(SECTION_CLASS) }
    private val addViews: Method? by lazy { section?.findMethod("addViews") { it.parameterCount == 1 } }
    private val bindData: Method? by lazy { section?.findMethod("bindData") { it.parameterCount == 1 } }
    private val applyConstraints: Method? by lazy { section?.findMethod("applyConstraints") { it.parameterCount == 1 } }
    private val constraints: ConstraintSetAccess? by lazy {
        applyConstraints?.parameterTypes?.firstOrNull()?.let { constraintSetAccess(it) }
    }

    private val slots = WeakHashMap<ViewGroup, View>()

    override fun isSupported(): Boolean =
        addViews != null && bindData != null && applyConstraints != null && constraints != null

    override fun probes(): Map<String, Boolean> = linkedMapOf(
        "TrClockSection" to (section != null),
        "addViews" to (addViews != null),
        "bindData" to (bindData != null),
        "applyConstraints" to (applyConstraints != null),
        "ConstraintSet" to (constraints != null)
    )

    override fun install(host: ClockHost) {
        listOfNotNull(addViews, bindData).forEach { method ->
            method.hookAfter { chain, _ ->
                (chain.args.getOrNull(0) as? ViewGroup)?.let { watch(host, it) }
            }
        }
        applyConstraints?.hookAfter { chain, _ ->
            HookReporter.count("trApplyConstraints")
            val set = chain.args.getOrNull(0) ?: return@hookAfter
            slots.forEach { (root, slot) -> constrain(set, root, slot) }
        }
    }

    private val depthLayers = WeakHashMap<ViewGroup, View>()
    private val watched = WeakHashMap<ViewGroup, Boolean>()

    private fun watch(host: ClockHost, root: ViewGroup) {
        if (watched.put(root, true) != null) return
        HookReporter.count("trWatch")
        root.onEachPreDraw { sync(host, root) }
    }

    @SuppressLint("DiscouragedApi")
    private fun sync(host: ClockHost, root: ViewGroup) {
        val id = root.resources.getIdentifier(CLOCK_ID, "id", root.context.packageName)
        val stock: View = (if (id == 0) null else root.findViewById<View>(id)) ?: return
        if (stock.parent !== root) return

        if (!host.isEnabled) {
            stock.transitionAlpha = 1f
            slots.remove(root)?.let { root.removeView(it) }
            depthLayers.remove(root)?.let { root.removeView(it) }
            return
        }

        // transitionAlpha is left alone by the ROM's own alpha and visibility changes
        if (stock.transitionAlpha != 0f) stock.transitionAlpha = 0f

        val slot = slots[root] ?: host.createSlot(stock.context, large = true, pinned = true).also {
            it.id = View.generateViewId()
            slots[root] = it
        }
        if (slot.parent !== root) {
            (slot.parent as? ViewGroup)?.removeView(slot)
            root.addView(slot)
            reapply(root, slot)
            HookReporter.adapter(name)
        }
        // the wallpaper subject goes directly above our clock
        val layer = depthLayers[root] ?: DepthLayer(stock.context).also {
            it.id = View.generateViewId()
            depthLayers[root] = it
        }
        if (layer.parent !== root) {
            (layer.parent as? ViewGroup)?.removeView(layer)
            root.addView(
                layer,
                root.indexOfChild(slot) + 1,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            )
        }
        if (layer.visibility != stock.visibility) layer.visibility = stock.visibility

        if (slot.visibility != stock.visibility) slot.visibility = stock.visibility
        if (slot.alpha != stock.alpha) slot.alpha = stock.alpha
    }

    private fun reapply(root: ViewGroup, slot: View) {
        val type = applyConstraints?.parameterTypes?.firstOrNull() ?: return
        try {
            val set = type.getDeclaredConstructor().newInstance()
            type.methods.first { it.name == "clone" && it.parameterCount == 1 && it.parameterTypes[0].isInstance(root) }
                .invoke(set, root)
            constrain(set, root, slot)
            type.methods.first { it.name == "applyTo" && it.parameterCount == 1 }.invoke(set, root)
        } catch (throwable: Throwable) {
            HookEnv.log("XOS clock constraints failed", throwable)
        }
    }

    @SuppressLint("DiscouragedApi")
    private fun constrain(set: Any, root: ViewGroup, slot: View) {
        val access = constraints ?: return
        val stockId = root.resources.getIdentifier(CLOCK_ID, "id", root.context.packageName)
        if (slot.parent !== root || stockId == 0) return
        try {
            access.wrapHeight(set, slot.id)
            access.spanParent(set, slot.id)
            access.alignTop(set, slot.id, stockId)
        } catch (throwable: Throwable) {
            HookEnv.log("XOS clock constraints failed", throwable)
        }
    }
}

private const val SECTION_CLASS = "com.android.systemui.keyguard.ui.sections.TrClockSection"
private const val CLOCK_ID = "lockscreen_clock_view"
