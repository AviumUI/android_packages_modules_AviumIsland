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

package org.avium.systemui.island

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.View
import android.view.WindowManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.avium.systemui.island.data.AviumIslandSettingsRepository
import org.avium.systemui.island.domain.AviumIslandInteractor
import org.avium.systemui.island.ui.window.AviumIslandStatusBarClearance
import org.avium.systemui.island.ui.window.AviumIslandWindowRootView
import org.avium.systemui.plugin.island.AviumIslandHostBridge
import org.avium.systemui.plugin.island.AviumIslandPlugin

/**
 * Standalone, independently updatable SystemUI plugin entrypoint for AviumUI Dynamic Island.
 */
class AviumIslandPluginImpl : AviumIslandPlugin {

    private var hostBridge: AviumIslandHostBridge? = null
    private var hostContext: Context? = null
    private var scope: CoroutineScope? = null
    private var mainHandler: Handler? = null
    private var windowManager: WindowManager? = null
    private var settingsRepository: AviumIslandSettingsRepository? = null
    private var interactor: AviumIslandInteractor? = null
    private var rootView: AviumIslandWindowRootView? = null
    @Volatile private var destroyed = false
    @Volatile private var windowReady = false

    override fun getApiVersion(): Int = AviumIslandPlugin.API_VERSION

    override fun onCreate(
        host: AviumIslandHostBridge,
        hostContext: Context,
        pluginContext: Context,
    ) {
        Log.i(TAG, "Creating AviumIslandPlugin (hostApi=${host.hostApiVersion})")
        destroyed = false
        this.hostBridge = host
        this.hostContext = hostContext

        val pluginScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val handler = Handler(Looper.getMainLooper())
        val wm = hostContext.getSystemService(WindowManager::class.java)
        this.scope = pluginScope
        this.mainHandler = handler
        this.windowManager = wm

        AviumIslandStatusBarClearance.attachHost(host)

        val settings = AviumIslandSettingsRepository(hostContext, pluginScope, handler)
        val islandInteractor =
            AviumIslandInteractor(
                host = host,
                hostContext = hostContext,
                pluginContext = pluginContext,
                scope = pluginScope,
                mainHandler = handler,
                settingsRepository = settings,
            )
        val islandRootView =
            AviumIslandWindowRootView(
                host = host,
                hostContext = hostContext,
                basePluginContext = pluginContext,
                interactor = islandInteractor,
            )

        this.settingsRepository = settings
        this.interactor = islandInteractor
        this.rootView = islandRootView

        islandInteractor.attachLaunchTransitionHost(islandRootView)
        islandInteractor.start()

        islandRootView.visibility = View.GONE
        islandRootView.launchOverlayRoot.visibility = View.GONE
        islandRootView.addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    if (!destroyed) {
                        windowReady = true
                        host.notifyEffectiveEnabledChanged(isEffectivelyEnabled())
                    }
                }

