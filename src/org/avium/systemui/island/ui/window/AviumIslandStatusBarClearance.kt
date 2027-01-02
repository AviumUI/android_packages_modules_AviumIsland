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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.avium.systemui.plugin.island.AviumIslandHostBridge

/**
 * Plugin-side bidirectional bridge for live status-bar geometry & icon avoidance:
 * 1. Receives exact live pixel bounds of the Left Clock (`clockRightPx`) and Right Battery
 *    (`batteryLeftPx`) from the active [AviumIslandHostBridge].
 * 2. Forwards the Dynamic Island's live occupied horizontal span `[leftPx, rightPx]` and edge
 *    push clearance directly to the active [AviumIslandHostBridge].
 */
object AviumIslandStatusBarClearance {

    data class TerminalBounds(
        val clockRightPx: Int = 0,
        val batteryLeftPx: Int = 0,
    )

    data class ReservedSpan(
        val leftPx: Int = 0,
        val rightPx: Int = 0,
    )

    data class EdgePushBounds(
        val leftClearX: Int = 0,
        val rightClearFromEndPx: Int = 0,
    )

    @Volatile private var hostBridge: AviumIslandHostBridge? = null

    private val _terminalBounds = MutableStateFlow(TerminalBounds())
    val terminalBounds: StateFlow<TerminalBounds> = _terminalBounds.asStateFlow()

    private val _reservedSpan = MutableStateFlow(ReservedSpan())
    val reservedSpan: StateFlow<ReservedSpan> = _reservedSpan.asStateFlow()

    private val _edgePushBounds = MutableStateFlow(EdgePushBounds())
    val edgePushBounds: StateFlow<EdgePushBounds> = _edgePushBounds.asStateFlow()

    fun attachHost(host: AviumIslandHostBridge) {
        hostBridge = host
        _terminalBounds.value =
            TerminalBounds(
                clockRightPx = host.clockRightPx.coerceAtLeast(0),
                batteryLeftPx = host.batteryLeftPx.coerceAtLeast(0),
            )
        _reservedSpan.value = ReservedSpan()
        _edgePushBounds.value = EdgePushBounds()
    }

    fun detachHost() {
        val prev = hostBridge
        hostBridge = null
        _reservedSpan.value = ReservedSpan()
        _edgePushBounds.value = EdgePushBounds()
        _terminalBounds.value = TerminalBounds()
        runCatching { prev?.clearClearance() }
    }

    fun updateTerminalBounds(clockRightPx: Int, batteryLeftPx: Int) {
        val cur = _terminalBounds.value
        val nextClock = if (clockRightPx > 0) clockRightPx else cur.clockRightPx
        val nextBattery = if (batteryLeftPx > 0) batteryLeftPx else cur.batteryLeftPx
        if (nextClock != cur.clockRightPx || nextBattery != cur.batteryLeftPx) {
            _terminalBounds.value = TerminalBounds(nextClock, nextBattery)
        }
    }

    fun updateReservedSpan(leftPx: Int, rightPx: Int) {
        val cleanLeft = if (rightPx > leftPx) leftPx.coerceAtLeast(0) else 0
        val cleanRight = if (rightPx > leftPx) rightPx.coerceAtLeast(0) else 0
        val cur = _reservedSpan.value
        if (cleanLeft == cur.leftPx && cleanRight == cur.rightPx) return
        _reservedSpan.value = ReservedSpan(cleanLeft, cleanRight)
        runCatching { hostBridge?.updateReservedSpan(cleanLeft, cleanRight) }
    }

    fun updateEdgePushBounds(leftClearX: Int, rightClearFromEndPx: Int) {
        val cleanLeft = leftClearX.coerceAtLeast(0)
        val cleanRight = rightClearFromEndPx.coerceAtLeast(0)
        val cur = _edgePushBounds.value
        if (cleanLeft == cur.leftClearX && cleanRight == cur.rightClearFromEndPx) return
        _edgePushBounds.value = EdgePushBounds(cleanLeft, cleanRight)
        runCatching { hostBridge?.updateEdgePushClearance(cleanLeft, cleanRight) }
    }

    fun clear() {
        _reservedSpan.value = ReservedSpan()
        _edgePushBounds.value = EdgePushBounds()
        runCatching { hostBridge?.clearClearance() }
    }
}
