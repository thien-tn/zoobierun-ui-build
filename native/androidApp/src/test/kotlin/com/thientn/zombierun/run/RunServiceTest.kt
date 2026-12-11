package com.thientn.zombierun.run

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import com.thientn.zombierun.core.RunResult
import com.thientn.zombierun.core.SessionPhase
import com.thientn.zombierun.core.StrKey
import com.thientn.zombierun.testing.TestRepo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import java.time.Duration

/**
 * RunService trên Robolectric (ServiceController) với RunRepository thật, Mock GPS và Overpass giả: lên foreground với
 * kênh thông báo, nút trên thông báo (tạm dừng / tiếp tục / kết thúc) đi tới RunRepository, thiếu quyền vị trí thì vẫn
 * lên foreground rồi dừng (không crash "did not call startForeground"), onDestroy chốt phiên vào lịch sử.
 */
@RunWith(RobolectricTestRunner::class)
class RunServiceTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val nm get() = app.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private val controllers = ArrayList<ServiceController<RunService>>()

    private fun intent(action: String?, mock: Boolean? = null): Intent =
        Intent(app, RunService::class.java).also { i ->
            if (action != null) i.action = action
            if (mock != null) i.putExtra(RunService.EXTRA_MOCK, mock)
        }

    /** Tạo dịch vụ (onCreate) và gửi lệnh đầu tiên. */
    private fun startService(i: Intent): ServiceController<RunService> {
        val c = Robolectric.buildService(RunService::class.java, i)
        controllers.add(c)
        c.create().startCommand(0, 1)
        TestRepo.idle()
        return c
    }

    /** Lệnh tiếp theo cho dịch vụ đang chạy (như PendingIntent của nút trên thông báo). */
    private fun ServiceController<RunService>.send(i: Intent, startId: Int) {
        withIntent(i).startCommand(0, startId)
        TestRepo.idle()
    }

    private fun grantLocation() =
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    private fun phase() = RunRepository.phase()

    /** Thông báo phiên chạy hiện tại (id 1) do dịch vụ đăng / cập nhật. */
    private fun runNotification(c: ServiceController<RunService>): Notification? =
        shadowOf(nm).getNotification(1) ?: shadowOf(c.get()).lastForegroundNotification

    private fun actionTitles(n: Notification): List<String> = n.actions.orEmpty().map { it.title.toString() }

    /** Intent mà nút thứ [index] của thông báo gửi tới dịch vụ. */
    private fun actionIntent(n: Notification, index: Int): Intent = shadowOf(n.actions[index].actionIntent).savedIntent

    @Before
    fun setUp() {
        TestRepo.ensureInit(app)
        TestRepo.resetToIdle()
        TestRepo.resetPrefs(onboarded = true)
    }

    @After
    fun tearDown() {
        for (c in controllers) runCatching { c.destroy() }
        controllers.clear()
        TestRepo.resetToIdle()
        RunRepository.clearHistory()
    }

    @Test
    fun startMockGoesForegroundWithLowImportanceChannelAndStartsSession() {
        grantLocation()
        val c = startService(intent(RunService.ACTION_START, mock = true))
        val s = shadowOf(c.get())
        val fg = s.lastForegroundNotification
        assertNotNull("startForeground ngay trong onStartCommand", fg)
        assertEquals(1, s.lastForegroundNotificationId)
        assertEquals("run", fg!!.channelId)
        assertTrue(fg.flags and Notification.FLAG_ONGOING_EVENT != 0)
        val ch = nm.getNotificationChannel("run")
        assertNotNull("kênh thông báo phiên chạy", ch)
        assertEquals(NotificationManager.IMPORTANCE_LOW, ch!!.importance)
        assertFalse(s.isForegroundStopped)

        // Mock GPS bắt đầu sau khi hỏi vị trí đã biết (Play services không có trong test → lỗi → vị trí mặc định).
        TestRepo.waitUntil("phiên Mock GPS bắt đầu") { phase() != SessionPhase.IDLE }
        assertTrue(RunRepository.view.value!!.mock)
        // Bấm Bắt đầu lần nữa khi đang có phiên: giữ phiên, vẫn foreground.
        c.send(intent(RunService.ACTION_START, mock = true), 2)
        assertTrue(phase() == SessionPhase.ARMING || phase() == SessionPhase.RUNNING)
        assertFalse(s.isStoppedBySelf)
    }

    @Test
    fun notificationActionsPauseResumeEndCallRepository() {
        grantLocation()
        TestRepo.freshSnapshot("svc-actions")
        val c = startService(intent(RunService.ACTION_RESUME_SAVED))
        assertEquals("khôi phục vào PAUSED", SessionPhase.PAUSED, phase())
        assertNotNull(shadowOf(c.get()).lastForegroundNotification)

        val i18n = RunRepository.i18n
        var n = runNotification(c)!!
        assertEquals(listOf(i18n.t(StrKey.resume), i18n.t(StrKey.end)), actionTitles(n))
        assertEquals(RunService.ACTION_RESUME, actionIntent(n, 0).action)

        // Tiếp tục (nút trên thông báo) → RUNNING, thông báo đổi sang Tạm dừng / Kết thúc.
        c.send(actionIntent(n, 0), 2)
        assertEquals(SessionPhase.RUNNING, phase())
        n = runNotification(c)!!
        assertEquals(listOf(i18n.t(StrKey.pause), i18n.t(StrKey.end)), actionTitles(n))
        assertEquals(RunService.ACTION_PAUSE, actionIntent(n, 0).action)
        assertEquals(RunService.ACTION_STOP, actionIntent(n, 1).action)

        c.send(actionIntent(n, 0), 3)
        assertEquals(SessionPhase.PAUSED, phase())

        // Kết thúc → ENDED (ABORTED, vào lịch sử), dịch vụ tự dừng sau khi đọc xong câu kết thúc (tối đa 8 s).
        c.send(intent(RunService.ACTION_STOP), 4)
        assertEquals(SessionPhase.ENDED, phase())
        assertEquals(RunResult.ABORTED, RunRepository.view.value!!.result!!.result)
        assertEquals("svc-actions", RunRepository.runs.value.first().id)
        TestRepo.idle(Duration.ofSeconds(10))
        val s = shadowOf(c.get())
        assertTrue(s.isForegroundStopped)
        assertTrue(s.isStoppedBySelf)
    }

    @Test
    fun missingLocationPermissionGoesForegroundThenStops() {
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val c = startService(intent(RunService.ACTION_START, mock = true))
        val s = shadowOf(c.get())
        // startForegroundService phải được đáp bằng startForeground dù không bắt đầu phiên; Robolectric xoá
        // lastForegroundNotification khi stopForeground(REMOVE), nên chỉ kiểm tra đã dừng foreground.
        assertTrue(s.isForegroundStopped)
        assertTrue(s.isStoppedBySelf)
        assertEquals(SessionPhase.IDLE, phase())
    }

    @Test
    fun missingLocationPermissionOnResumeSavedKeepsSnapshot() {
        grantLocation()
        TestRepo.freshSnapshot("svc-noperm")
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val c = startService(intent(RunService.ACTION_RESUME_SAVED))
        val s = shadowOf(c.get())
        assertTrue(s.isForegroundStopped)
        assertTrue(s.isStoppedBySelf)
        assertEquals(SessionPhase.IDLE, phase())
        assertEquals("phiên dở dang vẫn còn để khôi phục sau", "svc-noperm", RunRepository.store.load_session()?.id)
    }

    @Test
    fun staleNotificationActionWithoutSessionStops() {
        grantLocation()
        for ((k, action) in listOf(RunService.ACTION_PAUSE, RunService.ACTION_RESUME, RunService.ACTION_STOP).withIndex()) {
            val c = startService(intent(action))
            assertTrue("$action (#$k) không có phiên: dừng", shadowOf(c.get()).isStoppedBySelf)
            assertEquals(SessionPhase.IDLE, phase())
        }
    }

    @Test
    fun restartWithoutSavedSessionStops() {
        grantLocation()
        // START_STICKY: hệ thống khởi động lại với intent không có action.
        val c = startService(intent(null))
        assertTrue(shadowOf(c.get()).isStoppedBySelf)
        assertNull(shadowOf(c.get()).lastForegroundNotification)
        assertEquals(SessionPhase.IDLE, phase())
    }

    @Test
    fun onDestroyFinalizesRunningSession() {
        grantLocation()
        TestRepo.freshSnapshot("svc-destroy")
        val c = startService(intent(RunService.ACTION_RESUME_SAVED))
        c.send(intent(RunService.ACTION_RESUME), 2)
        assertEquals(SessionPhase.RUNNING, phase())
        c.destroy()
        controllers.remove(c)
        TestRepo.idle()
        assertEquals(SessionPhase.ENDED, phase())
        assertEquals(RunResult.ABORTED, RunRepository.view.value!!.result!!.result)
        assertEquals("svc-destroy", RunRepository.runs.value.first().id)
        assertNull(RunRepository.store.load_session())
    }
}
