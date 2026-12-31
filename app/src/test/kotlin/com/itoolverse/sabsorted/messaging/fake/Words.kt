// The word of a swipe or a tap, in tests to which it does not matter which alert of a tag it is about.

package com.itoolverse.sabsorted.messaging.fake

import com.itoolverse.sabsorted.messaging.alert.CheckedPoster

fun CheckedPoster.dismissed(tag: String) = dismissed(tag, Long.MAX_VALUE)
