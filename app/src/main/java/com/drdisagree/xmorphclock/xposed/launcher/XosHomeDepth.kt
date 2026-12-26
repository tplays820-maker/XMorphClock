package com.drdisagree.xmorphclock.xposed.launcher

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import com.drdisagree.xmorphclock.data.source.WallpaperContract
import com.drdisagree.xmorphclock.domain.model.DepthSubject
import com.drdisagree.xmorphclock.xposed.hook.HookEnv
import com.drdisagree.xmorphclock.xposed.hook.findMethod
import com.drdisagree.xmorphclock.xposed.hook.hookAfter
import com.drdisagree.xmorphclock.xposed.hook.onEachPreDraw
import com.drdisagree.xmorphclock.xposed.prefs.ModuleFiles
import com.drdisagree.xmorphclock.xposed.prefs.ModulePrefs
import java.util.WeakHashMap
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** XOS Launcher: draws the wallpaper subject over the home screen icons and widgets. */
internal object XosHomeDepth {

    val PACKAGES = listOf("com.transsion.XOSLauncher", "com.transsion.hilauncher")

    private val views = WeakHashMap<Activity, SubjectView>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()

    private var subject: DepthSubject? = null
    private var loadedStamp = 0L

    fun start() {
        ModulePrefs.init(HookEnv.module)
        ModulePrefs.addListener { mainHandler.post(::reload) }
        val onResume = HookEnv.findClass("com.android.launcher3.Launcher")?.findMethod("onResume") { it.parameterCount == 0 }
        if (onResume == null) {
            HookEnv.log("XOS home depth: Launcher.onResume not found")
            return
        }
        onResume.hookAfter { chain, _ ->
            (chain.thisObject as? Activity)?.let(::attach)
        }
    }

    private fun attach(activity: Activity) {
        val decor = activity.window?.decorView as? ViewGroup ?: return
        if (views[activity]?.parent !== decor) {
            val view = SubjectView(activity)
            views[activity] = view
            decor.addView(view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val owner = java.lang.ref.WeakReference(activity)
            view.onEachPreDraw {
                val current = owner.get() ?: return@onEachPreDraw
                val alpha = if (onPlainHome(current, decor)) 1f else 0f
                if (view.alpha != alpha) view.alpha = alpha
            }
        }
        reload()
    }

    // Only the plain home screen: no app drawer, recents, folder or popup menu
    private fun onPlainHome(activity: Activity, decor: ViewGroup): Boolean {
        val normal = runCatching {
            val manager = activity.javaClass.getMethod("getStateManager").invoke(activity)!!
            val state = manager.javaClass.getMethod("getState").invoke(manager)
            val expected = activity.classLoader.loadClass("com.android.launcher3.LauncherState").getField("NORMAL").get(null)
            state === expected
        }.getOrDefault(true)
        return normal && !hasOverlay(decor, 0)
    }

    private fun hasOverlay(group: ViewGroup, depth: Int): Boolean {
        for (index in 0 until group.childCount) {
            val child = group.getChildAt(index)
            if (child.visibility != View.VISIBLE) continue
            val name = child.javaClass.simpleName
            if (name.endsWith("Folder") || name.contains("Popup")) return true
            // overlays sit in the drag layer, a few levels below the window
            if (depth < OVERLAY_DEPTH && child is ViewGroup && hasOverlay(child, depth + 1)) return true
        }
        return false
    }

    private fun reload() {
        val stamp = if (ModulePrefs.depthEnabled) ModulePrefs.depthStamp else 0L
        if (stamp == loadedStamp) {
            invalidate()
            return
        }
        loadedStamp = stamp
        if (stamp == 0L) {
            subject = null
            invalidate()
            return
        }
        worker.execute {
            val next = load()
            mainHandler.post {
                subject = next
                // try again on the next resume if the file was not ready
                if (next == null) loadedStamp = 0L
                invalidate()
            }
        }
    }

    private fun load(): DepthSubject? = try {
        ModulePrefs.depthArea?.let { area ->
            ModuleFiles.open(WallpaperContract.DEPTH_FILE, preferApp = true)?.use { descriptor ->
                BitmapFactory.decodeFileDescriptor(descriptor.fileDescriptor)
            }?.let { DepthSubject(it, area) }
        }
    } catch (throwable: Throwable) {
        HookEnv.log("XOS home depth: subject unavailable", throwable)
        null
    }

    private fun invalidate() {
        views.values.toList().forEach { it.invalidate() }
    }

    private class SubjectView(context: Context) : View(context) {

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val frame = RectF()
        private val location = IntArray(2)

        override fun onDraw(canvas: Canvas) {
            val current = subject ?: return
            val bitmap: Bitmap = current.bitmap
            val screen = context.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            // portrait only: the cutout was made from the portrait wallpaper
            if (screen.width() > screen.height()) return
            getLocationOnScreen(location)
            val area = current.area
            frame.set(
                area.left * screen.width() - location[0],
                area.top * screen.height() - location[1],
                area.right * screen.width() - location[0],
                area.bottom * screen.height() - location[1]
            )
            paint.alpha = (ModulePrefs.depthOpacity * OPAQUE).roundToInt()
            canvas.drawBitmap(bitmap, null, frame, paint)
        }
    }

    private const val OPAQUE = 255f
    private const val OVERLAY_DEPTH = 3
}
