package com.itoolverse.sabsorted.data.fake

import com.itoolverse.sabsorted.data.repository.DecisionHook

/** For tests of decisions that have no alert snapshot beside them. */
val NO_HOOK = DecisionHook { _, write -> write() }
