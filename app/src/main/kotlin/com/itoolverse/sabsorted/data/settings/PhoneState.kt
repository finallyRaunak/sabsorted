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

/** The clock went back from [fromMs] to [toMs], [elapsedMs] after boot number [bootCount]. */
data class BinStep(
    val toMs: Long,
    val fromMs: Long,
    val elapsedMs: Long,
    val bootCount: Int,
)

/** When a jump of the clock was last seen: by the clock, and by time since boot number [bootCount]. */
data class ClockJump(
    val seenAtMs: Long,
    val elapsedMs: Long,
    val bootCount: Int,
)

/** What the person was told of backups. */
enum class BackupAlert { FAILED, PAUSED, OLD, SMALLER }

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
    /** Time since boot at [lastSeenMs], within [lastSeenBoot]: tells a clock that only went on from one that jumped. */
    val lastSeenElapsedMs: Long? = null,
    val lastSeenBoot: Int? = null,
    /** Automatic removal waits because the clock jumped; null when it does not. */
    val jump: ClockJump? = null,
    /** A step back that what was binned since is still to be corrected for. */
    val binStep: BinStep? = null,
    /** The address of the folder the person picked for backups; null for the Documents folder. */
    val backupFolder: String? = null,
    /** The alerts on backups made since the last good one. */
    val backupTold: Set<BackupAlert> = emptySet(),
    /** A restore began, and did not end with a bin limit of its file. It lifts this, never [purgeSuspended]. */
    val restoreSuspendsPurge: Boolean = false,
    /** The steps of the clock added up since their last hold, forward less back, never below 0 (DATA-37). */
    val forwardStepsMs: Long = 0,
    /** The weekly backup is switched off. Kept here too, so that damaged settings do not switch it on again. */
    val isBackupSwitchedOff: Boolean = false,
) {
    /** Nothing leaves the bin by itself until the person confirms the limit. */
    val isPurgeSuspended: Boolean get() = purgeSuspended || restoreSuspendsPurge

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
        lastSeenElapsedMs: Long? = this.lastSeenElapsedMs,
        lastSeenBoot: Int? = this.lastSeenBoot,
        jump: ClockJump? = this.jump,
        binStep: BinStep? = this.binStep,
        backupFolder: String? = this.backupFolder,
        backupTold: Set<BackupAlert> = this.backupTold,
        restoreSuspendsPurge: Boolean = this.restoreSuspendsPurge,
        forwardStepsMs: Long = this.forwardStepsMs,
        isBackupSwitchedOff: Boolean = this.isBackupSwitchedOff,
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
        lastSeenElapsedMs,
        lastSeenBoot,
        jump,
        binStep,
        backupFolder,
        backupTold,
        restoreSuspendsPurge,
        forwardStepsMs,
        isBackupSwitchedOff,
    )

    override fun toString() = "PhoneState(content hidden)"
}