                override fun onViewDetachedFromWindow(v: View) {
                    windowReady = false
                    if (!destroyed) {
                        host.notifyEffectiveEnabledChanged(false)
                    }
                }
            }
        )
        if (!attachWindowIfNeeded(wm, hostContext, islandRootView)) {
            windowReady = false
            host.notifyEffectiveEnabledChanged(false)
            throw IllegalStateException("Failed to attach AviumDynamicIsland window")
        }

        host.notifyEffectiveEnabledChanged(isEffectivelyEnabled())
        pluginScope.launch {
            settings.isEffectivelyEnabled.collect {
                if (!destroyed) {
                    host.notifyEffectiveEnabledChanged(isEffectivelyEnabled())
                }
            }
        }

        pluginScope.launch {
            islandInteractor.uiState
                .map { st ->
                    // Keep rootView attached while an item exists even during temporary shade
                    // suppression (Compose tucks cleanly into cutout with 0 draws) so opening or
                    // closing the shade never triggers a blocking 20ms relayoutWindow/setSurface.
                    val showIsland =
                        st.isEnabled && (st.primary != null || st.isLaunchingActivity)
                    val showLaunch = st.isEnabled && st.isLaunchingActivity
                    showIsland to showLaunch
                }
                .distinctUntilChanged()
                .collectLatest { (showIsland, showLaunch) ->
                    if (showIsland || showLaunch) {
                        attachWindowIfNeeded(wm, hostContext, islandRootView)
                    }
                    if (showLaunch) {
                        if (islandRootView.launchOverlayRoot.visibility != View.VISIBLE) {
                            islandRootView.launchOverlayRoot.visibility = View.VISIBLE
                        }
                    }
                    if (showIsland) {
                        if (islandRootView.visibility != View.VISIBLE) {
                            islandRootView.visibility = View.VISIBLE
                        }
                        if (!showLaunch &&
                            islandRootView.launchOverlayRoot.isAttachedToWindow &&
                            islandRootView.launchOverlayRoot.visibility != View.GONE
                        ) {
                            delay(550L)
                            if (islandRootView.launchOverlayRoot.isAttachedToWindow) {
                                islandRootView.launchOverlayRoot.visibility = View.GONE
                            }
                        }
                    } else {
                        AviumIslandStatusBarClearance.updateReservedSpan(0, 0)
                        AviumIslandStatusBarClearance.updateEdgePushBounds(0, 0)
                        // Allow collapse-into-cutout spring or launch leash cleanup to finish cleanly
                        delay(650L)
                        if (islandRootView.isAttachedToWindow) {
                            islandRootView.visibility = View.GONE
                        }
                        if (!showLaunch && islandRootView.launchOverlayRoot.isAttachedToWindow) {
                            islandRootView.launchOverlayRoot.visibility = View.GONE
                        }
                    }
                }
        }
    }

    override fun isEffectivelyEnabled(): Boolean {
        return !destroyed && windowReady && (settingsRepository?.isEffectivelyEnabled?.value == true)
    }

    override fun shouldSuppressHeadsUp(sbn: StatusBarNotification): Boolean {
        if (!isEffectivelyEnabled()) return false
        return settingsRepository?.shouldSuppressHeadsUp(sbn) ?: false
    }

    override fun onDestroy() {
        if (destroyed) return
        destroyed = true
        windowReady = false
        Log.i(TAG, "Destroying AviumIslandPlugin")

        runCatching { scope?.cancel() }
        scope = null

        runCatching { interactor?.stop() }
        interactor = null

        runCatching { settingsRepository?.stop() }
        settingsRepository = null

        val wm = windowManager
        val rv = rootView
        rootView = null
        windowManager = null
        if (rv != null) {
            runCatching { rv.disposeForPluginDestroy() }
            if (wm != null) {
                if (rv.isAttachedToWindow) {
                    runCatching { wm.removeViewImmediate(rv) }
                        .onFailure { Log.w(TAG, "Failed removing AviumDynamicIsland window", it) }
                }
                if (rv.launchOverlayRoot.isAttachedToWindow) {
                    runCatching { wm.removeViewImmediate(rv.launchOverlayRoot) }
                        .onFailure {
                            Log.w(TAG, "Failed removing AviumDynamicIslandLaunch window", it)
                        }
                }
            }
        }

        mainHandler?.removeCallbacksAndMessages(null)
        mainHandler = null

        AviumIslandStatusBarClearance.detachHost()
        runCatching { hostBridge?.clearClearance() }
        runCatching { hostBridge?.notifyEffectiveEnabledChanged(false) }
        hostBridge = null
        hostContext = null
    }

    private fun attachWindowIfNeeded(
        wm: WindowManager?,
        ctx: Context,
        rv: AviumIslandWindowRootView,
    ): Boolean {
        if (wm == null || destroyed) {
            windowReady = false
            return false
        }
        if (!rv.launchOverlayRoot.isAttachedToWindow) {
            try {
                wm.addView(
                    rv.launchOverlayRoot,
                    AviumIslandWindowRootView.createLaunchOverlayLayoutParams(ctx),
                )
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to attach AviumDynamicIslandLaunch window", t)
            }
        }
        if (!rv.isAttachedToWindow) {
            try {
                wm.addView(
                    rv,
                    AviumIslandWindowRootView.createWindowLayoutParams(ctx),
                )
                windowReady = true
            } catch (t: Throwable) {
                Log.e(TAG, "Failed to attach AviumDynamicIsland window", t)
                windowReady = false
                return false
            }
        } else {
            windowReady = true
        }
        return windowReady
    }

    companion object {
        private const val TAG = "AviumIslandPlugin"
    }
}
