package com.focusguard.app.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * A full-screen Compose page drawn as a "Display over other apps" window (TYPE_APPLICATION_OVERLAY), the way Regain
 * shows its pages. Unlike starting an Activity from the background, phone makers (e.g. ColorOS) don't block it.
 * One instance per page: create, [show], [dismiss].
 */
class OverlayWindow(private val ctx: Context) : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    private var view: View? = null

    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store

    val isShowing: Boolean get() = view != null

    /** Adds the window. Back is routed to [onBack]. Returns false if the system refused (permission missing). */
    fun show(onBack: () -> Unit, content: @Composable () -> Unit): Boolean {
        if (view != null) return true
        savedState.performAttach()
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED

        val host = object : FrameLayout(ctx) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) onBack()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        host.setViewTreeLifecycleOwner(this)
        host.setViewTreeSavedStateRegistryOwner(this)
        host.setViewTreeViewModelStoreOwner(this)
        host.addView(ComposeView(ctx).apply { setContent(content) })

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        return try {
            ctx.getSystemService(WindowManager::class.java).addView(host, lp)
            view = host
            registry.currentState = Lifecycle.State.RESUMED
            true
        } catch (e: Exception) {
            Log.w("FocusGuard", "overlay refused", e)
            registry.currentState = Lifecycle.State.DESTROYED
            false
        }
    }

    fun dismiss() {
        val v = view ?: return
        view = null
        registry.currentState = Lifecycle.State.DESTROYED
        runCatching { ctx.getSystemService(WindowManager::class.java).removeView(v) }
        store.clear()
    }
}
