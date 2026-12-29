// SabSorted: SMS Organizer
// Copyright (C) 2026 The SabSorted authors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.itoolverse.sabsorted.data.settings

/** Whether usage data and crash reports may be collected. Nothing is until the person has answered. */
enum class UsageConsent { NOT_ASKED, GIVEN, REFUSED }

/** What holds for this phone alone and is never in a backup. Some of it is personal. */
@Suppress("LongParameterList") // One for each thing kept.
class PhoneState(
    /** Country code by SIM, as the person set or the SIM told. */
    val simCountries: Map<Int, String> = emptyMap(),
    /** This phone's number by SIM id, in full, with the country code when it is known. */
    val ownNumbers: Map<Int, String> = emptyMap(),
    /**
     * Each set of numbers that was this phone's before a change, once. What is stored of a picture message may
     * have been made with any of them left out. The empty set is not kept, as it always counts.
     */
    val earlierOwnNumbers: Set<Set<String>> = emptySet(),
    /** A change of [ownNumbers] has not yet reached the rows, pins and group mutes. */
    val ownNumbersUnfinished: Boolean = false,
    /** Newest first. */
    val recentSearches: List<String> = emptyList(),
    /** The bin limit the person last chose or confirmed; null when none is (DATA-40). */
    val confirmedBinLimit: BinLimit? = null,
    val purgeSuspended: Boolean = false,
    val settingsWereReset: Boolean = false,
    /** This state was damaged, and what it held is lost. */
    val phoneStateWasReset: Boolean = false,
    /** When a damaged file of the person's decisions was set aside. */
    val userDataSetAsideAt: Long? = null,
    /** The last wall-clock time the app saw (DATA-37). */
    val lastSeenMs: Long? = null,
    val appLock: Boolean = false,
    val usageConsent: UsageConsent = UsageConsent.NOT_ASKED,
) {
    fun copy(
        simCountries: Map<Int, String> = this.simCountries,
        ownNumbers: Map<Int, String> = this.ownNumbers,
        earlierOwnNumbers: Set<Set<String>> = this.earlierOwnNumbers,
        ownNumbersUnfinished: Boolean = this.ownNumbersUnfinished,
        recentSearches: List<String> = this.recentSearches,
        confirmedBinLimit: BinLimit? = this.confirmedBinLimit,
        purgeSuspended: Boolean = this.purgeSuspended,
        settingsWereReset: Boolean = this.settingsWereReset,
        phoneStateWasReset: Boolean = this.phoneStateWasReset,
        userDataSetAsideAt: Long? = this.userDataSetAsideAt,
        lastSeenMs: Long? = this.lastSeenMs,
        appLock: Boolean = this.appLock,
        usageConsent: UsageConsent = this.usageConsent,
    ) = PhoneState(
        simCountries,
        ownNumbers,
        earlierOwnNumbers,
        ownNumbersUnfinished,
        recentSearches,
        confirmedBinLimit,
        purgeSuspended,
        settingsWereReset,
        phoneStateWasReset,
        userDataSetAsideAt,
        lastSeenMs,
        appLock,
        usageConsent,
    )

    override fun toString() = "PhoneState(content hidden)"
}
