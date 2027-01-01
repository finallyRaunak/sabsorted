package com.itoolverse.sabsorted.data.settings

/** Whether usage data and crash reports may be collected. Nothing is until the person has answered. */
enum class UsageConsent { NOT_ASKED, GIVEN, REFUSED }

/** Rows of Android's store above these ids were saved after the clock went back, at [elapsedMs] since boot. */
data class ClockStep(
    val toMs: Long,
    val fromMs: Long,
    val elapsedMs: Long,
    val bootCount: Int,
    val highestSms: Long,
    val highestMms: Long,
)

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
    /** The time from which a missed alert counts (DATA-18). */
    val alertFloorMs: Long? = null,
    /** The app has been the SMS app before. */
    val hadRole: Boolean = false,
    /** Whether Android's store says rightly who saved an SMS; null until one of ours was read back. */
    val isSmsCreatorTrusted: Boolean? = null,
    /** The same for picture messages. */
    val isMmsCreatorTrusted: Boolean? = null,
    /** The last time the clock went back by more than an hour. */
    val clockStep: ClockStep? = null,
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
        alertFloorMs: Long? = this.alertFloorMs,
        hadRole: Boolean = this.hadRole,
        isSmsCreatorTrusted: Boolean? = this.isSmsCreatorTrusted,
        isMmsCreatorTrusted: Boolean? = this.isMmsCreatorTrusted,
        clockStep: ClockStep? = this.clockStep,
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
        alertFloorMs,
        hadRole,
        isSmsCreatorTrusted,
        isMmsCreatorTrusted,
        clockStep,
    )

    override fun toString() = "PhoneState(content hidden)"
}
