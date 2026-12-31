package com.itoolverse.sabsorted.messaging.fake

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import com.itoolverse.sabsorted.data.sync.UniqueWork

/** The one job of each name that is waiting. */
class FakeUniqueWork : UniqueWork {
    val jobs = HashMap<String, OneTimeWorkRequest>()

    /** The next call throws. */
    var fails = false

    override fun enqueue(
        name: String,
        policy: ExistingWorkPolicy,
        request: OneTimeWorkRequest,
    ) {
        check(!fails) { "made up failure" }
        if (policy != ExistingWorkPolicy.KEEP || name !in jobs) jobs[name] = request
    }

    override fun cancel(name: String) {
        check(!fails) { "made up failure" }
        jobs.remove(name)
    }
}
