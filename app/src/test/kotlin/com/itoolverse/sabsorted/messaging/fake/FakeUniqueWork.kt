package com.itoolverse.sabsorted.messaging.fake

import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import com.itoolverse.sabsorted.data.sync.UniqueWork

/** The one job of each name that is waiting. */
class FakeUniqueWork : UniqueWork {
    val jobs = HashMap<String, OneTimeWorkRequest>()

    /** Every job that was asked for, also one that another has since taken the place of. */
    val asked = mutableListOf<Pair<String, OneTimeWorkRequest>>()

    /** The next call throws. */
    var fails = false

    override fun enqueue(
        name: String,
        policy: ExistingWorkPolicy,
        request: OneTimeWorkRequest,
    ) {
        check(!fails) { "made up failure" }
        asked += name to request
        if (policy != ExistingWorkPolicy.KEEP || name !in jobs) jobs[name] = request
    }

    override fun cancel(name: String) {
        check(!fails) { "made up failure" }
        jobs.remove(name)
    }
}
