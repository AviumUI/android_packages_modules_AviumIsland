/*
 * Copyright (C) 2026 The AviumUI Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.avium.systemui.island.ui.window

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.RenderNode
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.hardware.display.DisplayManager
import android.view.Gravity
import android.view.MotionEvent
import android.view.RoundedCorner
import android.view.Surface
import android.view.SurfaceControl
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.platform.compositionContext
import androidx.compose.ui.platform.createLifecycleAwareWindowRecomposer
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.android.internal.R as InternalR
import com.android.internal.policy.SystemBarUtils
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.avium.systemui.island.domain.AviumIslandInteractor
import org.avium.systemui.island.domain.IslandLaunchTransitionHost
import org.avium.systemui.island.model.CutoutClassification
import org.avium.systemui.island.model.CutoutGeometry
import org.avium.systemui.island.model.HorizontalPillMode
import org.avium.systemui.island.model.IslandAnchorEdge
import org.avium.systemui.island.model.IslandEligibility
import org.avium.systemui.island.model.IslandLaunchOrigin
import org.avium.systemui.island.model.VerticalPillMode
import org.avium.systemui.island.ui.compose.AviumDynamicIslandOverlay
import org.avium.systemui.plugin.island.AviumIslandHostBridge
import org.avium.systemui.plugin.island.IslandLaunchTransitionCallback

class AviumIslandWindowRootView(
    private val host: AviumIslandHostBridge,
    private val hostContext: Context,
    private val basePluginContext: Context,
    private val interactor: AviumIslandInteractor,
) : FrameLayout(hostContext), IslandLaunchTransitionHost {

    private class IslandViewTreeOwner :
        LifecycleOwner,
        SavedStateRegistryOwner,
        OnBackPressedDispatcherOwner {

        private val lifecycleRegistry = LifecycleRegistry(this)
        private val savedStateRegistryController =
            SavedStateRegistryController.create(this).apply {
                performAttach()
                performRestore(null)
            }
        override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()

        override val lifecycle: Lifecycle
            get() = lifecycleRegistry

        override val savedStateRegistry: SavedStateRegistry
            get() = savedStateRegistryController.savedStateRegistry

        fun onAttached() {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }

        fun onDetached() {
            if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
                lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
            }
        }
    }

    private enum class ShadeForwardState {
        IDLE,
        PENDING,
        FORWARDING,
        LOCKED_TO_ISLAND,
    }

    private val touchSlop = ViewConfiguration.get(hostContext).scaledTouchSlop.toFloat()
    private var shadeForwardState = ShadeForwardState.IDLE
    private var shadeDownX = 0f
    private var shadeDownY = 0f
    private val cachedShadeEvents = ArrayList<MotionEvent>(8)

    private val currentTouchableRegion = Region()
    private var cutoutGeometryState by mutableStateOf(computeCutoutGeometry())
    private var activePluginContext by mutableStateOf(basePluginContext)
    private var configVersion by mutableIntStateOf(0)
    private var viewTreeOwner: IslandViewTreeOwner? = null
    private var contentInitialized = false
    private var lastCaptureEnabledLayerId: Int = -1
    private val rootLocationOnScreen = IntArray(2)
    private val islandLocationOnScreen = IntArray(2)

    private val composeView =
        ComposeView(hostContext).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            clipChildren = false
            clipToPadding = false
            fitsSystemWindows = false
            layoutParams =
                LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.MATCH_PARENT,
                )
        }

    /**
     * Dedicated below-status-bar overlay window (TYPE_APPLICATION_OVERLAY, Z=11 < TYPE_STATUS_BAR
     * Z=15, > APPLICATION_LAYER Z=2) that hosts [launchShellView] and receives the reparented
     * opening app window leash during island-to-app launch transitions. Keeping the expanding app
     * below the status bar prevents the status bar from being covered during the 500ms animation
     * and abruptly flashing back in at animation end.
     */
    val launchOverlayRoot: FrameLayout =
        FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            fitsSystemWindows = false
            visibility = View.GONE
            layoutParams =
                ViewGroup.LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.MATCH_PARENT,
                )
        }

    /**
     * Frame-synchronized morphing backdrop rendered inside [launchOverlayRoot] right underneath
     * [TransitionAnimator]'s overlay layer and the reparented opening app leash.
     * Bridges the Dynamic Island pill/card seamlessly into the expanding app window and morphs
     * its corner radius smoothly into the physical display corner radius.
     */
    private val launchShellView =
        LaunchMorphShellView(context).apply {
            visibility = View.GONE
            isClickable = false
            isFocusable = false
            layoutParams =
                LayoutParams(
                    LayoutParams.MATCH_PARENT,
                    LayoutParams.MATCH_PARENT,
                )
        }

    private val internalInsetsListener =
        ViewTreeObserver.OnComputeInternalInsetsListener { info ->
            ensureVisibleInScreenCapture()
            info.setTouchableInsets(ViewTreeObserver.InternalInsetsInfo.TOUCHABLE_INSETS_REGION)
            info.touchableRegion.set(currentTouchableRegion)
        }

    private fun ensureVisibleInScreenCapture() {
        val sc = viewRootImpl?.surfaceControl ?: return
        if (!sc.isValid) {
            lastCaptureEnabledLayerId = -1
            return
        }
        val layerId = sc.layerId
        if (layerId > 0 && layerId != lastCaptureEnabledLayerId) {
            SurfaceControl.Transaction().use { tx ->
                tx.setSkipScreenshot(sc, false).apply()
            }
            lastCaptureEnabledLayerId = layerId
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        ensureVisibleInScreenCapture()
        super.dispatchDraw(canvas)
    }

    init {
        clipChildren = false
        clipToPadding = false
        fitsSystemWindows = false
        layoutParams =
            ViewGroup.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.MATCH_PARENT,
            )
        addView(composeView)
        launchOverlayRoot.addView(launchShellView)
    }

    private fun captureOriginHardwareBitmap(origin: IslandLaunchOrigin): Bitmap? {
        val w = (origin.rightPx - origin.leftPx).coerceAtLeast(1)
        val h = (origin.bottomPx - origin.topPx).coerceAtLeast(1)
        if (w <= 1 || h <= 1 || !isAttachedToWindow || composeView.width <= 0 || composeView.height <= 0) {
            return null
        }
        return try {
            getLocationOnScreen(islandLocationOnScreen)
            val localLeft = origin.leftPx - islandLocationOnScreen[0]
            val localTop = origin.topPx - islandLocationOnScreen[1]
            val node = RenderNode("AviumIslandLaunchSnap")
            node.setPosition(0, 0, w, h)
            val rc = node.beginRecording(w, h)
            try {
                rc.translate(-localLeft.toFloat(), -localTop.toFloat())
                composeView.draw(rc)
            } finally {
                node.endRecording()
            }
            val bmp = HardwareRenderer.createHardwareBitmap(node, w, h)
            node.discardDisplayList()
            bmp
        } catch (t: Throwable) {
            Log.w("AviumIslandRoot", "Failed to capture island origin hardware snapshot", t)
            null
        }
    }

    override fun createLaunchTransitionCallback(
        origin: IslandLaunchOrigin,
        onWillAnimate: (Boolean) -> Unit,
        onAnimationStart: () -> Unit,
        onAnimationFinishedOrCancelled: () -> Unit,
    ): IslandLaunchTransitionCallback? {
        val hostRoot: ViewGroup =
            if (launchOverlayRoot.isAttachedToWindow && launchOverlayRoot.viewRootImpl != null) {
                launchOverlayRoot
            } else if (isAttachedToWindow && viewRootImpl != null) {
                this@AviumIslandWindowRootView
            } else {
                return null
            }
        var pendingSnapshot: Bitmap? = captureOriginHardwareBitmap(origin)
        activePendingLaunchSnapshot?.recycle()
        activePendingLaunchSnapshot = pendingSnapshot
        return object : IslandLaunchTransitionCallback {
            override fun getTransitionContainer(): ViewGroup = hostRoot

            override fun getInitialBounds(): Rect =
                Rect(origin.leftPx, origin.topPx, origin.rightPx, origin.bottomPx)

            override fun getTopCornerRadiusPx(): Float = origin.cornerRadiusPx

            override fun getBottomCornerRadiusPx(): Float = origin.cornerRadiusPx

            override fun onIntentStarted(willAnimate: Boolean) {
                if (!willAnimate) {
                    if (activePendingLaunchSnapshot === pendingSnapshot) {
                        activePendingLaunchSnapshot = null
                    }
                    pendingSnapshot?.recycle()
                    pendingSnapshot = null
                }
                onWillAnimate(willAnimate)
            }

            override fun onTransitionAnimationStart(isExpandingFullyAbove: Boolean) {
                if (hostRoot.visibility != View.VISIBLE) {
                    hostRoot.visibility = View.VISIBLE
                }
                hostRoot.getLocationOnScreen(rootLocationOnScreen)
                val snap = pendingSnapshot
                if (activePendingLaunchSnapshot === snap) {
                    activePendingLaunchSnapshot = null
                }
                pendingSnapshot = null
                launchShellView.startMorph(
                    origin = origin,
                    snapshot = snap,
                    rootOffsetX = rootLocationOnScreen[0],
                    rootOffsetY = rootLocationOnScreen[1],
                )
                onAnimationStart()
            }

            override fun onTransitionAnimationProgress(
                progress: Float,
                linearProgress: Float,
                top: Int,
                bottom: Int,
                left: Int,
                right: Int,
                topCornerRadius: Float,
                bottomCornerRadius: Float,
                visible: Boolean,
            ) {
                hostRoot.getLocationOnScreen(rootLocationOnScreen)
                launchShellView.updateMorph(
                    top = top,
                    bottom = bottom,
                    left = left,
                    right = right,
                    topCornerRadius = topCornerRadius,
                    bottomCornerRadius = bottomCornerRadius,
                    visible = visible,
                    linearProgress = linearProgress,
                    rootOffsetX = rootLocationOnScreen[0],
                    rootOffsetY = rootLocationOnScreen[1],
                )
            }

            override fun onTransitionAnimationEnd(isExpandingFullyAbove: Boolean) {
                pendingSnapshot?.recycle()
                pendingSnapshot = null
                launchShellView.endMorph()
                onAnimationFinishedOrCancelled()
            }

            override fun onTransitionAnimationCancelled(newKeyguardOccludedState: Boolean?) {
                if (activePendingLaunchSnapshot === pendingSnapshot) {
                    activePendingLaunchSnapshot = null
                }
                pendingSnapshot?.recycle()
                pendingSnapshot = null
                launchShellView.endMorph()
                onAnimationFinishedOrCancelled()
            }
        }
    }

    private var activePendingLaunchSnapshot: Bitmap? = null
    private val displayManager: DisplayManager? = context.getSystemService(DisplayManager::class.java)
    private val displayListener =
        object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                val myDisplayId = display?.displayId ?: android.view.Display.DEFAULT_DISPLAY
                if (displayId != myDisplayId) return
                val updated = computeCutoutGeometry(rootWindowInsets)
                if (
                    updated.displayRotation != cutoutGeometryState.displayRotation ||
                        updated.anchorEdge != cutoutGeometryState.anchorEdge ||
                        updated.classification != cutoutGeometryState.classification
                ) {
                    interactor.onDisplayRotationChanged()
                    interactor.clearNativeViewCache()
                    applyCutoutGeometry(updated)
                }
            }
        }

    override fun forceEndLaunchMorph() {
        post {
            activePendingLaunchSnapshot?.let { bmp ->
                if (!bmp.isRecycled) bmp.recycle()
            }
            activePendingLaunchSnapshot = null
            launchShellView.endMorph()
        }
    }

    private class LaunchMorphShellView(context: Context) : View(context) {
        private val shellDrawable = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE }
        private val rimDrawable = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(AndroidColor.TRANSPARENT)
        }
        private val radii = FloatArray(8)
        private val curRectF = RectF()
        private val dstRectF = RectF()
        private val clipPath = Path()
        private val snapshotPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val rimStrokePx = (0.85f * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
        private var baseBgColor: Int = AndroidColor.BLACK
        private var snapshotBitmap: Bitmap? = null
        private var originWidthPx: Int = 0
        private var originHeightPx: Int = 0
        private var active: Boolean = false

        fun startMorph(
            origin: IslandLaunchOrigin,
            snapshot: Bitmap?,
            rootOffsetX: Int,
            rootOffsetY: Int,
        ) {
            recycleSnapshot()
            snapshotBitmap = snapshot
            originWidthPx = (origin.rightPx - origin.leftPx).coerceAtLeast(1)
            originHeightPx = (origin.bottomPx - origin.topPx).coerceAtLeast(1)
            baseBgColor = origin.backgroundColorArgb
            shellDrawable.setColor(baseBgColor)
            rimDrawable.setStroke(rimStrokePx, AndroidColor.argb(46, 255, 255, 255))
            applyBoundsAndRadii(
                left = origin.leftPx - rootOffsetX,
                top = origin.topPx - rootOffsetY,
                right = origin.rightPx - rootOffsetX,
                bottom = origin.bottomPx - rootOffsetY,
                topRadius = origin.cornerRadiusPx,
                bottomRadius = origin.cornerRadiusPx,
            )
            active = true
            visibility = VISIBLE
            invalidate()
        }

        fun updateMorph(
            top: Int,
            bottom: Int,
            left: Int,
            right: Int,
            topCornerRadius: Float,
            bottomCornerRadius: Float,
            visible: Boolean,
            linearProgress: Float,
            rootOffsetX: Int,
            rootOffsetY: Int,
        ) {
            if (!visible) {
                if (visibility == VISIBLE) {
                    visibility = INVISIBLE
                }
                return
            }
            val rimAlpha =
                ((1f - (linearProgress / 0.24f).coerceIn(0f, 1f)) * 46f).roundToInt().coerceIn(0, 46)
            rimDrawable.setStroke(rimStrokePx, AndroidColor.argb(rimAlpha, 255, 255, 255))
            applyBoundsAndRadii(
                left = left - rootOffsetX,
                top = top - rootOffsetY,
                right = right - rootOffsetX,
                bottom = bottom - rootOffsetY,
                topRadius = topCornerRadius,
                bottomRadius = bottomCornerRadius,
            )
            active = true
            if (visibility != VISIBLE) {
                visibility = VISIBLE
            }
            invalidate()
        }

        fun endMorph() {
            active = false
            visibility = GONE
            recycleSnapshot()
        }

        private fun recycleSnapshot() {
            val prev = snapshotBitmap
            snapshotBitmap = null
            if (prev != null && !prev.isRecycled) {
                prev.recycle()
            }
        }

        private fun applyBoundsAndRadii(
            left: Int,
            top: Int,
            right: Int,
            bottom: Int,
            topRadius: Float,
            bottomRadius: Float,
        ) {
            shellDrawable.setBounds(left, top, right, bottom)
            rimDrawable.setBounds(left, top, right, bottom)
            curRectF.set(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
            val tr = topRadius.coerceAtLeast(0f)
            val br = bottomRadius.coerceAtLeast(0f)
            radii[0] = tr
            radii[1] = tr
            radii[2] = tr
            radii[3] = tr
            radii[4] = br
            radii[5] = br
            radii[6] = br
            radii[7] = br
            shellDrawable.cornerRadii = radii
            rimDrawable.cornerRadii = radii
        }

        override fun onDraw(canvas: Canvas) {
            if (!active) return
            shellDrawable.draw(canvas)
            val bmp = snapshotBitmap
            if (bmp != null && !bmp.isRecycled && originWidthPx > 0 && originHeightPx > 0) {
                val widthRatio = curRectF.width() / originWidthPx.toFloat()
                val heightRatio = curRectF.height() / originHeightPx.toFloat()
                val scale = min(widthRatio, heightRatio)
                val dstW = originWidthPx * scale
                val dstH = originHeightPx * scale
                val cx = curRectF.centerX()
                val cy = curRectF.centerY()
                dstRectF.set(cx - dstW * 0.5f, cy - dstH * 0.5f, cx + dstW * 0.5f, cy + dstH * 0.5f)
                clipPath.reset()
                clipPath.addRoundRect(curRectF, radii, Path.Direction.CW)
                val save = canvas.save()
                canvas.clipPath(clipPath)
                canvas.drawBitmap(bmp, null, dstRectF, snapshotPaint)
                canvas.restoreToCount(save)
            }
            rimDrawable.draw(canvas)
        }
    }

    fun disposeForPluginDestroy() {
        shadeForwardState = ShadeForwardState.IDLE
        clearCachedShadeEvents()
        activePendingLaunchSnapshot?.let { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        activePendingLaunchSnapshot = null
        launchShellView.endMorph()
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        composeView.disposeComposition()
        viewTreeOwner?.onDetached()
        viewTreeOwner = null
        setViewTreeLifecycleOwner(null)
        setViewTreeSavedStateRegistryOwner(null)
        setTag(androidx.activity.R.id.view_tree_on_back_pressed_dispatcher_owner, null)
        compositionContext = null
        contentInitialized = false
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val owner = IslandViewTreeOwner()
        viewTreeOwner = owner
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        setViewTreeOnBackPressedDispatcherOwner(owner)
        owner.onAttached()
        compositionContext = createLifecycleAwareWindowRecomposer()
        if (!contentInitialized) {
            contentInitialized = true
            composeView.setContent {
                val currentPluginCtx = activePluginContext
                val colorScheme = remember(configVersion) { dynamicDarkColorScheme(hostContext) }
                CompositionLocalProvider(LocalContext provides currentPluginCtx) {
                    MaterialTheme(colorScheme = colorScheme) {
                        AviumDynamicIslandOverlay(
                            interactor = interactor,
                            cutoutGeometry = cutoutGeometryState,
                            onTouchableBoundsChanged = ::updateTouchableRegion,
                        )
                    }
                }
            }
        }
        viewTreeObserver.addOnComputeInternalInsetsListener(internalInsetsListener)
        runCatching { displayManager?.registerDisplayListener(displayListener, handler) }
        applyCutoutGeometry(computeCutoutGeometry())
        post { ensureVisibleInScreenCapture() }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            ensureVisibleInScreenCapture()
            post { ensureVisibleInScreenCapture() }
        } else {
            lastCaptureEnabledLayerId = -1
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) {
            val updated = computeCutoutGeometry(rootWindowInsets)
            applyCutoutGeometry(updated)
        }
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        val updated = computeCutoutGeometry(insets)
        applyCutoutGeometry(updated)
        return super.onApplyWindowInsets(insets)
    }

    override fun onDetachedFromWindow() {
        shadeForwardState = ShadeForwardState.IDLE
        clearCachedShadeEvents()
        activePendingLaunchSnapshot?.let { bmp ->
            if (!bmp.isRecycled) bmp.recycle()
        }
        activePendingLaunchSnapshot = null
        launchShellView.endMorph()
        runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        viewTreeObserver.removeOnComputeInternalInsetsListener(internalInsetsListener)
        composeView.disposeComposition()
        viewTreeOwner?.onDetached()
        viewTreeOwner = null
        setViewTreeLifecycleOwner(null)
        setViewTreeSavedStateRegistryOwner(null)
        setTag(androidx.activity.R.id.view_tree_on_back_pressed_dispatcher_owner, null)
        compositionContext = null
        contentInitialized = false
        super.onDetachedFromWindow()
    }

    override fun onConfigurationChanged(newConfig: Configuration?) {
        super.onConfigurationChanged(newConfig)
        if (newConfig != null) {
            val updatedPluginCtx =
                runCatching { basePluginContext.createConfigurationContext(newConfig) }
                    .getOrDefault(basePluginContext)
            activePluginContext = updatedPluginCtx
            interactor.updatePluginContext(updatedPluginCtx)
        }
        configVersion++
        val updated = computeCutoutGeometry(null)
        if (updated.displayRotation != cutoutGeometryState.displayRotation ||
            updated.anchorEdge != cutoutGeometryState.anchorEdge ||
            updated.classification != cutoutGeometryState.classification
        ) {
            interactor.onDisplayRotationChanged()
        }
        interactor.clearNativeViewCache()
        applyCutoutGeometry(updated)
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev == null) return false
        if (ev.action == MotionEvent.ACTION_OUTSIDE) {
            if (interactor.uiState.value.isExpanded) {
                interactor.collapseIsland()
            }
            return false
        }

        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            clearCachedShadeEvents()
            val state = interactor.uiState.value
            val canForwardToShade =
                !cutoutGeometryState.isVertical &&
                    !state.isExpanded &&
                    !state.isLaunchingActivity &&
                    runCatching { host.areShadePanelsEnabled() }.getOrDefault(true)
            if (canForwardToShade) {
                shadeForwardState = ShadeForwardState.PENDING
                shadeDownX = ev.x
                shadeDownY = ev.y
                cachedShadeEvents.add(MotionEvent.obtain(ev))
            } else {
                shadeForwardState = ShadeForwardState.IDLE
            }
            return super.dispatchTouchEvent(ev)
        }

        if (shadeForwardState == ShadeForwardState.FORWARDING) {
            dispatchMotionEventToShade(ev)
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                shadeForwardState = ShadeForwardState.IDLE
                clearCachedShadeEvents()
            }
            return true
        }

        if (shadeForwardState == ShadeForwardState.PENDING) {
            when (action) {
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - shadeDownX
                    val dy = ev.y - shadeDownY
                    val absDx = abs(dx)
                    if (dy > touchSlop && dy > absDx * 1.15f) {
                        shadeForwardState = ShadeForwardState.FORWARDING
                        val cancelEv = MotionEvent.obtain(ev)
                        cancelEv.action = MotionEvent.ACTION_CANCEL
                        try {
                            super.dispatchTouchEvent(cancelEv)
                        } finally {
                            cancelEv.recycle()
                        }
                        notifyShadeExpansionIntent(shadeDownX)
                        for (cached in cachedShadeEvents) {
                            dispatchMotionEventToShade(cached)
                        }
                        clearCachedShadeEvents()
                        dispatchMotionEventToShade(ev)
                        return true
                    } else if ((absDx > touchSlop && absDx >= abs(dy)) || dy < -touchSlop) {
                        shadeForwardState = ShadeForwardState.LOCKED_TO_ISLAND
                        clearCachedShadeEvents()
                    } else if (cachedShadeEvents.size < 32) {
                        cachedShadeEvents.add(MotionEvent.obtain(ev))
                    }
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    shadeForwardState = ShadeForwardState.IDLE
                    clearCachedShadeEvents()
                }
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            shadeForwardState = ShadeForwardState.IDLE
            clearCachedShadeEvents()
        }

        return super.dispatchTouchEvent(ev)
    }

    private fun notifyShadeExpansionIntent(downX: Float) {
        runCatching {
            val isRtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
            val sbWidth = width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            host.setShadeExpansionIntent(downX, context.displayId, sbWidth, isRtl)
        }
    }

    private fun dispatchMotionEventToShade(ev: MotionEvent) {
        runCatching { host.forwardMotionEventToShade(ev) }
            .onFailure { t -> Log.w("AviumIslandRoot", "Failed forwarding downward swipe to shade", t) }
    }

    private fun clearCachedShadeEvents() {
        for (ev in cachedShadeEvents) {
            ev.recycle()
        }
        cachedShadeEvents.clear()
    }

    private fun updateTouchableRegion(rects: List<Rect>) {
        val next = Region()
        for (r in rects) {
            if (!r.isEmpty) {
                next.op(r, Region.Op.UNION)
            }
        }
        if (next != currentTouchableRegion) {
            currentTouchableRegion.set(next)
            viewRootImpl?.setTouchableRegion(currentTouchableRegion)
        }
    }

    private fun resolveScreenCornerRadiusPx(
        insets: WindowInsets?,
        density: Float,
    ): Float {
        val fromInsets =
            (insets ?: rootWindowInsets)
                ?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)
                ?.radius
                ?.takeIf { it > 0 }
                ?.toFloat()
        if (fromInsets != null) return fromInsets

        val fromDisplay =
            context.display
                ?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)
                ?.radius
                ?.takeIf { it > 0 }
                ?.toFloat()
        if (fromDisplay != null) return fromDisplay

        val topRes =
            runCatching { context.resources.getDimension(InternalR.dimen.rounded_corner_radius_top) }
                .getOrDefault(0f)
        if (topRes > 0f) return topRes

        val baseRes =
            runCatching { context.resources.getDimension(InternalR.dimen.rounded_corner_radius) }
                .getOrDefault(0f)
        if (baseRes > 0f) return baseRes

        return 28f * density
    }

    private fun applyCutoutGeometry(updated: CutoutGeometry) {
        if (updated != cutoutGeometryState) {
            cutoutGeometryState = updated
        }
        interactor.updateDisplayEligibility(updated.eligibility == IslandEligibility.CUSTOM_ISLAND)
    }

    private fun computeCutoutGeometry(insets: WindowInsets? = null): CutoutGeometry {
        val dm = context.resources.displayMetrics
        val density = dm.density.coerceAtLeast(1f)
        val dp = { v: Float -> v * density }
        val display = context.display
        val bounds =
            context.getSystemService(WindowManager::class.java)
                ?.currentWindowMetrics
                ?.bounds
        // Always use real window bounds — never swap by ROTATION_90/270 (fixes landscape-natural tablets & foldables)
        val screenWidth = (bounds?.width() ?: if (width > 0) width else dm.widthPixels).toFloat().coerceAtLeast(1f)
        val screenHeight = (bounds?.height() ?: if (height > 0) height else dm.heightPixels).toFloat().coerceAtLeast(1f)
        val screenWDp = screenWidth / density
        val screenHDp = screenHeight / density
        val rotation = display?.rotation ?: Surface.ROTATION_0
        val sbHeight = SystemBarUtils.getStatusBarHeight(context).toFloat()
        val screenCornerRadiusPx = resolveScreenCornerRadiusPx(insets, density)

        val insetsCutout = insets?.displayCutout
        val displayCutout = display?.cutout
        val cutout =
            when {
                insetsCutout != null && !insetsCutout.boundingRects.isEmpty() -> insetsCutout
                displayCutout != null && !displayCutout.boundingRects.isEmpty() -> displayCutout
                else -> insetsCutout ?: displayCutout
            }

        val attachEps = dp(1.5f)
        var resolvedHoleRect: RectF? = null
        var isBezelAttached = false

        if (cutout != null) {
            val pathRect =
                cutout.cutoutPath?.let { p ->
                    RectF().also { p.computeBounds(it, true) }.takeIf { !it.isEmpty && it.width() > 1f && it.height() > 1f }
                }
            if (pathRect != null) {
                val touchesTop = pathRect.top <= attachEps
                val touchesBottom = (screenHeight - pathRect.bottom) <= attachEps
                val touchesLeft = pathRect.left <= attachEps
                val touchesRight = (screenWidth - pathRect.right) <= attachEps
                if (touchesTop || touchesBottom || touchesLeft || touchesRight) {
                    isBezelAttached = true
                    resolvedHoleRect = RectF(pathRect)
                } else {
                    resolvedHoleRect = RectF(pathRect)
                }
            } else {
                // Legacy fallback when DisplayCutout provides boundingRects without cutoutPath
                val nonEmptyRects = cutout.boundingRects.filter { !it.isEmpty }
                if (nonEmptyRects.size > 1) {
                    isBezelAttached = true
                    resolvedHoleRect = RectF(nonEmptyRects.first())
                } else if (nonEmptyRects.size == 1) {
                    val r = nonEmptyRects.first()
                    val minDim = min(screenWidth, screenHeight)
                    val isTop = !cutout.boundingRectTop.isEmpty
                    val isLeft = !cutout.boundingRectLeft.isEmpty
                    val isRight = !cutout.boundingRectRight.isEmpty
                    val isBottom = !cutout.boundingRectBottom.isEmpty
                    val wideNotch =
                        (isTop && r.width() > screenWidth * 0.28f) ||
                            ((isLeft || isRight) && r.height() > screenHeight * 0.28f) ||
                            isBottom
                    if (wideNotch) {
                        isBezelAttached = true
                        resolvedHoleRect = RectF(r)
                    } else if (isTop) {
                        val holeSize = r.width().toFloat().coerceIn(dp(18f), dp(34f))
                        val cy = if (r.height() >= sbHeight * 0.85f) sbHeight * 0.54f else r.exactCenterY()
                        val cx = r.exactCenterX()
                        resolvedHoleRect = RectF(cx - holeSize * 0.5f, cy - holeSize * 0.5f, cx + holeSize * 0.5f, cy + holeSize * 0.5f)
                    } else if (isLeft) {
                        val holeSize = r.height().toFloat().coerceIn(dp(18f), dp(28f))
                        val cx = if (r.width() > holeSize * 1.15f) r.right - holeSize * 0.5f else r.exactCenterX()
                        val cy = r.exactCenterY()
                        resolvedHoleRect = RectF(cx - holeSize * 0.5f, cy - holeSize * 0.5f, cx + holeSize * 0.5f, cy + holeSize * 0.5f)
                    } else if (isRight) {
                        val holeSize = r.height().toFloat().coerceIn(dp(18f), dp(28f))
                        val cx = if (r.width() > holeSize * 1.15f) r.left + holeSize * 0.5f else r.exactCenterX()
                        val cy = r.exactCenterY()
                        resolvedHoleRect = RectF(cx - holeSize * 0.5f, cy - holeSize * 0.5f, cx + holeSize * 0.5f, cy + holeSize * 0.5f)
                    }
                    if (resolvedHoleRect != null && (r.width() > minDim * 0.35f || r.height() > minDim * 0.35f)) {
                        isBezelAttached = true
                    }
                }
            }
        }

        // 1. Bezel-attached notch / waterdrop / U-notch / V-notch / double cutout -> skip custom island, fallback to AOSP native!
        if (isBezelAttached && resolvedHoleRect != null) {
            return CutoutGeometry(
                hasCenterTopCutout = false,
                centerX = resolvedHoleRect.centerX(),
                centerY = resolvedHoleRect.centerY(),
                holeRect = RectF(resolvedHoleRect),
                statusBarHeightPx = sbHeight,
                screenWidthPx = screenWidth,
                screenHeightPx = screenHeight,
                screenCornerRadiusPx = screenCornerRadiusPx,
                anchorEdge = IslandAnchorEdge.TOP,
                displayRotation = rotation,
                eligibility = IslandEligibility.FALLBACK_AOSP_NATIVE,
                classification = CutoutClassification.BEZEL_ATTACHED,
                rawPhysicalCutoutRect = RectF(resolvedHoleRect),
                horizontalPillMode = HorizontalPillMode.FLOATING_COMPACT_NO_HOLE,
                verticalPillMode = VerticalPillMode.SYMMETRIC_AROUND_HOLE,
                density = density,
            )
        }

        // 2. Standalone punch-hole classification (separated from all 4 bezels)
        if (resolvedHoleRect != null) {
            val validCutout = resolvedHoleRect
            val isCompactLandscape = screenWidth > screenHeight && screenHDp < 500f
            val isNearLeftEdge = validCutout.right <= screenWidth * 0.22f
            val isNearRightEdge = validCutout.left >= screenWidth * 0.78f
            val isNearTopBand = validCutout.bottom <= max(sbHeight * 1.85f, dp(64f))
            val isNearBottomBand = (screenHeight - validCutout.top) <= max(sbHeight * 1.85f, dp(64f))
            val isVerticallyCentered = abs(validCutout.centerY() - screenHeight * 0.5f) <= screenHeight * 0.22f
            val isHorizontallyCentered = abs(validCutout.centerX() - screenWidth * 0.5f) <= screenWidth * 0.14f

            // 2a. Compact phone landscape with centered left/right edge punch-hole -> symmetric vertical side island
            if (isCompactLandscape && isNearLeftEdge && isVerticallyCentered) {
                return CutoutGeometry(
                    hasCenterTopCutout = true,
                    centerX = validCutout.centerX(),
                    centerY = validCutout.centerY(),
                    holeRect = RectF(validCutout),
                    statusBarHeightPx = sbHeight,
                    screenWidthPx = screenWidth,
                    screenHeightPx = screenHeight,
                    screenCornerRadiusPx = screenCornerRadiusPx,
                    anchorEdge = IslandAnchorEdge.LEFT,
                    displayRotation = rotation,
                    eligibility = IslandEligibility.CUSTOM_ISLAND,
                    classification = CutoutClassification.SIDE_LEFT_CENTER_PUNCH_HOLE,
                    rawPhysicalCutoutRect = RectF(validCutout),
                    horizontalPillMode = HorizontalPillMode.SYMMETRIC_AROUND_HOLE,
                    verticalPillMode = VerticalPillMode.SYMMETRIC_AROUND_HOLE,
                    density = density,
                )
            }
            if (isCompactLandscape && isNearRightEdge && isVerticallyCentered) {
                return CutoutGeometry(
                    hasCenterTopCutout = true,
                    centerX = validCutout.centerX(),
                    centerY = validCutout.centerY(),
                    holeRect = RectF(validCutout),
                    statusBarHeightPx = sbHeight,
                    screenWidthPx = screenWidth,
                    screenHeightPx = screenHeight,
                    screenCornerRadiusPx = screenCornerRadiusPx,
                    anchorEdge = IslandAnchorEdge.RIGHT,
                    displayRotation = rotation,
                    eligibility = IslandEligibility.CUSTOM_ISLAND,
                    classification = CutoutClassification.SIDE_RIGHT_CENTER_PUNCH_HOLE,
                    rawPhysicalCutoutRect = RectF(validCutout),
                    horizontalPillMode = HorizontalPillMode.SYMMETRIC_AROUND_HOLE,
                    verticalPillMode = VerticalPillMode.SYMMETRIC_AROUND_HOLE,
                    density = density,
                )
            }

            // 2b. Compact phone landscape with corner punch-hole (Plan B: all vertical along side edge!)
            if (isCompactLandscape && (isNearLeftEdge || isNearRightEdge)) {
                val edge = if (isNearLeftEdge) IslandAnchorEdge.LEFT else IslandAnchorEdge.RIGHT
                if (isNearTopBand) {
                    val cls =
                        if (isNearLeftEdge) CutoutClassification.CORNER_TOP_LEFT_VERTICAL
                        else CutoutClassification.CORNER_TOP_RIGHT_VERTICAL
                    return CutoutGeometry(
                        hasCenterTopCutout = true,
                        centerX = validCutout.centerX(),
                        centerY = validCutout.centerY(),
                        holeRect = RectF(validCutout),
                        statusBarHeightPx = sbHeight,
                        screenWidthPx = screenWidth,
                        screenHeightPx = screenHeight,
                        screenCornerRadiusPx = screenCornerRadiusPx,
                        anchorEdge = edge,
                        displayRotation = rotation,
                        eligibility = IslandEligibility.CUSTOM_ISLAND,
                        classification = cls,
                        rawPhysicalCutoutRect = RectF(validCutout),
                        horizontalPillMode = HorizontalPillMode.SYMMETRIC_AROUND_HOLE,
                        verticalPillMode = VerticalPillMode.GROW_DOWN_FROM_TOP_HOLE,
                        density = density,
                    )
                }
                if (isNearBottomBand) {
                    val cls =
                        if (isNearLeftEdge) CutoutClassification.CORNER_BOTTOM_LEFT_VERTICAL
                        else CutoutClassification.CORNER_BOTTOM_RIGHT_VERTICAL
                    return CutoutGeometry(
                        hasCenterTopCutout = true,
                        centerX = validCutout.centerX(),
                        centerY = validCutout.centerY(),
                        holeRect = RectF(validCutout),
                        statusBarHeightPx = sbHeight,
                        screenWidthPx = screenWidth,
                        screenHeightPx = screenHeight,
                        screenCornerRadiusPx = screenCornerRadiusPx,
                        anchorEdge = edge,
                        displayRotation = rotation,
                        eligibility = IslandEligibility.CUSTOM_ISLAND,
                        classification = cls,
                        rawPhysicalCutoutRect = RectF(validCutout),
                        horizontalPillMode = HorizontalPillMode.SYMMETRIC_AROUND_HOLE,
                        verticalPillMode = VerticalPillMode.GROW_UP_FROM_BOTTOM_HOLE,
                        density = density,
                    )
                }
            }

            // 2c. Top-band standalone punch-hole (portrait phones, wide phones, fold cover screen)
            if (isNearTopBand && validCutout.width() <= screenWidth * 0.32f) {
                if (isHorizontallyCentered) {
                    return CutoutGeometry(
                        hasCenterTopCutout = true,
                        centerX = validCutout.centerX(),
                        centerY = validCutout.centerY(),
                        holeRect = RectF(validCutout),
                        statusBarHeightPx = sbHeight,
                        screenWidthPx = screenWidth,
                        screenHeightPx = screenHeight,
                        screenCornerRadiusPx = screenCornerRadiusPx,
                        anchorEdge = IslandAnchorEdge.TOP,
                        displayRotation = rotation,
                        eligibility = IslandEligibility.CUSTOM_ISLAND,
                        classification = CutoutClassification.CENTER_TOP_PUNCH_HOLE,
                        rawPhysicalCutoutRect = RectF(validCutout),
                        horizontalPillMode = HorizontalPillMode.SYMMETRIC_AROUND_HOLE,
                        density = density,
                    )
                }
                if (screenWDp < 600f && validCutout.centerX() < screenWidth * 0.34f) {
                    return CutoutGeometry(
                        hasCenterTopCutout = true,
                        centerX = validCutout.centerX(),
                        centerY = validCutout.centerY(),
                        holeRect = RectF(validCutout),
                        statusBarHeightPx = sbHeight,
                        screenWidthPx = screenWidth,
                        screenHeightPx = screenHeight,
                        screenCornerRadiusPx = screenCornerRadiusPx,
                        anchorEdge = IslandAnchorEdge.TOP,
                        displayRotation = rotation,
                        eligibility = IslandEligibility.CUSTOM_ISLAND,
                        classification = CutoutClassification.LEFT_TOP_PUNCH_HOLE,
                        rawPhysicalCutoutRect = RectF(validCutout),
                        horizontalPillMode = HorizontalPillMode.GROW_RIGHT_FROM_LEFT_HOLE,
                        density = density,
                    )
                }
                if (screenWDp < 600f && validCutout.centerX() > screenWidth * 0.66f) {
                    return CutoutGeometry(
                        hasCenterTopCutout = true,
                        centerX = validCutout.centerX(),
                        centerY = validCutout.centerY(),
                        holeRect = RectF(validCutout),
                        statusBarHeightPx = sbHeight,
                        screenWidthPx = screenWidth,
                        screenHeightPx = screenHeight,
                        screenCornerRadiusPx = screenCornerRadiusPx,
                        anchorEdge = IslandAnchorEdge.TOP,
                        displayRotation = rotation,
                        eligibility = IslandEligibility.CUSTOM_ISLAND,
                        classification = CutoutClassification.RIGHT_TOP_PUNCH_HOLE,
                        rawPhysicalCutoutRect = RectF(validCutout),
                        horizontalPillMode = HorizontalPillMode.GROW_LEFT_FROM_RIGHT_HOLE,
                        density = density,
                    )
                }
            }

            // 2d. Off-center cutout on wide/foldable inner screen -> float cleanly at top center while preserving rawPhysicalCutoutRect!
            val cx = screenWidth * 0.5f
            val cy = max(sbHeight * 0.5f, dp(19f))
            return CutoutGeometry(
                hasCenterTopCutout = false,
                centerX = cx,
                centerY = cy,
                holeRect = RectF(cx, cy, cx, cy),
                statusBarHeightPx = sbHeight,
                screenWidthPx = screenWidth,
                screenHeightPx = screenHeight,
                screenCornerRadiusPx = screenCornerRadiusPx,
                anchorEdge = IslandAnchorEdge.TOP,
                displayRotation = rotation,
                eligibility = IslandEligibility.CUSTOM_ISLAND,
                classification = CutoutClassification.CORNER_OR_OFFSET_FLOATING,
                rawPhysicalCutoutRect = RectF(validCutout),
                horizontalPillMode = HorizontalPillMode.FLOATING_COMPACT_NO_HOLE,
                density = density,
            )
        }

        // 3. No cutout (under-display camera phone, tablet portrait & landscape):
        // ALWAYS stay on TOP centered floating capsule — never force side vertical bar!
        val cx = screenWidth * 0.5f
        val cy = max(sbHeight * 0.5f, dp(19f))
        return CutoutGeometry(
            hasCenterTopCutout = false,
            centerX = cx,
            centerY = cy,
            holeRect = RectF(cx, cy, cx, cy),
            statusBarHeightPx = sbHeight,
            screenWidthPx = screenWidth,
            screenHeightPx = screenHeight,
            screenCornerRadiusPx = screenCornerRadiusPx,
            anchorEdge = IslandAnchorEdge.TOP,
            displayRotation = rotation,
            eligibility = IslandEligibility.CUSTOM_ISLAND,
            classification = CutoutClassification.NONE,
            rawPhysicalCutoutRect = null,
            horizontalPillMode = HorizontalPillMode.FLOATING_COMPACT_NO_HOLE,
            density = density,
        )
    }

    companion object {
        fun createWindowLayoutParams(context: Context): WindowManager.LayoutParams {
            return WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
                isFitInsetsIgnoringVisibility = false
                privateFlags =
                    privateFlags or
                        WindowManager.LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY or
                        WindowManager.LayoutParams.PRIVATE_FLAG_IS_ROUNDED_CORNERS_OVERLAY or
                        WindowManager.LayoutParams.PRIVATE_FLAG_NO_MOVE_ANIMATION or
                        WindowManager.LayoutParams.SYSTEM_FLAG_SHOW_FOR_ALL_USERS
                title = "AviumDynamicIsland"
            }
        }

        fun createLaunchOverlayLayoutParams(context: Context): WindowManager.LayoutParams {
            return WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                fitInsetsTypes = 0
                isFitInsetsIgnoringVisibility = false
                privateFlags =
                    privateFlags or
                        WindowManager.LayoutParams.PRIVATE_FLAG_TRUSTED_OVERLAY or
                        WindowManager.LayoutParams.PRIVATE_FLAG_NO_MOVE_ANIMATION or
                        WindowManager.LayoutParams.SYSTEM_FLAG_SHOW_FOR_ALL_USERS
                title = "AviumDynamicIslandLaunch"
            }
        }
    }
}
