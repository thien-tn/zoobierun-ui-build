package com.thientn.zombierun.platform

import android.os.Handler
import android.os.Looper
import com.thientn.zombierun.core.Cancellable
import com.thientn.zombierun.core.Scheduler

/** Scheduler của core (thay setTimeout) trên Handler của main looper: hành động chạy cùng luồng với AudioCoach. */
class HandlerScheduler(private val handler: Handler = Handler(Looper.getMainLooper())) : Scheduler {
    override fun schedule(delayMs: Long, action: () -> Unit): Cancellable {
        val r = Runnable { action() }
        handler.postDelayed(r, delayMs.coerceAtLeast(0))
        return Cancellable { handler.removeCallbacks(r) }
    }
}
