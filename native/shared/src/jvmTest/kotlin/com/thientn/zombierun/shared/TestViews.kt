package com.thientn.zombierun.shared

import com.thientn.zombierun.core.Difficulty
import com.thientn.zombierun.core.GameSettings
import com.thientn.zombierun.core.GpsStatus
import com.thientn.zombierun.core.LatLng
import com.thientn.zombierun.core.NearestZombie
import com.thientn.zombierun.core.PauseReason
import com.thientn.zombierun.core.PendingSpawn
import com.thientn.zombierun.core.PresetId
import com.thientn.zombierun.core.RelDir
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.SessionView
import com.thientn.zombierun.core.ThreatLevel
import com.thientn.zombierun.core.ZombieKind

/** SessionView tối thiểu cho test chính sách GPS: chỉ pha, lý do tạm dừng, zombie gần nhất và PendingSpawn có ý nghĩa. */
internal fun testView(
    phase: SessionPhase = SessionPhase.RUNNING,
    pauseReason: PauseReason? = null,
    nearestM: Double? = null,
    pending: Boolean = false,
    mock: Boolean = false,
): SessionView = SessionView(
    phase = phase,
    pauseReason = pauseReason,
    mock = mock,
    game = GameSettings(PresetId.JOG, Difficulty.NORMAL, 15, 4.5, 5, true),
    gps = GpsStatus.OK,
    rawAccuracy = 5.0,
    elapsedS = 60.0,
    remainingS = 240.0,
    durationS = 300.0,
    distanceM = 150.0,
    speedMps = 2.5,
    avgSpeedMps = 2.5,
    fix = null,
    track = emptyList(),
    zombies = emptyList(),
    pending = if (pending) listOf(PendingSpawn("p1", ZombieKind.WALKER, LatLng(21.0, 105.0), null, 70.0)) else emptyList(),
    nearest = nearestM?.let { NearestZombie("z1", ZombieKind.WALKER, it, RelDir.FRONT, 0.0, 0) },
    threat = ThreatLevel.NONE,
    lastMessage = null,
    result = null,
    roadOffline = false,
)
