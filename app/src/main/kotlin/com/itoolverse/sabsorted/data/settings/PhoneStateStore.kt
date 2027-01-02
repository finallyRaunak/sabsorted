package com.itoolverse.sabsorted.data.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.preferencesOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** The phone state file could not be read. */
class PhoneStateUnavailable : Exception("phone state unavailable")

interface PhoneStateRepository {
    /** The state now and after each change. Throws [PhoneStateUnavailable] when it cannot be read. */
    val state: Flow<PhoneState>

    /** False when nothing could be saved. */
    suspend fun update(change: (PhoneState) -> PhoneState): Boolean
}

/** Typed searches are one string, so that their order is kept. No typed text holds this character. */
private const val SEARCH_SEPARATOR = "\u0000"
private const val SIM_SEPARATOR = "="

/** No number holds this character. */
private const val NUMBER_SEPARATOR = "\u0000"
private const val STEP_SEPARATOR = ","
private const val PURGE_SUSPENDED = "purge_suspended"
private const val PHONE_STATE_WAS_RESET = "phone_state_was_reset"
private const val APP_LOCK = "app_lock"

private val PHONE_STATE_FIELDS: List<PreferenceField<PhoneState, *>> =
    listOf(
        bySimField("sim_countries", { simCountries }, { copy(simCountries = it) }),
        bySimField("own_numbers", { ownNumbers }, { copy(ownNumbers = it) }),
        stringSetField(
            "earlier_own_numbers",
            { earlierOwnNumbers },
            { copy(earlierOwnNumbers = it) },
            { stored -> stored.map { it.split(NUMBER_SEPARATOR).toSet() }.toSet() },
            { sets, _ -> sets.map { it.sorted().joinToString(NUMBER_SEPARATOR) }.toSet() },
        ),
        booleanField("own_numbers_unfinished", { ownNumbersUnfinished }, { copy(ownNumbersUnfinished = it) }),
        stringField(
            "recent_searches",
            { recentSearches },
            { copy(recentSearches = it) },
            { stored -> stored.split(SEARCH_SEPARATOR).filter { it.isNotEmpty() } },
            { it.joinToString(SEARCH_SEPARATOR) },
        ),
        optionalEnumField("confirmed_bin_limit", { confirmedBinLimit }, { copy(confirmedBinLimit = it) }),
        booleanField(PURGE_SUSPENDED, { purgeSuspended }, { copy(purgeSuspended = it) }),
        booleanField("restore_suspends_purge", { restoreSuspendsPurge }, { copy(restoreSuspendsPurge = it) }),
        booleanField("settings_were_reset", { settingsWereReset }, { copy(settingsWereReset = it) }),
        booleanField(PHONE_STATE_WAS_RESET, { phoneStateWasReset }, { copy(phoneStateWasReset = it) }),
        optionalLongField("user_data_set_aside_at", { userDataSetAsideAt }, { copy(userDataSetAsideAt = it) }),
        optionalLongField("last_seen_ms", { lastSeenMs }, { copy(lastSeenMs = it) }),
        booleanField(APP_LOCK, { appLock }, { copy(appLock = it) }),
        enumField("usage_consent", { usageConsent }, { copy(usageConsent = it) }),
        optionalLongField("alert_floor_ms", { alertFloorMs }, { copy(alertFloorMs = it) }),
        booleanField("had_role", { hadRole }, { copy(hadRole = it) }),
        optionalBooleanField("is_sms_creator_trusted", { isSmsCreatorTrusted }, { copy(isSmsCreatorTrusted = it) }),
        optionalBooleanField("is_mms_creator_trusted", { isMmsCreatorTrusted }, { copy(isMmsCreatorTrusted = it) }),
        stringField("clock_step", { clockStep }, { copy(clockStep = it) }, ::clockStepOf, ::storedStep),
        booleanField("backup_switched_off", { isBackupSwitchedOff }, { copy(isBackupSwitchedOff = it) }),
        longField("forward_steps_ms", { forwardStepsMs }, { copy(forwardStepsMs = it) }),
        optionalLongField("last_seen_elapsed", { lastSeenElapsedMs }, { copy(lastSeenElapsedMs = it) }),
        optionalIntField("last_seen_boot", { lastSeenBoot }, { copy(lastSeenBoot = it) }),
        stringField("jump_seen_at", { jump }, { copy(jump = it) }, ::jumpOf, ::storedJump),
        stringField("bin_step", { binStep }, { copy(binStep = it) }, ::binStepOf, ::storedBinStep),
        stringField(
            "backup_folder",
            { backupFolder },
            { copy(backupFolder = it) },
            { stored -> stored.ifEmpty { null } },
            { it.orEmpty() },
        ),
        stringSetField(
            "backup_told",
            { backupTold },
            { copy(backupTold = it) },
            { stored -> stored.mapNotNull { enumNamed<BackupAlert>(it) }.toSet() },
            { told, _ -> told.map { it.name }.toSet() },
        ),
    )

private fun storedStep(step: ClockStep?): String =
    step
        ?.run {
            listOf(
                toMs,
                fromMs,
                elapsedMs,
                bootCount,
                highestSms,
                highestMms,
            ).joinToString(STEP_SEPARATOR)
        }.orEmpty()

@Suppress("MagicNumber") // The places of storedStep.
private fun clockStepOf(stored: String): ClockStep? =
    stored.split(STEP_SEPARATOR).mapNotNull(String::toLongOrNull).takeIf { it.size == 6 }?.let {
        ClockStep(it[0], it[1], it[2], it[3].toInt(), it[4], it[5])
    }

private fun storedBinStep(step: BinStep?): String =
    step?.run { listOf(toMs, fromMs, elapsedMs, bootCount).joinToString(STEP_SEPARATOR) }.orEmpty()

@Suppress("MagicNumber") // The places of storedBinStep.
private fun binStepOf(stored: String): BinStep? =
    stored.split(STEP_SEPARATOR).mapNotNull(String::toLongOrNull).takeIf { it.size == 4 }?.let {
        BinStep(it[0], it[1], it[2], it[3].toInt())
    }

private fun storedJump(jump: ClockJump?): String =
    jump?.run { listOf(seenAtMs, elapsedMs, bootCount).joinToString(STEP_SEPARATOR) }.orEmpty()

@Suppress("MagicNumber") // The places of storedJump.
private fun jumpOf(stored: String): ClockJump? =
    stored.split(STEP_SEPARATOR).mapNotNull(String::toLongOrNull).takeIf { it.size == 3 }?.let {
        ClockJump(it[0], it[1], it[2].toInt())
    }

private fun afterDamage() =
    preferencesOf(
        booleanPreferencesKey(PURGE_SUSPENDED) to true,
        booleanPreferencesKey(PHONE_STATE_WAS_RESET) to true,
        booleanPreferencesKey(APP_LOCK) to true,
    )

/** One text for each SIM id. */
private fun bySimField(
    name: String,
    get: PhoneState.() -> Map<Int, String>,
    put: PhoneState.(Map<Int, String>) -> PhoneState,
) = stringSetField(
    name,
    get,
    put,
    { stored -> stored.mapNotNull(::bySim).toMap() },
    { values, _ -> values.map { (sim, value) -> "$sim$SIM_SEPARATOR$value" }.toSet() },
)

private fun bySim(stored: String): Pair<Int, String>? {
    val sim = stored.substringBefore(SIM_SEPARATOR).toIntOrNull()
    val value = stored.substringAfter(SIM_SEPARATOR, "")
    return if (sim == null || value.isEmpty()) null else sim to value
}

/**
 * A damaged [file] is kept in [damagedFolder]. What follows it says so, has no confirmed bin limit and no
 * consent, and automatic removal waits (DATA-40). The app lock is on, because it may have been.
 *
 * [onAlertsChanged] is called after a save that changed a SIM's set country, and once at most for a damaged file
 * that is replaced; it must not wait for this file.
 */
class PhoneStateStore(
    file: File,
    damagedFolder: File,
    scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
    private val onAlertsChanged: () -> Unit = {},
) : PhoneStateRepository {
    // Where the replacement cannot be written the damage is found again at each read, and whoever is told reads.
    private val isDamageTold = AtomicBoolean()

    private val preferences =
        PreferencesFile(
            file,
            scope,
            PhoneState(),
            PHONE_STATE_FIELDS,
            ::PhoneStateUnavailable,
            DamagedFolder(damagedFolder),
            {
                if (isDamageTold.compareAndSet(false, true)) onAlertsChanged()
                afterDamage()
            },
        )

    override val state: Flow<PhoneState> = preferences.values

    override suspend fun update(change: (PhoneState) -> PhoneState): Boolean {
        var isCountryChanged = false
        val isSaved =
            preferences.update { before ->
                change(before).also { isCountryChanged = it.simCountries != before.simCountries }
            }
        if (isSaved && isCountryChanged) onAlertsChanged()
        return isSaved
    }
}
